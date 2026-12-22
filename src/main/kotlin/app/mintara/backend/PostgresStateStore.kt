package app.mintara.backend

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.sql.Connection
import java.sql.DriverManager
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal interface StatePersistenceBackend {
    fun load(): PersistedStoreSnapshot?
    fun save(snapshot: PersistedStoreSnapshot)
}

internal class EncryptedFileStateBackend(
    private val file: File,
    private val env: Map<String, String> = System.getenv(),
) : StatePersistenceBackend {
    private val lock = Any()

    init {
        // Fail fast on startup if required state encryption key is missing or too short.
        StoreDiskCodec.requireKey(env)
    }

    override fun load(): PersistedStoreSnapshot? = StoreDiskCodec.load(file, env)

    override fun save(snapshot: PersistedStoreSnapshot) {
        StoreDiskCodec.save(file, lock, snapshot, env)
    }
}

/**
 * Transactional PostgreSQL persistence backend:
 * - Runs idempotent schema setup (`mintara_encrypted_state`, `tenants`, `public_request_links`, `uploaded_files`).
 * - Encrypts the full state snapshot with AES-256-GCM before persisting in PostgreSQL.
 * - Non-destructively imports an existing local encrypted state file once if PostgreSQL is empty
 *   (preserving the original file on disk as a backup).
 */
internal class PostgresStatePersistenceBackend(
    private val pgConfig: DatabaseProviderConfig.Postgres,
    private val env: Map<String, String> = System.getenv(),
    private val legacyFile: File? = null,
) : StatePersistenceBackend {
    private val lock = Any()

    init {
        StoreDiskCodec.requireKey(env)
        withConnection { conn ->
            conn.autoCommit = false
            try {
                ensureSchema(conn)
                conn.commit()
            } catch (ex: java.sql.SQLException) {
                runCatching { conn.rollback() }
                throw ex
            }
        }
    }

    override fun load(): PersistedStoreSnapshot? = synchronized(lock) {
        val dbEncrypted = withConnection { conn ->
            conn.prepareStatement(
                "SELECT encrypted_payload FROM mintara_encrypted_state WHERE id = 'primary'",
            ).use { stmt ->
                stmt.executeQuery().use { rs ->
                    if (rs.next()) rs.getString(1) else null
                }
            }
        }
        if (!dbEncrypted.isNullOrBlank()) {
            return@synchronized StoreDiskCodec.decryptSnapshot(dbEncrypted, env)
        }
        // Non-destructive one-time import from existing local encrypted file if DB has no state yet
        val legacy = legacyFile?.takeIf { it.isFile }?.let { StoreDiskCodec.load(it, env) }
        if (legacy != null) {
            save(legacy)
        }
        legacy
    }

    override fun save(snapshot: PersistedStoreSnapshot) = synchronized(lock) {
        val encrypted = StoreDiskCodec.encryptSnapshot(snapshot, env)
        withConnection { conn ->
            conn.autoCommit = false
            try {
                conn.prepareStatement(
                    """
                    INSERT INTO mintara_encrypted_state (id, encrypted_payload, updated_at_utc)
                    VALUES ('primary', ?, NOW())
                    ON CONFLICT (id) DO UPDATE
                    SET encrypted_payload = EXCLUDED.encrypted_payload,
                        updated_at_utc = NOW()
                    """.trimIndent(),
                ).use { stmt ->
                    stmt.setString(1, encrypted)
                    stmt.executeUpdate()
                }
                syncTenantMetadataTables(conn, snapshot)
                conn.commit()
            } catch (ex: java.sql.SQLException) {
                runCatching { conn.rollback() }
                throw ex
            }
        }
    }

    private fun ensureSchema(conn: Connection) {
        conn.createStatement().use { st ->
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS mintara_encrypted_state (
                    id TEXT PRIMARY KEY,
                    encrypted_payload TEXT NOT NULL,
                    updated_at_utc TIMESTAMPTZ NOT NULL DEFAULT NOW()
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS mintara_tenants_index (
                    tenant_id TEXT PRIMARY KEY,
                    email_sha256 TEXT NOT NULL UNIQUE,
                    plan_tier TEXT NOT NULL,
                    region TEXT NOT NULL,
                    storage_used_bytes BIGINT NOT NULL DEFAULT 0,
                    updated_at_utc TIMESTAMPTZ NOT NULL DEFAULT NOW()
                )
                """.trimIndent(),
            )
            st.execute(
                """
                CREATE TABLE IF NOT EXISTS mintara_uploads_index (
                    id TEXT PRIMARY KEY,
                    tenant_id TEXT NOT NULL,
                    object_key TEXT NOT NULL UNIQUE,
                    sha256_hex TEXT NOT NULL,
                    scan_status TEXT NOT NULL,
                    size_bytes BIGINT NOT NULL,
                    retention_expires_at_utc BIGINT NOT NULL,
                    created_at_utc BIGINT NOT NULL
                )
                """.trimIndent(),
            )
        }
    }

    private fun syncTenantMetadataTables(conn: Connection, snapshot: PersistedStoreSnapshot) {
        conn.createStatement().use { st ->
            st.execute("DELETE FROM mintara_uploads_index")
            st.execute("DELETE FROM mintara_tenants_index")
        }
        if (snapshot.accounts.isNotEmpty()) {
            conn.prepareStatement(
                """
                INSERT INTO mintara_tenants_index
                    (tenant_id, email_sha256, plan_tier, region, storage_used_bytes, updated_at_utc)
                VALUES (?, ?, ?, ?, ?, NOW())
                """.trimIndent(),
            ).use { ps ->
                snapshot.accounts.forEach { acc ->
                    ps.setString(1, acc.tenantId)
                    ps.setString(2, sha256Hex(acc.email.trim().lowercase()))
                    ps.setString(3, acc.planTier.name)
                    ps.setString(4, acc.region)
                    ps.setLong(5, acc.storageUsedBytes)
                    ps.addBatch()
                }
                ps.executeBatch()
            }
        }
        if (snapshot.uploadedFiles.isNotEmpty()) {
            conn.prepareStatement(
                """
                INSERT INTO mintara_uploads_index
                    (id, tenant_id, object_key, sha256_hex, scan_status, size_bytes, retention_expires_at_utc, created_at_utc)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            ).use { ps ->
                snapshot.uploadedFiles.forEach { up ->
                    ps.setString(1, up.id)
                    ps.setString(2, up.tenantId)
                    ps.setString(3, up.objectKey)
                    ps.setString(4, up.sha256Hex)
                    ps.setString(5, up.scanStatus)
                    ps.setLong(6, up.sizeBytes)
                    ps.setLong(7, up.retentionExpiresAtUtc)
                    ps.setLong(8, up.uploadedAtUtc)
                    ps.addBatch()
                }
                ps.executeBatch()
            }
        }
    }

    private fun <T> withConnection(block: (Connection) -> T): T =
        DriverManager.getConnection(pgConfig.jdbcUrl, pgConfig.username, pgConfig.password).use(block)
}

