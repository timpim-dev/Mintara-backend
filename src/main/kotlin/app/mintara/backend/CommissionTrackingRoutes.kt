package app.mintara.backend

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.concurrent.CompletableFuture

@Serializable
data class PublicCommissionTrackStateDto(
    val submissionId: String,
    val linkTitle: String,
    val customerName: String,
    val requestedItem: String,
    val status: String,
    val statusLabel: String,
    val progressPercent: Int,
    val quotedPriceMinor: Long,
    val currencyCode: String,
    val maxMessageChars: Int,
    val messages: List<StoredWebChatMessage>,
)

@Serializable
data class PublicClientChatPostRequest(
    val body: String,
)

@Serializable
data class OrderEmbedWirePayload(
    val title: String,
    val clientName: String,
    val clientEmail: String,
    val category: String = "Custom",
    val budgetFormatted: String = "Open Quote",
    val comments: String = "",
    val linkTitle: String = "Commission Request",
    val refId: String = "",
)

internal fun encodeOrderEmbedMessage(sub: StoredWebSubmission): String {
    val payload = OrderEmbedWirePayload(
        title = sub.requestedItem,
        clientName = sub.customerName,
        clientEmail = sub.customerContact,
        category = sub.desiredMaterial.ifBlank { "Custom" },
        budgetFormatted = MintaraBrandedEmailTemplates.formatMinorMoney(sub.budgetMinor, sub.currencyCode),
        comments = sub.notes,
        linkTitle = sub.linkTitle,
        refId = sub.submissionId.take(8).uppercase(),
    )
    return "[Order Embed]" + Json.encodeToString(payload)
}

