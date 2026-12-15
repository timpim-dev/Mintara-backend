package app.mintara.backend

import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.defaultheaders.DefaultHeaders
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.concurrent.ConcurrentHashMap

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
    val message: String = "Submission received and queued for maker review.",
)

class TenantIsolatedStore {
    // Maps bearer token -> tenantId (replaced by JWT/DB session store in production deployment)
    private val validTokens = ConcurrentHashMap<String, String>()
    private val seenSyncOps = ConcurrentHashMap<String, Boolean>()
    private val tenantSyncData = ConcurrentHashMap<String, MutableMap<String, Map<String, String>>>()
    private val publicLinksByHash = ConcurrentHashMap<String, StoredPublicLink>()
    private val publicLinksById = ConcurrentHashMap<String, StoredPublicLink>()
    private val submissionsByTenant = ConcurrentHashMap<String, MutableList<CustomerSubmissionRequest>>()

    fun registerToken(token: String, tenantId: String) {
        validTokens[token] = tenantId
    }

    fun revokeToken(token: String) {
        validTokens.remove(token)
    }

    fun resolveTenant(authHeader: String?): String? {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) return null
        val token = authHeader.removePrefix("Bearer ").trim()
        return validTokens[token]
    }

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
            maxRequests = req.maxRequests.coerceIn(1, 500),
            expiresAtUtc = req.expiresAtUtc,
        )
        publicLinksByHash[hash] = stored
        publicLinksById[linkId] = stored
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
        return true
    }

    internal fun recordSubmission(link: StoredPublicLink, sub: CustomerSubmissionRequest): String {
        link.requestCount++
        submissionsByTenant.computeIfAbsent(link.tenantId) { mutableListOf() }.add(sub)
        return BackendIdGenerator.newUuid()
    }
}

fun Application.configureMintaraBackend(
    config: BackendConfig,
    store: TenantIsolatedStore = TenantIsolatedStore(),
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
        get("/api/v1/capabilities") {
            call.respond(
                CapabilitiesResponse(
                    supportsPayments = config.stripeConfigured || config.revolutConfigured,
                    supportsMessaging = config.messagingConfiguredChannels.isNotEmpty(),
                    databaseProvider = activeDbName,
                    officialIdentity = config.officialIdentity,
                    limits = config.limits,
                ),
            )
        }
        registerSyncRoutes(store)
        registerPublicLinkRoutes(store, config)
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
}

private fun io.ktor.server.routing.Route.registerPublicLinkRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
) {
    post("/api/v1/public-links") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val req = call.receive<CreatePublicLinkRequest>()
        call.respond(HttpStatusCode.Created, store.createPublicLink(tenantId, req))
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
    get("/public/r/{token}") {
        val token = call.parameters["token"].orEmpty()
        val link = store.getActivePublicLink(token, System.currentTimeMillis())
            ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "Link invalid, expired, or revoked"))
        call.respond(HttpStatusCode.OK, link.view)
    }
    post("/public/r/{token}/submit") {
        val token = call.parameters["token"].orEmpty()
        val link = store.getActivePublicLink(token, System.currentTimeMillis())
            ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Link invalid, expired, or revoked"))
        val req = call.receive<CustomerSubmissionRequest>()
        if (!req.privacyAccepted || req.customerName.isBlank() || req.requestedItem.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Privacy acceptance and item details required"))
        }
        val subId = store.recordSubmission(link, req)
        call.respond(HttpStatusCode.Created, SubmissionReceiptResponse(submissionId = subId))
    }
    post("/public/r/{token}/upload") {
        val token = call.parameters["token"].orEmpty()
        val link = store.getActivePublicLink(token, System.currentTimeMillis())
            ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Link invalid, expired, or revoked"))
        if (!link.view.allowFileUploads) {
            return@post call.respond(HttpStatusCode.Forbidden, mapOf("error" to "File uploads disabled on this link"))
        }
        val filename = call.request.header("X-Upload-Filename").orEmpty()
        val bytes = call.receive<ByteArray>()
        when (val result = UploadSecurityValidator.validate(filename, bytes, config.limits.maxUploadFileBytes)) {
            is UploadValidationResult.Rejected -> call.respond(HttpStatusCode.BadRequest, mapOf("error" to result.reason))
            is UploadValidationResult.Accepted -> call.respond(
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
    embeddedServer(Netty, port = config.port) {
        configureMintaraBackend(config)
    }.start(wait = true)
}
