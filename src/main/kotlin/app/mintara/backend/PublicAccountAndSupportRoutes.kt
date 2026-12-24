package app.mintara.backend

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.Serializable

@Serializable
data class PublicAccountDeleteRequest(
    val email: String,
    val password: String,
)

@Serializable
data class AccountRecoveryRequest(
    val email: String,
)

@Serializable
data class AccountRecoveryConfirmRequest(
    val challengeId: String,
    val code: String,
    val newPassword: String,
)

@Serializable
data class PublicSupportRequest(
    val email: String,
    val subject: String,
    val message: String,
    val continent: String = "UNSPECIFIED",
)

@Serializable
data class SupportStatusPatchRequest(
    val status: String,
)

@Serializable
data class AnonymousCrashTelemetryRequest(
    val appVersion: String = "unknown",
    val platform: String = "Android",
    val continentCode: String = "UNSPECIFIED",
    val summary: String,
)

internal fun extractClientIp(call: ApplicationCall): String =
    call.request.header("CF-Connecting-IP")?.trim()?.takeIf { it.isNotEmpty() }
        ?: call.request.header("X-Forwarded-For")?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() }
        ?: call.request.local.remoteHost

internal fun TenantIsolatedStore.findTenantIdByEmail(email: String): String? =
    tenantIdByEmail[email.trim().lowercase()]

internal fun TenantIsolatedStore.verifyAccountCredentials(email: String, password: String): String? {
    val tenantId = findTenantIdByEmail(email) ?: return null
    val acc = accountsByTenant[tenantId] ?: return null
    return if (PasswordHasher.verify(password, acc.passwordHash)) tenantId else null
}

internal fun TenantIsolatedStore.resetPasswordForTenant(tenantId: String, newPassword: String): Boolean {
    val acc = accountsByTenant[tenantId] ?: return false
    acc.passwordHash = PasswordHasher.hash(newPassword)
    acc.lastActiveUtc = System.currentTimeMillis()
    validTokens.entries.removeIf { it.value.substringBefore('|') == tenantId }
    persistState()
    return true
}

internal fun TenantIsolatedStore.createSupportTicket(
    email: String,
    subject: String,
    message: String,
    continent: String,
): SupportTicketRecord {
    val ticket = SupportTicketRecord(
        id = BackendIdGenerator.randomHexToken(16).take(12).uppercase(),
        email = email.take(160),
        subject = subject.take(120),
        message = message.take(2000),
        continent = continent.take(24),
        createdAtUtc = System.currentTimeMillis(),
    )
    synchronized(supportTickets) {
        supportTickets.add(0, ticket)
        if (supportTickets.size > 200) supportTickets.removeAt(supportTickets.lastIndex)
    }
    persistState()
    return ticket
}

internal fun TenantIsolatedStore.listSupportTickets(): List<SupportTicketRecord> =
    synchronized(supportTickets) { supportTickets.toList() }

internal fun TenantIsolatedStore.updateSupportTicketStatus(ticketId: String, status: String): SupportTicketRecord? {
    val normalized = if (status.equals("RESOLVED", ignoreCase = true)) "RESOLVED" else "OPEN"
    val updated = synchronized(supportTickets) {
        val idx = supportTickets.indexOfFirst { it.id == ticketId }
        if (idx < 0) return@synchronized null
        val next = supportTickets[idx].copy(status = normalized)
        supportTickets[idx] = next
        next
    }
    if (updated != null) persistState()
    return updated
}

internal fun TenantIsolatedStore.recordAnonymousCrash(
    appVersion: String,
    platform: String,
    continentCode: String,
    summary: String,
): AnonymousCrashRecord {
    val rec = AnonymousCrashRecord(
        id = BackendIdGenerator.randomHexToken(16).take(12).uppercase(),
        appVersion = appVersion,
        platform = platform,
        continentCode = continentCode.ifBlank { "UNSPECIFIED" },
        summary = summary,
        receivedAtUtc = System.currentTimeMillis(),
    )
    synchronized(crashReports) {
        crashReports.add(0, rec)
        if (crashReports.size > 150) crashReports.removeAt(crashReports.lastIndex)
    }
    persistState()
    return rec
}

internal fun TenantIsolatedStore.listCrashReports(): List<AnonymousCrashRecord> =
    synchronized(crashReports) { crashReports.toList() }

internal fun Route.registerPublicAccountAndSupportRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
    mailer: TransactionalEmailSender?,
    authRateLimiter: RequestRateLimiter,
    publicRateLimiter: RequestRateLimiter,
) {
    registerPublicHtmlPages()
    registerAccountRecoveryAndDeleteRoutes(store, twoFactor, authRateLimiter)
    registerSupportAndTelemetryRoutes(store, config, mailer, publicRateLimiter)
}

private suspend fun respondPortalHtml(call: ApplicationCall, html: String) {
    call.response.header(
        "Content-Security-Policy",
        "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'",
    )
    call.respondText(html, ContentType.Text.Html)
}

private fun Route.registerPublicHtmlPages() {
    get("/privacy") { respondPortalHtml(call, PublicPortalPagesHtml.renderPrivacyPolicy()) }
    get("/account/delete") { respondPortalHtml(call, PublicPortalPagesHtml.renderAccountDelete()) }
    get("/account/recover") { respondPortalHtml(call, PublicPortalPagesHtml.renderAccountRecover()) }
    get("/support") { respondPortalHtml(call, PublicPortalPagesHtml.renderSupport()) }
    get("/mintara-logo.png") { respondClasspathPng(call, "/public/mintara-logo.png") }
    get("/email-bg.png") { respondClasspathPng(call, "/public/email-bg.png") }
}