internal object PublicCommissionTrackHtml {
    private val template: String by lazy {
        val stream = requireNotNull(
            PublicCommissionTrackHtml::class.java.classLoader.getResourceAsStream("public/commission_track.html"),
        ) { "Missing public/commission_track.html resource" }
        stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun renderActive(rawTrackToken: String, state: PublicCommissionTrackStateDto): String = template
        .replace("{{PAGE_TITLE}}", escapeHtml(state.requestedItem))
        .replace("{{INVALID_CLASS}}", "hidden")
        .replace("{{ACTIVE_CLASS}}", "")
        .replace("{{TRACK_TOKEN_JSON}}", Json.encodeToString(rawTrackToken))
        .replace("{{INITIAL_STATE_JSON}}", Json.encodeToString(state))

    fun renderInvalid(): String = template
        .replace("{{PAGE_TITLE}}", "Tracking Link Unavailable")
        .replace("{{INVALID_CLASS}}", "")
        .replace("{{ACTIVE_CLASS}}", "hidden")
        .replace("{{TRACK_TOKEN_JSON}}", "\"\"")
        .replace("{{INITIAL_STATE_JSON}}", "null")

    private fun escapeHtml(raw: String): String = raw
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

internal fun isValidEmailContact(raw: String): Boolean {
    val clean = raw.trim()
    val at = clean.indexOf('@')
    if (at <= 0 || at != clean.lastIndexOf('@')) return false
    val domain = clean.substring(at + 1)
    return domain.length >= 3 && domain.contains('.') && !clean.contains(' ')
}

@Serializable
data class CommissionAbuseReportRequest(
    val reason: String,
    val blockClient: Boolean = false,
)

internal object ChatModerationFilter {
    private val blockedTerms = listOf(
        "kys",
        "kill yourself",
        "nigger",
        "faggot",
        "retard",
        "cp ",
        "csam",
        "free crypto",
        "claim your prize",
        "whatsapp me at",
    )
    private val suspiciousUrlRegex = Regex("https?://\\d+\\.\\d+\\.\\d+\\.\\d+", RegexOption.IGNORE_CASE)

    fun check(body: String): String? {
        val lower = body.lowercase()
        if (blockedTerms.any { lower.contains(it) }) {
            return "Message blocked by chat moderation: abusive or prohibited content detected."
        }
        if (suspiciousUrlRegex.containsMatchIn(lower)) {
            return "Message blocked by chat moderation: direct IP links are not permitted."
        }
        if (body.length >= 12 && body.all { !it.isLetterOrDigit() }) {
            return "Message blocked by chat moderation: invalid spam content."
        }
        return null
    }
}

internal fun statusDisplayLabel(status: String): Pair<String, Int> = when (status.uppercase()) {
    "INQUIRY" -> "Inquiry" to 15
    "REQUESTED" -> "Requested" to 22
    "QUOTED" -> "Quoted" to 38
    "AWAITING_APPROVAL" -> "Awaiting Approval" to 48
    "ACCEPTED" -> "Accepted" to 60
    "IN_PROGRESS" -> "In Progress" to 78
    "REVISION" -> "Revision" to 84
    "DELIVERED" -> "Delivered" to 94
    "COMPLETED" -> "Completed" to 100
    "CANCELLED" -> "Declined / Cancelled" to 100
    else -> status to 25
}

internal fun TenantIsolatedStore.createTrackedSubmission(
    link: StoredPublicLink,
    sub: CustomerSubmissionRequest,
): Pair<StoredWebSubmission, String> {
    link.requestCount++
    val subId = BackendIdGenerator.newUuid()
    val rawTrackToken = BackendIdGenerator.randomHexToken(32)
    val trackHash = sha256Hex(rawTrackToken)
    val trackPath = "/public/c/$rawTrackToken"
    val now = System.currentTimeMillis()
    val cleanNotes = sub.notes?.trim().orEmpty()
    val stored = StoredWebSubmission(
        submissionId = subId,
        tenantId = link.tenantId,
        customerName = sub.customerName.trim(),
        customerContact = sub.customerContact.trim(),
        requestedItem = sub.requestedItem.trim(),
        notes = cleanNotes,
        budgetMinor = sub.budgetMinor,
        currencyCode = sub.currencyCode.uppercase(),
        createdAtUtc = now,
        linkTitle = link.view.title,
        desiredMaterial = sub.desiredMaterial.trim().ifBlank { "Custom" },
        desiredColor = sub.desiredColor.trim().ifBlank { "Standard" },
        quantity = sub.quantity.coerceAtLeast(1),
        trackingTokenHash = trackHash,
        trackingPath = trackPath,
        status = "REQUESTED",
        quotedPriceMinor = sub.budgetMinor,
    )
    webSubmissionsByTenant.computeIfAbsent(link.tenantId) { mutableListOf() }.add(stored)
    webSubmissionsByTrackHash[trackHash] = stored
    webChatBySubmission.computeIfAbsent(subId) { mutableListOf() }.add(
        StoredWebChatMessage(
            messageId = "init-$subId",
            submissionId = subId,
            senderRole = "CLIENT",
            body = encodeOrderEmbedMessage(stored),
            sentAtUtc = now,
        ),
    )
    persistState()
    return stored to rawTrackToken
}

internal fun TenantIsolatedStore.findSubmissionForTenant(tenantId: String, rawCommissionId: String): StoredWebSubmission? {
    val cleanId = rawCommissionId.removePrefix("web-")
    return webSubmissionsByTenant[tenantId]?.firstOrNull { it.submissionId == cleanId }
}

internal fun TenantIsolatedStore.deleteSubmissionForTenant(tenantId: String, rawCommissionId: String): Boolean {
    val cleanId = rawCommissionId.removePrefix("web-")
    val list = webSubmissionsByTenant[tenantId] ?: return false
    val target = list.firstOrNull { it.submissionId == cleanId } ?: return false
    list.remove(target)
    if (target.trackingTokenHash.isNotBlank()) {
        webSubmissionsByTrackHash.remove(target.trackingTokenHash)
    }
    webChatBySubmission.remove(target.submissionId)
    persistState()
    return true
}

internal fun TenantIsolatedStore.appendSyncedWebChatMessage(
    submission: StoredWebSubmission,
    senderRole: String,
    body: String,
    preferredMessageId: String? = null,
): StoredWebChatMessage {
    val list = webChatBySubmission.computeIfAbsent(submission.submissionId) { mutableListOf() }
    val msgId = preferredMessageId?.takeIf { it.isNotBlank() } ?: BackendIdGenerator.newUuid()
    val existing = list.firstOrNull { it.messageId == msgId }
    if (existing != null) return existing
    val msg = StoredWebChatMessage(
        messageId = msgId,
        submissionId = submission.submissionId,
        senderRole = senderRole,
        body = body,
        sentAtUtc = System.currentTimeMillis(),
    )
    list.add(msg)
    persistState()
    return msg
}

internal fun TenantIsolatedStore.buildTrackState(rawTrackToken: String): PublicCommissionTrackStateDto? {
    if (rawTrackToken.isBlank()) return null
    val sub = webSubmissionsByTrackHash[sha256Hex(rawTrackToken)] ?: return null
    val limits = limitsForTenant(sub.tenantId)
    val (label, pct) = statusDisplayLabel(sub.status)
    val msgs = webChatBySubmission[sub.submissionId]?.toList().orEmpty()
    return PublicCommissionTrackStateDto(
        submissionId = sub.submissionId,
        linkTitle = sub.linkTitle,
        customerName = sub.customerName,
        requestedItem = sub.requestedItem,
        status = sub.status,
        statusLabel = label,
        progressPercent = pct,
        quotedPriceMinor = sub.quotedPriceMinor,
        currencyCode = sub.currencyCode,
        maxMessageChars = limits.maxMessageChars,
        messages = msgs,
    )
}

internal fun dispatchCommissionTrackingEmail(
    mailer: TransactionalEmailSender?,
    store: TenantIsolatedStore,
    call: ApplicationCall,
    config: BackendConfig,
    submission: StoredWebSubmission,
    trackingPath: String,
    async: Boolean = true,
) {
    if (mailer == null) return
    val rawHost = (call.request.header("X-Forwarded-Host") ?: call.request.header("Host")).orEmpty().trim()
    val protoHeader = call.request.header("X-Forwarded-Proto").orEmpty()
    val cfVisitor = call.request.header("CF-Visitor").orEmpty()
    val isPlainLocalHttp = protoHeader.contains("http", true) &&
        !protoHeader.contains("https", true) &&
        !cfVisitor.contains("https", true) &&
        (rawHost.startsWith("localhost") || rawHost.startsWith("127.0.0.1"))
    val scheme = if (isPlainLocalHttp) "http" else "https"
    val host = rawHost.ifBlank { config.adminDomain }
    val fullUrl = "$scheme://$host$trackingPath"
    val subject = "Mintara Order & Live Chat • ${submission.requestedItem}"
    val budgetLabel = MintaraBrandedEmailTemplates.formatMinorMoney(submission.budgetMinor, submission.currencyCode)
    val textBody = buildString {
        appendLine("Hi ${submission.customerName},")
        appendLine()
        appendLine("Your commission request \"${submission.requestedItem}\" ($budgetLabel • ${submission.desiredMaterial}) is live!")
        if (submission.notes.isNotBlank()) {
            appendLine("Comments: ${submission.notes}")
        }
        appendLine()
        appendLine("Open live tracking & chat:")
        appendLine(fullUrl)
        appendLine()
        appendLine("Reference ID: #${submission.submissionId.take(8).uppercase()}")
    }
    val htmlBody = MintaraBrandedEmailTemplates.renderCommissionerTrackingHtml(submission, fullUrl)
    val creatorEmail = store.accountsByTenant[submission.tenantId]?.email
        ?.takeIf { it.contains("@") && !it.endsWith("@mintara.local") }

    val sendTask = Runnable {
        runCatching { mailer.sendEmail(submission.customerContact, subject, textBody, htmlBody) }
        if (creatorEmail != null && !creatorEmail.equals(submission.customerContact, ignoreCase = true)) {
            val creatorSubject = "New Commission Request • ${submission.requestedItem} ($budgetLabel)"
            val creatorText = "New request from ${submission.customerName} (${submission.customerContact}): " +
                "${submission.requestedItem} ($budgetLabel). Comments: ${submission.notes}"
            val creatorHtml = MintaraBrandedEmailTemplates.renderCreatorAlertHtml(submission)
            runCatching { mailer.sendEmail(creatorEmail, creatorSubject, creatorText, creatorHtml) }
        }
    }
    if (async) {
        CompletableFuture.runAsync(sendTask)
    } else {
        sendTask.run()
    }
}

internal fun Route.registerCommissionTrackingRoutes(store: TenantIsolatedStore) {
    get("/public/c/{trackToken}") { respondPublicTrackPageOrJson(call, store) }
    get("/api/public/c/{trackToken}") { respondPublicTrackPageOrJson(call, store) }
    get("/public/c/{trackToken}/state") { respondPublicTrackJsonOnly(call, store) }
    get("/api/public/c/{trackToken}/state") { respondPublicTrackJsonOnly(call, store) }
    post("/public/c/{trackToken}/messages") { handlePublicTrackClientMessage(call, store) }
    post("/api/public/c/{trackToken}/messages") { handlePublicTrackClientMessage(call, store) }

    get("/api/v1/commissions/{commissionId}/messages") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val sub = store.findSubmissionForTenant(tenantId, call.parameters["commissionId"].orEmpty())
            ?: return@get call.respond(HttpStatusCode.OK, emptyList<StoredWebChatMessage>())
        val msgs = store.webChatBySubmission[sub.submissionId]?.toList().orEmpty()
        call.respond(HttpStatusCode.OK, msgs)
    }

    patch("/api/v1/commissions/{commissionId}/status") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@patch call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val sub = store.findSubmissionForTenant(tenantId, call.parameters["commissionId"].orEmpty())
            ?: return@patch call.respond(HttpStatusCode.NotFound, mapOf("error" to "Web submission not found"))
        val req = call.receive<UpdateCommissionStatusRequest>()
        sub.status = req.status.trim().uppercase()
        req.quotedPriceMinor?.let { sub.quotedPriceMinor = it }
        store.persistState()
        call.respond(HttpStatusCode.OK, sub)
    }

