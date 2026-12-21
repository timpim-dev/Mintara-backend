package app.mintara.backend

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class CapabilitiesResponse(
    val apiVersion: String = "v1",
    val schemaVersion: Int = 8,
    val supportsSync: Boolean = true,
    val supportsPublicLinks: Boolean = true,
    val supportsPayments: Boolean,
    val supportsMessaging: Boolean,
    val databaseProvider: String = "postgres",
    val officialIdentity: OfficialIdentityStatus = OfficialIdentityStatus(
        imageTag = "self-hosted",
        edition = "self-hosted",
        officialVerified = false,
    ),
    val limits: HostedTierLimits,
)

@Serializable
data class HealthResponse(
    val status: String = "ok",
    val databaseProvider: String,
    val imageTag: String,
    val officialVerified: Boolean,
    val officialTag64: String? = null,
)

@Serializable
data class CreatePublicLinkResponse(
    val linkId: String,
    val rawToken: String,
    val publicPath: String,
)

@Serializable
data class SubmissionReceiptResponse(
    val submissionId: String,
    val reviewStatus: String = "PENDING_REVIEW",
    val trackingPath: String = "",
    val emailSent: Boolean = false,
    val message: String = "Submission received! Check your email for your live order tracking & chat link.",
)

internal object StoreDiskCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private const val ENCRYPTED_PREFIX = "mintara-state-v1"
    private const val GCM_TAG_BITS = 128

    private const val DEFAULT_LOCAL_STATE_KEY = "mintara-local-fallback-state-key-32-chars"

    private fun key(env: Map<String, String> = System.getenv()): SecretKeySpec {
        val configured = env["MINTARA_STATE_ENCRYPTION_KEY"]?.trim()?.takeIf { it.length >= 32 }
            ?: env["MINTARA_ADMIN_BOOTSTRAP_TOKEN"]?.trim()?.takeIf { it.length >= 32 }
            ?: env["MINTARA_OFFICIAL_KEY"]?.trim()?.takeIf { it.length >= 32 }
            ?: DEFAULT_LOCAL_STATE_KEY
        return SecretKeySpec(
            MessageDigest.getInstance("SHA-256").digest(configured.toByteArray(Charsets.UTF_8)),
            "AES",
        )
    }

    fun load(file: File?, env: Map<String, String> = System.getenv()): PersistedStoreSnapshot? {
        if (file == null || !file.isFile) return null
        val raw = file.readText(Charsets.UTF_8).trim()
        if (raw.isEmpty()) return null
        if (raw.startsWith("{")) {
            val migrated = json.decodeFromString<PersistedStoreSnapshot>(raw)
            save(file, Any(), migrated, env)
            return migrated
        }
        val parts = raw.split(':', limit = 3)
        require(parts.size == 3 && parts[0] == ENCRYPTED_PREFIX) { "Encrypted state file required" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            key(env),
            GCMParameterSpec(GCM_TAG_BITS, Base64.getDecoder().decode(parts[1])),
        )
        return json.decodeFromString(
            cipher.doFinal(Base64.getDecoder().decode(parts[2])).toString(Charsets.UTF_8),
        )
    }

    fun save(file: File?, lock: Any, snapshot: PersistedStoreSnapshot, env: Map<String, String> = System.getenv()) {
        if (file == null) return
        synchronized(lock) {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key(env))
            val iv = Base64.getEncoder().encodeToString(cipher.iv)
            val ciphertext = Base64.getEncoder().encodeToString(
                cipher.doFinal(json.encodeToString(snapshot).toByteArray(Charsets.UTF_8)),
            )
            tmp.writeText("$ENCRYPTED_PREFIX:$iv:$ciphertext", Charsets.UTF_8)
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    fun defaultPersistenceFile(env: Map<String, String> = System.getenv()): File? {
        val explicit = env["MINTARA_STATE_FILE"]?.trim()?.ifBlank { null }
        if (explicit != null) return File(explicit)
        val dockerVolumeDir = File("/var/lib/mintara/uploads")
        return if (dockerVolumeDir.isDirectory && dockerVolumeDir.canWrite()) {
            File(dockerVolumeDir, "mintara-store.json")
        } else {
            null
        }
    }
}

internal class RequestRateLimiter(
    private val limit: Int,
    private val windowMs: Long,
) {
    private val hits = ConcurrentHashMap<String, MutableList<Long>>()

    fun allow(key: String, now: Long = System.currentTimeMillis()): Boolean {
        val timestamps = hits.computeIfAbsent(key) { mutableListOf() }
        synchronized(timestamps) {
            timestamps.removeIf { it <= now - windowMs }
            if (timestamps.size >= limit) return false
            timestamps += now
            return true
        }
    }
}