/**
 * Encrypted-at-rest quarantine file storage for uploaded customer reference files & 3D models.
 * Files are stored outside webroot under `<baseDir>/quarantine/<tenantId>/<uploadId>.enc`
 * using AES-256-GCM and never directly served by a static file handler.
 */
internal class QuarantineFileStore(
    private val baseDir: File,
    private val keySpec: SecretKeySpec,
) {
    private val quarantineRoot = File(baseDir, "quarantine").apply { mkdirs() }

    fun writeEncrypted(tenantId: String, uploadId: String, rawBytes: ByteArray): File {
        val target = resolveFile(tenantId, uploadId)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)
        val iv = Base64.getEncoder().encodeToString(cipher.iv)
        val ct = Base64.getEncoder().encodeToString(cipher.doFinal(rawBytes))
        tmp.writeText("mintara-upload-v1:$iv:$ct", Charsets.UTF_8)
        tmp.setReadable(false, false)
        tmp.setReadable(true, true)
        tmp.setWritable(false, false)
        tmp.setWritable(true, true)
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        return target
    }

    fun readDecrypted(tenantId: String, uploadId: String): ByteArray? {
        val target = resolveFile(tenantId, uploadId)
        if (!target.isFile) return null
        val parts = target.readText(Charsets.UTF_8).trim().split(':', limit = 3)
        if (parts.size != 3 || parts[0] != "mintara-upload-v1") return null
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            keySpec,
            GCMParameterSpec(128, Base64.getDecoder().decode(parts[1])),
        )
        return cipher.doFinal(Base64.getDecoder().decode(parts[2]))
    }

    fun deleteFile(tenantId: String, uploadId: String): Boolean =
        resolveFile(tenantId, uploadId).delete()

    fun deleteTenantDir(tenantId: String) {
        val safeTenant = sanitizePathSegment(tenantId)
        val dir = File(quarantineRoot, safeTenant)
        if (dir.isDirectory) {
            dir.deleteRecursively()
        }
    }

    private fun resolveFile(tenantId: String, uploadId: String): File {
        val safeTenant = sanitizePathSegment(tenantId)
        val safeId = sanitizePathSegment(uploadId)
        return File(File(quarantineRoot, safeTenant), "$safeId.enc")
    }

    private fun sanitizePathSegment(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9_-]"), "")
        require(cleaned.isNotEmpty() && cleaned.length <= 128) { "Invalid quarantine path segment" }
        return cleaned
    }

    companion object {
        fun keyFromSecret(secret: String): SecretKeySpec = SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest(secret.toByteArray(Charsets.UTF_8)),
            "AES",
        )
    }
}