private suspend fun respondClasspathPng(call: ApplicationCall, resourcePath: String) {
    val bytes = PublicPortalPagesHtml::class.java.getResourceAsStream(resourcePath)?.use { it.readBytes() }
        ?: return call.respond(HttpStatusCode.NotFound)
    call.response.header("Cache-Control", "public, max-age=86400")
    call.respondBytes(bytes, ContentType.Image.PNG)
}

private fun Route.registerAccountRecoveryAndDeleteRoutes(
    store: TenantIsolatedStore,
    twoFactor: EmailTwoFactorManager,
    authRateLimiter: RequestRateLimiter,
) {

    post("/api/v1/public/account/delete") {
        if (!authRateLimiter.allow("pub-del:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        val req = call.receive<PublicAccountDeleteRequest>()
        val email = req.email.trim().lowercase()
        val tenantId = store.verifyAccountCredentials(email, req.password)
            ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Invalid email or password"))
        store.deleteTenant(tenantId)
        twoFactor.purgeChallengesForSubject(tenantId)
        call.respond(HttpStatusCode.OK, mapOf("status" to "deleted", "message" to "Your Mintara Cloud account and data were deleted."))
    }

    post("/api/v1/auth/recover/request") {
        if (!authRateLimiter.allow("recover-req:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        val req = call.receive<AccountRecoveryRequest>()
        val email = req.email.trim().lowercase()
        if (!twoFactor.isDeliveryConfigured) {
            return@post call.respond(
                HttpStatusCode.ServiceUnavailable,
                mapOf("error" to "Email recovery requires SMTP configuration on this server."),
            )
        }
        val uniformMsg = "If that account exists, a 6-digit recovery code was sent to your email."
        val tenantId = store.findTenantIdByEmail(email)
        if (tenantId == null) {
            // Return identical status & response shape to prevent email enumeration.
            val opaque = Email2faChallengeResponse(
                challengeId = BackendIdGenerator.randomHexToken(24),
                emailMasked = EmailTwoFactorManager.maskEmail(email),
                message = uniformMsg,
            )
            return@post call.respond(HttpStatusCode.Accepted, opaque)
        }
        val challenge = runCatching {
            twoFactor.issueChallenge(TwoFactorScope.ACCOUNT_AUTH, tenantId, email, "Mintara account recovery")
        }.getOrElse {
            return@post call.respond(HttpStatusCode.BadGateway, mapOf("error" to "Failed to send recovery email"))
        }
        call.respond(HttpStatusCode.Accepted, challenge.copy(message = uniformMsg))
    }

    post("/api/v1/auth/recover/confirm") {
        if (!authRateLimiter.allow("recover-confirm:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        val req = call.receive<AccountRecoveryConfirmRequest>()
        if (req.newPassword.length < 8) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "New password must be at least 8 characters"))
        }
        when (val result = twoFactor.verifyChallenge(TwoFactorScope.ACCOUNT_AUTH, req.challengeId, req.code)) {
            is OtpVerifyResult.Rejected -> call.respond(HttpStatusCode.Unauthorized, mapOf("error" to result.reason))
            is OtpVerifyResult.Verified -> {
                if (!store.resetPasswordForTenant(result.subjectId, req.newPassword)) {
                    return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
                }
                call.respond(HttpStatusCode.OK, mapOf("status" to "recovered", "message" to "Password updated. You can now sign in."))
            }
        }
    }
}

private fun Route.registerSupportAndTelemetryRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
    mailer: TransactionalEmailSender?,
    publicRateLimiter: RequestRateLimiter,
) {

    post("/api/v1/public/support") {
        if (!publicRateLimiter.allow("support:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        val req = call.receive<PublicSupportRequest>()
        val email = req.email.trim()
        val subject = req.subject.trim()
        val message = req.message.trim()
        if (!email.contains("@") || subject.length < 2 || message.length < 5) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Valid email, subject, and message required"))
        }
        val ticket = store.createSupportTicket(email, subject, message, req.continent)
        val adminEmail = config.adminEmail
        if (mailer != null && !adminEmail.isNullOrBlank()) {
            runCatching {
                mailer.sendEmail(
                    toEmail = adminEmail,
                    subject = "[Mintara Support] ${ticket.subject}",
                    htmlBody = "<p><strong>From:</strong> ${escapeHtml(ticket.email)}</p>" +
                        "<p><strong>Continent:</strong> ${escapeHtml(ticket.continent)}</p>" +
                        "<p>${escapeHtml(ticket.message)}</p>",
                    textBody = "From: ${ticket.email}\nContinent: ${ticket.continent}\n\n${ticket.message}",
                )
            }
        }
        call.respond(HttpStatusCode.Created, ticket)
    }

    post("/api/v1/telemetry/anonymous-crash") {
        if (!publicRateLimiter.allow("crash:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        val req = call.receive<AnonymousCrashTelemetryRequest>()
        if (req.summary.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Summary required"))
        }
        val saved = store.recordAnonymousCrash(
            appVersion = req.appVersion.take(32),
            platform = req.platform.take(32),
            continentCode = req.continentCode.take(16),
            summary = req.summary.take(240),
        )
        call.respond(HttpStatusCode.Created, mapOf("id" to saved.id, "status" to "recorded"))
    }
}

private fun escapeHtml(raw: String): String =
    raw.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