@Suppress("TooManyFunctions")
class TenantIsolatedStore(
    private val persistenceFile: File? = null,
) {
    private val persistLock = Any()
    private val sessionTtlMs = 24L * 60L * 60L * 1000L

    @Volatile
    var globalSettings: GlobalServerSettings = GlobalServerSettings()
        private set
    val revokedAdminNonces: MutableSet<String> = ConcurrentHashMap.newKeySet()

    internal val accountsByTenant = ConcurrentHashMap<String, StoredAccount>()
    internal val tenantIdByEmail = ConcurrentHashMap<String, String>()
    private val seenSyncOps = ConcurrentHashMap<String, Boolean>()
    private val tenantSyncData = ConcurrentHashMap<String, MutableMap<String, Map<String, String>>>()
    private val publicLinksByHash = ConcurrentHashMap<String, StoredPublicLink>()
    private val publicLinksById = ConcurrentHashMap<String, StoredPublicLink>()
    private val submissionsByTenant = ConcurrentHashMap<String, MutableList<CustomerSubmissionRequest>>()
    internal val webSubmissionsByTenant = ConcurrentHashMap<String, MutableList<StoredWebSubmission>>()
    internal val validTokens = ConcurrentHashMap<String, String>()
    internal val supportTickets = mutableListOf<SupportTicketRecord>()
    internal val crashReports = mutableListOf<AnonymousCrashRecord>()
    internal val encryptedBackupsByTenant = ConcurrentHashMap<String, EncryptedBackupEnvelope>()
    internal val webSubmissionsByTrackHash = ConcurrentHashMap<String, StoredWebSubmission>()
    internal val webChatBySubmission = ConcurrentHashMap<String, MutableList<StoredWebChatMessage>>()

    init {
        StoreDiskCodec.load(persistenceFile)?.let { snap ->
            globalSettings = snap.globalSettings.sanitized()
            revokedAdminNonces.addAll(snap.revokedAdminSessionNonces)
            snap.accounts.forEach { rec ->
                val stored = rec.toStoredAccount()
                accountsByTenant[stored.tenantId] = stored
                tenantIdByEmail[stored.email] = stored.tenantId
            }
            val now = System.currentTimeMillis()
            snap.validTokens.forEach { (token, encoded) ->
                val parts = encoded.split('|', limit = 2)
                val tenantId = parts.firstOrNull()
                val expiry = parts.getOrNull(1)?.toLongOrNull() ?: 0L
                if (tenantId != null && accountsByTenant.containsKey(tenantId) && expiry > now) {
                    validTokens[token] = "$tenantId|$expiry"
                }
            }
            snap.publicLinks.forEach { link ->
                publicLinksById[link.id] = link
                publicLinksByHash[link.tokenHash] = link
            }
            snap.webSubmissions.forEach { sub ->
                webSubmissionsByTenant.computeIfAbsent(sub.tenantId) { mutableListOf() }.add(sub)
                if (sub.trackingTokenHash.isNotBlank()) {
                    webSubmissionsByTrackHash[sub.trackingTokenHash] = sub
                }
            }
            snap.webChatMessages.forEach { msg ->
                webChatBySubmission.computeIfAbsent(msg.submissionId) { mutableListOf() }.add(msg)
            }
            supportTickets.addAll(snap.supportTickets)
            crashReports.addAll(snap.crashReports)
            encryptedBackupsByTenant.putAll(snap.encryptedBackups)
        }
    }

    fun updateGlobalSettings(updated: GlobalServerSettings): GlobalServerSettings {
        val clean = updated.sanitized(previousKey = globalSettings.aiApiKey)
        globalSettings = clean
        persistState()
        return clean
    }

    internal fun persistState() {
        StoreDiskCodec.save(
            file = persistenceFile,
            lock = persistLock,
            snapshot = PersistedStoreSnapshot(
                globalSettings = globalSettings,
                accounts = accountsByTenant.values.map(PersistedAccountRecord::fromStored),
                validTokens = validTokens.toMap(),
                revokedAdminSessionNonces = revokedAdminNonces.toSet(),
                publicLinks = publicLinksById.values.toList(),
                webSubmissions = webSubmissionsByTenant.values.flatten(),
                webChatMessages = webChatBySubmission.values.flatten(),
                supportTickets = synchronized(supportTickets) { supportTickets.toList() },
                crashReports = synchronized(crashReports) { crashReports.toList() },
                encryptedBackups = encryptedBackupsByTenant.toMap(),
            ),
        )
    }

    fun registerToken(token: String, tenantId: String) {
        validTokens[sha256Hex(token)] = "$tenantId|${System.currentTimeMillis() + sessionTtlMs}"
        accountsByTenant.computeIfAbsent(tenantId) {
            val now = System.currentTimeMillis()
            StoredAccount(
                tenantId = tenantId,
                email = "$tenantId@mintara.local",
                passwordHash = "",
                planTier = PlanTier.FREE,
                createdAtUtc = now,
                lastActiveUtc = now,
            )
        }
        persistState()
    }

    fun createAccountOnly(
        email: String,
        password: String,
        region: String,
        planTier: PlanTier = globalSettings.defaultNewAccountPlan,
        emailVerified: Boolean = true,
    ): String? {
        val tenantId = BackendIdGenerator.newUuid()
        if (tenantIdByEmail.putIfAbsent(email, tenantId) != null) return null
        val now = System.currentTimeMillis()
        accountsByTenant[tenantId] = StoredAccount(
            tenantId = tenantId,
            email = email,
            passwordHash = PasswordHasher.hash(password),
            planTier = planTier,
            region = region,
            createdAtUtc = now,
            lastActiveUtc = now,
            emailVerified = emailVerified,
        )
        persistState()
        return tenantId
    }

    fun verifyPasswordForTenant(email: String, password: String): String? {
        val tenantId = tenantIdByEmail[email] ?: return null
        val account = accountsByTenant[tenantId] ?: return null
        if (account.suspended || !PasswordHasher.verify(password, account.passwordHash)) return null
        return tenantId
    }

    fun issueSessionForTenant(tenantId: String, markEmailVerified: Boolean = false): AuthSessionResponse? {
        val account = accountsByTenant[tenantId] ?: return null
        if (account.suspended) return null
        if (markEmailVerified) account.emailVerified = true
        account.lastActiveUtc = System.currentTimeMillis()
        val token = BackendIdGenerator.randomHexToken(32)
        validTokens[sha256Hex(token)] = "$tenantId|${System.currentTimeMillis() + sessionTtlMs}"
        persistState()
        return AuthSessionResponse(
            accessToken = token,
            tenantId = tenantId,
            email = account.email,
            planTier = account.planTier,
            limits = account.effectiveLimits(globalSettings),
            storageUsedBytes = account.storageUsedBytes,
            emailVerified = account.emailVerified,
            alwaysRequireLogin2fa = account.alwaysRequireLogin2fa,
        )
    }

    fun registerAccount(email: String, password: String, region: String): AuthSessionResponse? {
        val tenantId = createAccountOnly(email, password, region) ?: return null
        return issueSessionForTenant(tenantId)
    }

    fun authenticateAccount(email: String, password: String): AuthSessionResponse? {
        val tenantId = verifyPasswordForTenant(email, password) ?: return null
        return issueSessionForTenant(tenantId)
    }

    fun limitsForTenant(tenantId: String): AccountQuotaLimits =
        accountsByTenant[tenantId]?.effectiveLimits(globalSettings) ?: globalSettings.defaultsFor(PlanTier.FREE)

    fun getAccountSummary(tenantId: String): AccountSummaryView? {
        val acc = accountsByTenant[tenantId] ?: return null
        val activeLinks = publicLinksById.values.count { it.tenantId == acc.tenantId && !it.revoked }
        return AccountSummaryView(
            tenantId = acc.tenantId,
            email = acc.email,
            planTier = acc.planTier,
            region = acc.region,
            suspended = acc.suspended,
            storageUsedBytes = acc.storageUsedBytes,
            activeLinksCount = activeLinks,
            totalCommissionsCount = (submissionsByTenant[acc.tenantId]?.size ?: 0) +
                (webSubmissionsByTenant[acc.tenantId]?.size ?: 0),
            totalMessagesCount = acc.totalMessagesCount,
            createdAtUtc = acc.createdAtUtc,
            lastActiveUtc = acc.lastActiveUtc,
            customOverrides = acc.customOverrides,
            effectiveLimits = acc.effectiveLimits(globalSettings),
            emailVerified = acc.emailVerified,
            alwaysRequireLogin2fa = acc.alwaysRequireLogin2fa,
        )
    }

    fun exportTenantData(tenantId: String): String? {
        if (!accountsByTenant.containsKey(tenantId)) return null
        val snapshot = PersistedStoreSnapshot(
            accounts = accountsByTenant.values.filter { it.tenantId == tenantId }.map(PersistedAccountRecord::fromStored),
            validTokens = emptyMap(),
            publicLinks = publicLinksById.values.filter { it.tenantId == tenantId },
            webSubmissions = webSubmissionsByTenant[tenantId].orEmpty(),
            webChatMessages = webChatBySubmission.values.flatten().filter { message ->
                webSubmissionsByTenant[tenantId].orEmpty().any { it.submissionId == message.submissionId }
            },
        )
        return Json { encodeDefaults = true }.encodeToString(snapshot)
    }

    fun deleteTenant(tenantId: String): Boolean {
        if (accountsByTenant.remove(tenantId) == null) return false
        val tenantWebSubmissions = webSubmissionsByTenant[tenantId].orEmpty()
        val submissionIds = tenantWebSubmissions.map { it.submissionId }.toSet()
        tenantIdByEmail.entries.removeIf { it.value == tenantId }
        validTokens.entries.removeIf { it.value.substringBefore('|') == tenantId }
        publicLinksById.entries.removeIf { it.value.tenantId == tenantId }
        publicLinksByHash.entries.removeIf { it.value.tenantId == tenantId }
        submissionsByTenant.remove(tenantId)
        tenantWebSubmissions.forEach { submission ->
            if (submission.trackingTokenHash.isNotBlank()) {
                webSubmissionsByTrackHash.remove(submission.trackingTokenHash)
            }
        }
        webSubmissionsByTenant.remove(tenantId)
        submissionIds.forEach(webChatBySubmission::remove)
        tenantSyncData.remove(tenantId)
        encryptedBackupsByTenant.remove(tenantId)
        seenSyncOps.keys.removeIf { it.startsWith("$tenantId:") }
        persistState()
        return true
    }

    fun adminUpdateAccount(tenantId: String, req: AdminUpdateAccountRequest): AccountSummaryView? {
        val acc = accountsByTenant[tenantId] ?: return null
        req.planTier?.let { acc.planTier = it }
        req.suspended?.let { acc.suspended = it }
        acc.customOverrides = if (req.clearCustomOverrides) {
            CustomAccountOverrides()
        } else {
            acc.customOverrides.copy(
                maxStorageBytes = req.customStorageMb?.let { it * AccountQuotaLimits.BYTES_PER_MB }
                    ?: acc.customOverrides.maxStorageBytes,
                maxRequestLinks = req.customMaxLinks ?: acc.customOverrides.maxRequestLinks,
                maxCommissionsPerLink = req.customMaxCommissionsPerLink ?: acc.customOverrides.maxCommissionsPerLink,
                maxMessageChars = req.customMaxMessageChars ?: acc.customOverrides.maxMessageChars,
                aiTradeEstimationEnabled = req.customAiTradeEstimation ?: acc.customOverrides.aiTradeEstimationEnabled,
                commissionImagesEnabled = req.customCommissionImages ?: acc.customOverrides.commissionImagesEnabled,
            )
        }
        persistState()
        return getAccountSummary(tenantId)
    }

    fun recordCommissionMessage(
        tenantId: String,
        commissionId: String,
        senderRole: String,
        body: String,
    ): CommissionMessageResponse {
        accountsByTenant[tenantId]?.let {
            it.totalMessagesCount++
            it.storageUsedBytes += body.toByteArray(Charsets.UTF_8).size.toLong()
            it.lastActiveUtc = System.currentTimeMillis()
            persistState()
        }
        return CommissionMessageResponse(
            messageId = BackendIdGenerator.newUuid(),
            commissionId = commissionId,
            senderRole = senderRole,
            body = body,
            sentAtUtc = System.currentTimeMillis(),
        )
    }

    fun canConsumeStorage(tenantId: String, bytesToAdd: Long): Boolean {
        val acc = accountsByTenant[tenantId] ?: return true
        return acc.storageUsedBytes + bytesToAdd <= acc.effectiveLimits(globalSettings).maxStorageBytes
    }

    fun recordStorageBytes(tenantId: String, bytesAdded: Long) {
        accountsByTenant[tenantId]?.let {
            it.storageUsedBytes += bytesAdded
            it.lastActiveUtc = System.currentTimeMillis()
            persistState()
        }
    }

    fun buildAdminSnapshot(config: BackendConfig): AdminDashboardSnapshot {
        val summaries = accountsByTenant.keys.mapNotNull { getAccountSummary(it) }.sortedByDescending { it.lastActiveUtc }
        val regions = summaries.groupBy { it.region }.map { (region, accs) ->
            RegionUsageBucket(
                region = region,
                accountCount = accs.size,
                storageUsedBytes = accs.sumOf { it.storageUsedBytes },
                activeLinks = accs.sumOf { it.activeLinksCount },
            )
        }.sortedByDescending { it.accountCount }
        return AdminDashboardSnapshot(
            adminDomain = config.adminDomain,
            databaseProvider = config.databaseProvider?.kind?.envName ?: "postgres",
            officialIdentity = config.officialIdentity,
            totalAccounts = summaries.size,
            freeAccounts = summaries.count { it.planTier == PlanTier.FREE },
            proAccounts = summaries.count { it.planTier != PlanTier.FREE },
            totalStorageUsedBytes = summaries.sumOf { it.storageUsedBytes },
            totalStorageQuotaBytes = summaries.sumOf { it.effectiveLimits.maxStorageBytes },
            totalActiveLinks = summaries.sumOf { it.activeLinksCount },
            totalCommissions = summaries.sumOf { it.totalCommissionsCount },
            regionUsageMap = regions,
            accounts = summaries,
            globalSettings = globalSettings.redactedForAdminUi(),
        )
    }

    fun revokeToken(token: String) {
        if (validTokens.remove(sha256Hex(token)) != null) {
            persistState()
        }
    }

    fun resolveTenant(authHeader: String?): String? {
        val token = authHeader?.takeIf { it.startsWith("Bearer ") }?.removePrefix("Bearer ")?.trim() ?: return null
        val tokenHash = sha256Hex(token)
        val encoded = validTokens[tokenHash] ?: return null
        val parts = encoded.split('|', limit = 2)
        val tenantId = parts.firstOrNull()
        val expiry = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        if (tenantId == null || expiry <= System.currentTimeMillis()) {
            validTokens.remove(tokenHash, encoded)
            persistState()
            return null
        }
        return tenantId.takeIf { accountsByTenant[it]?.suspended != true }
    }

    fun saveEncryptedBackup(
        tenantId: String,
        ciphertext: String,
        schemaVersion: Int,
    ): EncryptedBackupEnvelope? {
        val acc = accountsByTenant[tenantId] ?: return null
        val limits = acc.effectiveLimits(globalSettings)
        val newSize = ciphertext.toByteArray(Charsets.UTF_8).size.toLong()
        val oldSize = encryptedBackupsByTenant[tenantId]?.sizeBytes ?: 0L
        val projected = (acc.storageUsedBytes - oldSize + newSize).coerceAtLeast(0L)
        if (projected > limits.maxStorageBytes) return null
        val now = System.currentTimeMillis()
        val env = EncryptedBackupEnvelope(
            tenantId = tenantId,
            schemaVersion = schemaVersion,
            ciphertext = ciphertext,
            sizeBytes = newSize,
            updatedAtUtc = now,
        )
        encryptedBackupsByTenant[tenantId] = env
        acc.storageUsedBytes = projected
        acc.lastActiveUtc = now
        persistState()
        return env
    }

    fun getEncryptedBackup(tenantId: String): EncryptedBackupEnvelope? = encryptedBackupsByTenant[tenantId]

    fun applySyncPush(tenantId: String, request: BackendSyncPushRequest): BackendSyncPushResponse {
        val tenantRecords = tenantSyncData.computeIfAbsent(tenantId) { ConcurrentHashMap() }
        val acks = request.operations.map { op ->
            val dedupeKey = "$tenantId:${op.operationId}"
            val firstTime = seenSyncOps.putIfAbsent(dedupeKey, true) == null
            if (!firstTime) {
                BackendSyncOperationAck(operationId = op.operationId, accepted = true, duplicateIgnored = true)
            } else {
                tenantRecords["${op.entityType}:${op.entityId}"] = op.fields
                BackendSyncOperationAck(operationId = op.operationId, accepted = true, serverVersion = op.baseVersion + 1)
            }
        }
        return BackendSyncPushResponse(newCheckpoint = request.checkpoint + 1, acks = acks)
    }

    fun readTenantEntity(tenantId: String, entityKey: String): Map<String, String>? =
        tenantSyncData[tenantId]?.get(entityKey)

    fun createPublicLink(tenantId: String, req: CreatePublicLinkRequest): CreatePublicLinkResponse {
        val limits = limitsForTenant(tenantId)
        val activeLinks = publicLinksById.values.count { it.tenantId == tenantId && !it.revoked }
        require(activeLinks < limits.maxRequestLinks) {
            "Active request link limit reached (${limits.maxRequestLinks} max on ${limits.tierName} plan)"
        }
        val rawToken = BackendIdGenerator.randomHexToken(32) // 256 bits entropy
        val hash = sha256Hex(rawToken)
        val linkId = BackendIdGenerator.newUuid()
        val stored = StoredPublicLink(
            id = linkId,
            tenantId = tenantId,
            tokenHash = hash,
            view = PublicLinkView(
                title = req.title.trim(),
                allowedMaterials = req.allowedMaterials,
                allowedColors = req.allowedColors,
                privacyNotice = req.privacyNotice,
                allowFileUploads = req.allowFileUploads,
            ),
            maxRequests = req.maxRequests.coerceIn(1, limits.maxCommissionsPerLink),
            expiresAtUtc = req.expiresAtUtc,
        )
        publicLinksByHash[hash] = stored
        publicLinksById[linkId] = stored
        persistState()
        return CreatePublicLinkResponse(linkId = linkId, rawToken = rawToken, publicPath = "/public/r/$rawToken")
    }

    internal fun getActivePublicLink(rawToken: String, nowUtc: Long): StoredPublicLink? {
        val link = publicLinksByHash[sha256Hex(rawToken)] ?: return null
        val expired = link.expiresAtUtc != null && nowUtc > link.expiresAtUtc
        val exhausted = link.requestCount >= link.maxRequests
        return if (link.revoked || expired || exhausted) null else link
    }

    fun revokePublicLink(tenantId: String, linkId: String): Boolean {
        val link = publicLinksById[linkId] ?: return false
        if (link.tenantId != tenantId) return false // Strict tenant isolation (prevents BOLA/IDOR)
        link.revoked = true
        persistState()
        return true
    }
}

