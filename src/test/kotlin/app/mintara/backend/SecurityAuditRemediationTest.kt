package app.mintara.backend

import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecurityAuditRemediationTest {
    private val testSecret = "a1b2c3d4e5f6a7b8c9d0e1f2a3b4c5d6e7f8a9b0"
    private val stateKey = "99887766554433221100aabbccddeeff99887766"

    @Test
    fun refusesToStartEncryptedPersistenceWithoutStrongKey() {
        assertFailsWith<IllegalStateException> {
            StoreDiskCodec.requireKey(emptyMap())
        }
        assertFailsWith<IllegalStateException> {
            StoreDiskCodec.requireKey(mapOf("MINTARA_STATE_ENCRYPTION_KEY" to "short"))
        }
        assertFailsWith<IllegalStateException> {
            StoreDiskCodec.requireKey(mapOf("MINTARA_STATE_ENCRYPTION_KEY" to "CHANGE_ME_32_CHARS_PLACEHOLDER_VALUE"))
        }
        assertNotNull(StoreDiskCodec.requireKey(mapOf("MINTARA_STATE_ENCRYPTION_KEY" to stateKey)))
    }

    @Test
    fun rateLimiterEvictsExpiredIpKeysFromMemory() {
        val limiter = RequestRateLimiter(limit = 5, windowMs = 60_000L)
        assertTrue(limiter.allow("login:198.51.100.10", now = 1_000L))
        assertTrue(limiter.allow("login:198.51.100.11", now = 2_000L))
        assertEquals(2, limiter.activeKeyCount())

        val evicted = limiter.evictExpired(now = 70_000L)
        assertEquals(2, evicted)
        assertEquals(0, limiter.activeKeyCount())
    }

    @Test
    fun uploadPipelineFailsClosedWithoutScannerAndEnforcesQuarantineAccessControls() = testApplication {
        val tempDir = Files.createTempDirectory("mintara-quarantine-test").toFile()
        val quarantine = QuarantineFileStore(tempDir, QuarantineFileStore.keyFromSecret(stateKey))
        val store = TenantIsolatedStore(persistenceBackend = null, quarantineFileStore = quarantine)
        store.registerToken("tok-maker", "tenant-maker")
        store.registerToken("tok-other", "tenant-other")

        var nextScanResult = MalwareScanStatus.SCAN_UNAVAILABLE
        val mockScanner = object : MalwareScannerHook {
            override fun scan(bytes: ByteArray, format: AllowedUploadFormat): MalwareScanStatus = nextScanResult
        }

        application {
            configureMintaraBackend(
                config = BackendConfig(jwtSecret = testSecret, webhookSigningSecret = null),
                store = store,
                malwareScanner = mockScanner,
            )
        }

        val linkResp = client.post("/api/v1/public-links") {
            header(HttpHeaders.Authorization, "Bearer tok-maker")
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(CreatePublicLinkRequest(title = "Scan Test Link")))
        }
        val link = Json.decodeFromString<CreatePublicLinkResponse>(linkResp.bodyAsText())
        val stlBytes = "solid part\nendsolid part\n".toByteArray()

        // 1. Unavailable scanner -> 503 ServiceUnavailable (never accepted as clean)
        nextScanResult = MalwareScanStatus.SCAN_UNAVAILABLE
        val unavail = client.post("/public/r/${link.rawToken}/upload") {
            header("X-Upload-Filename", "part.stl")
            setBody(stlBytes)
        }
        assertEquals(HttpStatusCode.ServiceUnavailable, unavail.status)

        // 2. Infected file -> 400 BadRequest
        nextScanResult = MalwareScanStatus.QUARANTINED
        val infected = client.post("/public/r/${link.rawToken}/upload") {
            header("X-Upload-Filename", "part.stl")
            setBody(stlBytes)
        }
        assertEquals(HttpStatusCode.BadRequest, infected.status)

        // 3. Clean file -> stored encrypted on disk, downloadable by owner, blocked for other tenant
        nextScanResult = MalwareScanStatus.CLEAN
        val clean = client.post("/public/r/${link.rawToken}/upload") {
            header("X-Upload-Filename", "part.stl")
            setBody(stlBytes)
        }
        assertEquals(HttpStatusCode.Created, clean.status)
        val uploadId = Regex("\"uploadId\":\"([^\"]+)\"").find(clean.bodyAsText())!!.groupValues[1]

        val otherGet = client.get("/api/v1/uploads/$uploadId") {
            header(HttpHeaders.Authorization, "Bearer tok-other")
        }
        assertEquals(HttpStatusCode.NotFound, otherGet.status)

        val ownerGet = client.get("/api/v1/uploads/$uploadId") {
            header(HttpHeaders.Authorization, "Bearer tok-maker")
        }
        assertEquals(HttpStatusCode.OK, ownerGet.status)
        assertContentEquals(stlBytes, ownerGet.bodyAsBytes())

        // 4. Delete upload removes file from quarantine disk
        val delResp = client.delete("/api/v1/uploads/$uploadId") {
            header(HttpHeaders.Authorization, "Bearer tok-maker")
        }
        assertEquals(HttpStatusCode.NoContent, delResp.status)
        assertNull(quarantine.readDecrypted("tenant-maker", uploadId))
        tempDir.deleteRecursively()
    }

    @Test
    fun recoveryPreventsEnumerationAndExportIncludesEncryptedBackupWithoutSecrets() = testApplication {
        val tempDir = Files.createTempDirectory("mintara-del-test").toFile()
        val quarantine = QuarantineFileStore(tempDir, QuarantineFileStore.keyFromSecret(stateKey))
        val store = TenantIsolatedStore(persistenceBackend = null, quarantineFileStore = quarantine)
        val sentEmails = mutableListOf<String>()
        val fakeMailer = object : EmailOtpSender, TransactionalEmailSender {
            override fun sendOtpEmail(toEmail: String, code: String, purpose: String) {
                sentEmails += "$toEmail:$code"
            }

            override fun sendEmail(toEmail: String, subject: String, textBody: String, htmlBody: String?) {
                sentEmails += "$toEmail:$subject"
            }
        }

        application {
            configureMintaraBackend(
                config = BackendConfig(jwtSecret = testSecret, webhookSigningSecret = null, requireEmail2fa = false),
                store = store,
                emailOtpSender = fakeMailer,
                transactionalMailer = fakeMailer,
            )
        }

        // Register user
        val regResp = client.post("/api/v1/auth/register") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(AuthRegisterRequest("alice@example.com", "StrongPass123!")))
        }
        assertEquals(HttpStatusCode.Created, regResp.status)
        val session = Json.decodeFromString<AuthSessionResponse>(regResp.bodyAsText())

        // Upload E2EE backup + submit support ticket
        val putBackup = client.put("/api/v1/sync/encrypted-backup") {
            header(HttpHeaders.Authorization, "Bearer ${session.accessToken}")
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(EncryptedBackupEnvelope(schemaVersion = 2, ciphertext = "e2ee-v2:salt:iv:mac:ct")))
        }
        assertEquals(HttpStatusCode.OK, putBackup.status)

        val supResp = client.post("/api/v1/public/support") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(PublicSupportRequest("alice@example.com", "Help", "Testing support deletion")))
        }
        assertEquals(HttpStatusCode.Created, supResp.status)

        // Recovery request: identical HTTP 202 + uniform shape for existing AND unknown emails
        val recExisting = client.post("/api/v1/auth/recover/request") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(AccountRecoveryRequest("alice@example.com")))
        }
        val recUnknown = client.post("/api/v1/auth/recover/request") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(AccountRecoveryRequest("nobody@example.com")))
        }
        assertEquals(HttpStatusCode.Accepted, recExisting.status)
        assertEquals(HttpStatusCode.Accepted, recUnknown.status)
        assertTrue(recExisting.bodyAsText().contains("If that account exists"))
        assertTrue(recUnknown.bodyAsText().contains("If that account exists"))

        // Export includes encryptedBackup and supportTickets, NEVER passwordHash
        val exportResp = client.get("/api/v1/auth/export") {
            header(HttpHeaders.Authorization, "Bearer ${session.accessToken}")
        }
        assertEquals(HttpStatusCode.OK, exportResp.status)
        val exportBody = exportResp.bodyAsText()
        assertTrue(exportBody.contains("e2ee-v2:salt:iv:mac:ct"))
        assertTrue(exportBody.contains("Testing support deletion"))
        assertFalse(exportBody.contains("passwordHash"))
        assertFalse(exportBody.contains("pbkdf2:"))

        // Delete account removes account, backup, and matching support tickets
        val delResp = client.delete("/api/v1/auth/account") {
            header(HttpHeaders.Authorization, "Bearer ${session.accessToken}")
        }
        assertEquals(HttpStatusCode.NoContent, delResp.status)
        assertNull(store.getEncryptedBackup(session.tenantId))
        assertTrue(store.listSupportTickets().none { it.email.equals("alice@example.com", ignoreCase = true) })
        tempDir.deleteRecursively()
    }

    @Test
    fun retentionCleanupPurgesExpiredTokensNoncesTicketsCrashesAndUploads() {
        val tempDir = Files.createTempDirectory("mintara-retention-test").toFile()
        val quarantine = QuarantineFileStore(tempDir, QuarantineFileStore.keyFromSecret(stateKey))
        val store = TenantIsolatedStore(persistenceBackend = null, quarantineFileStore = quarantine)
        val session = store.registerAccount("ret@example.com", "StrongPass123!", "EU")!!
        store.revokeAdminSessionNonce("old-nonce", expiresAtEpochSec = 100L)
        store.createSupportTicket("ret@example.com", "Old ticket", "Details here", "EU")
        store.recordAnonymousCrash("1.0.0", "Android", "EU", "Sample crash")
        val accepted = UploadValidationResult.Accepted(
            uploadId = "up-1",
            objectKey = "quarantine/up-1",
            sanitizedFilename = "a.stl",
            verifiedFormat = AllowedUploadFormat.STL,
            sha256Hex = "abc",
            scanStatus = MalwareScanStatus.CLEAN,
            sizeBytes = 10,
        )
        store.recordUploadedFile(session.tenantId, "link-1", accepted, "solid a\nendsolid a".toByteArray(), retentionMs = 1_000L)

        val futureUtc = System.currentTimeMillis() + 100L * 24L * 60L * 60L * 1000L
        val purged = store.runRetentionCleanup(nowUtc = futureUtc)
        assertTrue(purged >= 4)
        assertTrue(store.listSupportTickets().isEmpty())
        assertTrue(store.listCrashReports().isEmpty())
        assertTrue(store.listUploadsForTenant(session.tenantId).isEmpty())
        assertFalse("old-nonce" in store.revokedAdminNonces)
        tempDir.deleteRecursively()
    }

    @Test
    fun chatModerationBlocksAbuseAndMakerCanReportAndBlockClient() = testApplication {
        val store = TenantIsolatedStore()
        val session = store.registerAccount("maker-mod@example.com", "StrongPass123!", "EU")!!
        val link = store.createPublicLink(session.tenantId, CreatePublicLinkRequest(title = "Art Link"))
        val storedLink = store.getActivePublicLink(link.rawToken, System.currentTimeMillis())!!
        val (sub, trackToken) = store.createTrackedSubmission(
            storedLink,
            CustomerSubmissionRequest(
                customerName = "Mallory",
                customerContact = "mallory@example.com",
                requestedItem = "Badge",
                desiredMaterial = "PLA",
                desiredColor = "Red",
                privacyAccepted = true,
            ),
        )

        application {
            configureMintaraBackend(
                config = BackendConfig(jwtSecret = testSecret, webhookSigningSecret = null),
                store = store,
            )
        }

        // 1. Abusive / phishing IP link blocked by auto-moderation
        val badMsg = client.post("/public/c/$trackToken/messages") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(PublicClientChatPostRequest("free crypto at http://192.168.1.50/steal")))
        }
        assertEquals(HttpStatusCode.BadRequest, badMsg.status)
        assertTrue(badMsg.bodyAsText().contains("chat moderation"))

        // 2. Clean message accepted
        val okMsg = client.post("/public/c/$trackToken/messages") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(PublicClientChatPostRequest("Hi, can we do matte blue?")))
        }
        assertEquals(HttpStatusCode.Created, okMsg.status)

        // 3. Maker reports & blocks client -> creates ticket and blocks future client messages
        val rep = client.post("/api/v1/commissions/web-${sub.submissionId}/report") {
            header(HttpHeaders.Authorization, "Bearer ${session.accessToken}")
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(CommissionAbuseReportRequest(reason = "Spam links", blockClient = true)))
        }
        assertEquals(HttpStatusCode.Created, rep.status)
        assertTrue(store.listSupportTickets().any { it.subject.contains("Moderation Report") })

        val afterBlock = client.post("/public/c/$trackToken/messages") {
            contentType(ContentType.Application.Json)
            setBody(Json.encodeToString(PublicClientChatPostRequest("Hello again")))
        }
        assertEquals(HttpStatusCode.Forbidden, afterBlock.status)

        // 4. Maker deletes web commission -> submission, tracking link, and chat are removed permanently
        val delResp = client.delete("/api/v1/commissions/web-${sub.submissionId}") {
            header(HttpHeaders.Authorization, "Bearer ${session.accessToken}")
        }
        assertEquals(HttpStatusCode.OK, delResp.status)
        assertEquals(null, store.findSubmissionForTenant(session.tenantId, "web-${sub.submissionId}"))
        assertEquals(null, store.buildTrackState(trackToken))
    }
}