    delete("/api/v1/commissions/{commissionId}") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@delete call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val commissionId = call.parameters["commissionId"].orEmpty()
        val deleted = store.deleteSubmissionForTenant(tenantId, commissionId)
        call.respond(HttpStatusCode.OK, mapOf("status" to if (deleted) "deleted" else "not_found"))
    }

    registerCommissionModerationRoutes(store)
}

private fun Route.registerCommissionModerationRoutes(store: TenantIsolatedStore) {

    post("/api/v1/commissions/{commissionId}/block") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val sub = store.findSubmissionForTenant(tenantId, call.parameters["commissionId"].orEmpty())
            ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Commission not found"))
        sub.blocked = true
        sub.status = "CANCELLED"
        store.persistState()
        call.respond(HttpStatusCode.OK, mapOf("status" to "blocked", "submissionId" to sub.submissionId))
    }

    post("/api/v1/commissions/{commissionId}/report") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val commissionId = call.parameters["commissionId"].orEmpty()
        val req = call.receive<CommissionAbuseReportRequest>()
        val reason = req.reason.trim().ifBlank { "Abusive or spam user content" }.take(1000)
        val reporterEmail = store.accountsByTenant[tenantId]?.email ?: "$tenantId@mintara.local"
        val sub = store.findSubmissionForTenant(tenantId, commissionId)
        if (req.blockClient && sub != null) {
            sub.blocked = true
            sub.status = "CANCELLED"
        }
        val ticket = store.createSupportTicket(
            email = reporterEmail,
            subject = "[Moderation Report] Commission $commissionId",
            message = "Client: ${sub?.customerName ?: "local"} (${sub?.customerContact ?: "n/a"})\nReason: $reason",
            continent = store.accountsByTenant[tenantId]?.region ?: "UNSPECIFIED",
        )
        call.respond(HttpStatusCode.Created, mapOf("status" to "reported", "ticketId" to ticket.id))
    }
}