fun Application.configureMintaraBackend(
    config: BackendConfig,
    store: TenantIsolatedStore = TenantIsolatedStore(),
    emailOtpSender: EmailOtpSender? = config.smtpConfig?.let { SmtpEmailOtpSender(it) },
    transactionalMailer: TransactionalEmailSender? = (emailOtpSender as? TransactionalEmailSender)
        ?: config.smtpConfig?.let { SmtpEmailOtpSender(it) },
) {
    install(ContentNegotiation) {
        json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
    }
    install(DefaultHeaders) {
        header("X-Content-Type-Options", "nosniff")
        header("X-Frame-Options", "DENY")
        header("Referrer-Policy", "no-referrer")
        header("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
        header("X-Mintara-Image-Tag", config.officialIdentity.imageTag)
        config.officialIdentity.recognizableTag64?.let { tag ->
            header("X-Mintara-Official-Tag", tag)
        }
    }

    val webhookVerifier = config.webhookSigningSecret?.let { WebhookSignatureVerifier(it) }
    val twoFactorManager = EmailTwoFactorManager(emailOtpSender)
    val authRateLimiter = RequestRateLimiter(limit = 10, windowMs = 60_000L)
    val publicRateLimiter = RequestRateLimiter(limit = 30, windowMs = 60_000L)
    val activeDbName = config.databaseProvider?.kind?.envName ?: "postgres"

    routing {
        get("/health") {
            call.respond(
                HttpStatusCode.OK,
                HealthResponse(
                    status = "ok",
                    databaseProvider = activeDbName,
                    imageTag = config.officialIdentity.imageTag,
                    officialVerified = config.officialIdentity.officialVerified,
                    officialTag64 = config.officialIdentity.recognizableTag64,
                ),
            )
        }
        get("/api/health") {
            call.respond(
                HttpStatusCode.OK,
                HealthResponse(
                    status = "ok",
                    databaseProvider = activeDbName,
                    imageTag = config.officialIdentity.imageTag,
                    officialVerified = config.officialIdentity.officialVerified,
                    officialTag64 = config.officialIdentity.recognizableTag64,
                ),
            )
        }
        get("/api/v1/capabilities") {
            val gs = store.globalSettings
            val dynamicLimits = config.limits.copy(
                planBanner = gs.announcementBanner.ifBlank { config.limits.planBanner },
                maxSyncStorageBytes = gs.freeMaxStorageMb * AccountQuotaLimits.BYTES_PER_MB,
                maxRequestLinks = gs.freeMaxRequestLinks,
                maxCommissionsPerLink = gs.freeMaxCommissionsPerLink,
                maxMessageChars = gs.freeMaxMessageChars,
                maxDevicesPerTenant = gs.freeMaxDevices,
                aiTradeEstimationEnabled = gs.freeAiTradeEstimation,
                commissionImagesEnabled = gs.freeCommissionImages,
            )
            call.respond(
                CapabilitiesResponse(
                    // Pro billing is intentionally disabled until the payment lifecycle is complete.
                    supportsPayments = false,
                    supportsMessaging = config.messagingConfiguredChannels.isNotEmpty(),
                    databaseProvider = activeDbName,
                    officialIdentity = config.officialIdentity,
                    limits = dynamicLimits,
                ),
            )
        }
        registerAuthRoutes(store, config, twoFactorManager, authRateLimiter)
        registerPublicAccountAndSupportRoutes(store, config, twoFactorManager, transactionalMailer, authRateLimiter, publicRateLimiter)
        registerFeatureQuotaRoutes(store)
        registerCommissionTrackingRoutes(store)
        registerAdminDashboardRoutes(store, config, twoFactorManager)
        registerSyncRoutes(store)
        registerPublicLinkRoutes(store, config, transactionalMailer, publicRateLimiter)
        registerWebhookRoutes(webhookVerifier)
    }
}

private fun io.ktor.server.routing.Route.registerSyncRoutes(store: TenantIsolatedStore) {
    post("/api/v1/sync/push") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val body = call.receive<BackendSyncPushRequest>()
        call.respond(HttpStatusCode.OK, store.applySyncPush(tenantId, body))
    }
    get("/api/v1/sync/entity/{key}") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val key = call.parameters["key"].orEmpty()
        val entity = store.readTenantEntity(tenantId, key)
            ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "Not found"))
        call.respond(HttpStatusCode.OK, entity)
    }
    put("/api/v1/sync/encrypted-backup") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@put call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val req = call.receive<EncryptedBackupEnvelope>()
        if (req.ciphertext.isBlank()) {
            return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Encrypted payload required"))
        }
        val saved = store.saveEncryptedBackup(tenantId, req.ciphertext, req.schemaVersion)
            ?: return@put call.respond(
                HttpStatusCode.PayloadTooLarge,
                mapOf("error" to "Storage quota exceeded. Upgrade to Pro for more storage."),
            )
        val summary = store.getAccountSummary(tenantId)
        call.respond(
            HttpStatusCode.OK,
            mapOf(
                "sizeBytes" to saved.sizeBytes.toString(),
                "updatedAtUtc" to saved.updatedAtUtc.toString(),
                "storageUsedBytes" to (summary?.storageUsedBytes ?: saved.sizeBytes).toString(),
            ),
        )
    }
    get("/api/v1/sync/encrypted-backup") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val env = store.getEncryptedBackup(tenantId)
            ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "No encrypted backup found"))
        call.respond(HttpStatusCode.OK, env)
    }
}

private fun io.ktor.server.routing.Route.registerPublicLinkRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
    mailer: TransactionalEmailSender?,
    publicRateLimiter: RequestRateLimiter,
) {
    post("/api/v1/public-links") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val req = call.receive<CreatePublicLinkRequest>()
        val created = runCatching { store.createPublicLink(tenantId, req) }.getOrElse { ex ->
            return@post call.respond(HttpStatusCode.Forbidden, mapOf("error" to (ex.message ?: "Plan limit reached")))
        }
        call.respond(HttpStatusCode.Created, created)
    }
    delete("/api/v1/public-links/{id}") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@delete call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val linkId = call.parameters["id"].orEmpty()
        if (!store.revokePublicLink(tenantId, linkId)) {
            return@delete call.respond(HttpStatusCode.NotFound, mapOf("error" to "Link not found"))
        }
        call.respond(HttpStatusCode.NoContent)
    }
    get("/public/r/{token}") { respondPublicLinkViewOrHtml(call, store) }
    get("/api/public/r/{token}") { respondPublicLinkViewOrHtml(call, store) }
    post("/public/r/{token}/submit") {
        if (!publicRateLimiter.allow("submit:${call.request.local.remoteHost}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        handlePublicSubmission(call, store, config, mailer)
    }
    post("/api/public/r/{token}/submit") {
        if (!publicRateLimiter.allow("submit:${call.request.local.remoteHost}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        handlePublicSubmission(call, store, config, mailer)
    }
    registerPublicUploadRoute(store, config, publicRateLimiter)
}

private suspend fun respondPublicLinkViewOrHtml(call: ApplicationCall, store: TenantIsolatedStore) {
    val token = call.parameters["token"].orEmpty()
    val wantsHtml = call.request.header("Accept").orEmpty().contains("text/html", ignoreCase = true)
    val link = store.getActivePublicLink(token, System.currentTimeMillis())
    if (wantsHtml) {
        call.response.header(
            "Content-Security-Policy",
            "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'",
        )
        if (link == null) {
            call.respondText(PublicCommissionPortalHtml.renderInvalidOrExpired(), ContentType.Text.Html, HttpStatusCode.NotFound)
        } else {
            call.respondText(PublicCommissionPortalHtml.renderActive(token, link.view), ContentType.Text.Html, HttpStatusCode.OK)
        }
    } else if (link == null) {
        call.respond(HttpStatusCode.NotFound, mapOf("error" to "Link invalid, expired, or revoked"))
    } else {
        call.respond(HttpStatusCode.OK, link.view)
    }
}

private suspend fun handlePublicSubmission(
    call: ApplicationCall,
    store: TenantIsolatedStore,
    config: BackendConfig,
    mailer: TransactionalEmailSender?,
) {
    val token = call.parameters["token"].orEmpty()
    val link = store.getActivePublicLink(token, System.currentTimeMillis())
        ?: return call.respond(HttpStatusCode.NotFound, mapOf("error" to "Link invalid, expired, or revoked"))
    val req = call.receive<CustomerSubmissionRequest>()
    if (!isValidSubmissionRequest(req)) {
        return call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Privacy acceptance and item details required"))
    }
    if (!isValidEmailContact(req.customerContact)) {
        return call.respond(
            HttpStatusCode.BadRequest,
            mapOf("error" to "Valid email address required so we can send your order tracking & chat link."),
        )
    }
    val (stored, _) = store.createTrackedSubmission(link, req)
    dispatchCommissionTrackingEmail(
        mailer = mailer,
        store = store,
        call = call,
        config = config,
        submission = stored,
        trackingPath = stored.trackingPath,
        async = config.smtpConfig != null,
    )
    call.respond(
        HttpStatusCode.Created,
        SubmissionReceiptResponse(
            submissionId = stored.submissionId,
            trackingPath = stored.trackingPath,
            emailSent = mailer != null,
            message = if (mailer != null) {
                "We emailed your live tracking & chat link to ${stored.customerContact}."
            } else {
                "Your live tracking & chat link is ready — save or bookmark it below!"
            },
        ),
    )
}

private fun isValidSubmissionRequest(req: CustomerSubmissionRequest): Boolean {
    val validText = req.privacyAccepted &&
        req.customerName.isNotBlank() && req.requestedItem.isNotBlank() &&
        req.customerName.length <= 120 && req.customerContact.length <= 320
    val validLengths = req.requestedItem.length <= 240 &&
        req.desiredMaterial.length <= 80 && req.desiredColor.length <= 80 &&
        (req.notes?.length ?: 0) <= 4000
    val validNumbers = req.quantity in 1..100 &&
        req.budgetMinor in 0..100_000_000_00L &&
        req.currencyCode.length in 3..4
    return validText && validLengths && validNumbers
}

private fun io.ktor.server.routing.Route.registerPublicUploadRoute(
    store: TenantIsolatedStore,
    config: BackendConfig,
    publicRateLimiter: RequestRateLimiter,
) {
    post("/public/r/{token}/upload") {
        if (!publicRateLimiter.allow("upload:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        val token = call.parameters["token"].orEmpty()
        val link = store.getActivePublicLink(token, System.currentTimeMillis())
            ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Link invalid, expired, or revoked"))
        if (!link.view.allowFileUploads) {
            return@post call.respond(HttpStatusCode.Forbidden, mapOf("error" to "File uploads disabled on this link"))
        }
        val filename = call.request.header("X-Upload-Filename").orEmpty()
        val bytes = call.receive<ByteArray>()
        val limits = store.limitsForTenant(link.tenantId)
        if (!store.canConsumeStorage(link.tenantId, bytes.size.toLong())) {
            return@post call.respond(HttpStatusCode.PayloadTooLarge, mapOf("error" to "Tenant storage quota exceeded"))
        }
        val maxUploadBytes = limits.maxUploadFileBytes.coerceAtMost(config.limits.maxUploadFileBytes)
        when (val result = UploadSecurityValidator.validate(filename, bytes, maxUploadBytes)) {
            is UploadValidationResult.Rejected -> call.respond(HttpStatusCode.BadRequest, mapOf("error" to result.reason))
            is UploadValidationResult.Accepted -> {
                val isImage = result.verifiedFormat == AllowedUploadFormat.PNG ||
                    result.verifiedFormat == AllowedUploadFormat.JPEG
                if (isImage && !limits.commissionImagesEnabled) {
                    return@post call.respond(
                        HttpStatusCode.Forbidden,
                        mapOf("error" to "Image uploads in commissions require a Pro or Self-Hosted plan."),
                    )
                }
                store.recordStorageBytes(link.tenantId, bytes.size.toLong())
                call.respond(
                    HttpStatusCode.Created,
                    mapOf(
                        "objectKey" to result.objectKey,
                        "verifiedFormat" to result.verifiedFormat.name,
                        "scanStatus" to result.scanStatus.name,
                        "sha256" to result.sha256Hex,
                    ),
                )
            }
        }
    }
}

private fun io.ktor.server.routing.Route.registerWebhookRoutes(webhookVerifier: WebhookSignatureVerifier?) {
    post("/api/v1/webhooks/stripe") {
        val verifier = webhookVerifier
            ?: return@post call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Webhook secret not configured"))
        val eventId = call.request.header("X-Event-Id").orEmpty()
        val ts = call.request.header("X-Timestamp")?.toLongOrNull()
            ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Missing timestamp"))
        val sig = call.request.header("X-Signature").orEmpty()
        val raw = call.receiveText()
        val nowSec = System.currentTimeMillis() / 1000L
        when (val res = verifier.verifyAndDeduplicate(PaymentProviderKind.STRIPE, eventId, ts, sig, raw, nowSec)) {
            is WebhookVerificationResult.Rejected -> call.respond(HttpStatusCode.Unauthorized, mapOf("error" to res.reason))
            is WebhookVerificationResult.DuplicateIgnored -> call.respond(HttpStatusCode.OK, mapOf("status" to "duplicate_ignored"))
            is WebhookVerificationResult.Verified -> call.respond(HttpStatusCode.OK, mapOf("status" to "verified"))
        }
    }
}

fun main(args: Array<String>) {
    if (args.contains("--mint-official-tag")) {
        val secret = System.getenv("MINTARA_OFFICIAL_KEY").orEmpty()
        val label = System.getenv("MINTARA_OFFICIAL_LABEL")?.ifBlank { null } ?: "mintara-official"
        val minted = OfficialBuildAttestation.mint(secret, label)
        println("MINTARA_IMAGE_TAG=official")
        println("MINTARA_OFFICIAL_TAG=${minted.recognizableTag}")
        println("MINTARA_OFFICIAL_ENVELOPE=${minted.encryptedEnvelope}")
        return
    }
    val config = BackendConfig.fromEnvironment()
    val persistentStore = TenantIsolatedStore(StoreDiskCodec.defaultPersistenceFile())
    embeddedServer(Netty, port = config.port) {
        configureMintaraBackend(config = config, store = persistentStore)
    }.start(wait = true)
}