private suspend fun respondPublicTrackPageOrJson(call: ApplicationCall, store: TenantIsolatedStore) {
    val token = call.parameters["trackToken"].orEmpty()
    val wantsHtml = call.request.header("Accept").orEmpty().contains("text/html", ignoreCase = true)
    val state = store.buildTrackState(token)
    if (wantsHtml) {
        call.response.header(
            "Content-Security-Policy",
            "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'",
        )
        if (state == null) {
            call.respondText(PublicCommissionTrackHtml.renderInvalid(), ContentType.Text.Html, HttpStatusCode.NotFound)
        } else {
            call.respondText(PublicCommissionTrackHtml.renderActive(token, state), ContentType.Text.Html, HttpStatusCode.OK)
        }
    } else if (state == null) {
        call.respond(HttpStatusCode.NotFound, mapOf("error" to "Tracking link invalid or not found"))
    } else {
        call.respond(HttpStatusCode.OK, state)
    }
}

private suspend fun respondPublicTrackJsonOnly(call: ApplicationCall, store: TenantIsolatedStore) {
    val token = call.parameters["trackToken"].orEmpty()
    val state = store.buildTrackState(token)
        ?: return call.respond(HttpStatusCode.NotFound, mapOf("error" to "Tracking link invalid or not found"))
    call.respond(HttpStatusCode.OK, state)
}

private suspend fun handlePublicTrackClientMessage(call: ApplicationCall, store: TenantIsolatedStore) {
    val token = call.parameters["trackToken"].orEmpty()
    val sub = store.webSubmissionsByTrackHash[sha256Hex(token)]
        ?: return call.respond(HttpStatusCode.NotFound, mapOf("error" to "Tracking link invalid or not found"))
    val req = call.receive<PublicClientChatPostRequest>()
    val clean = req.body.trim()
    val limits = store.limitsForTenant(sub.tenantId)
    val moderationViolation = ChatModerationFilter.check(clean)
    val rejected = when {
        sub.blocked -> HttpStatusCode.Forbidden to "Messaging has been blocked for this commission."
        clean.isEmpty() -> HttpStatusCode.BadRequest to "Message cannot be empty"
        moderationViolation != null -> HttpStatusCode.BadRequest to moderationViolation
        clean.length > limits.maxMessageChars ->
            HttpStatusCode.Forbidden to "Message exceeds limit of ${limits.maxMessageChars} characters."
        else -> null
    }
    if (rejected != null) {
        return call.respond(rejected.first, mapOf("error" to rejected.second))
    }
    store.recordCommissionMessage(sub.tenantId, "web-${sub.submissionId}", "CLIENT", clean)
    val saved = store.appendSyncedWebChatMessage(sub, "CLIENT", clean)
    call.respond(HttpStatusCode.Created, saved)
}
