package app.mintara.backend

import io.ktor.http.ContentType
import io.ktor.http.Cookie
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.delete
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.serialization.Serializable
import java.security.MessageDigest

@Serializable
data class AdminResetPasswordRequest(
    val newPassword: String,
)

private const val ADMIN_COOKIE_NAME = "mintara_admin_session"
private const val ADMIN_SESSION_HEADER = "X-Admin-Session"

@Suppress("CyclomaticComplexMethod")
internal fun Route.registerAuthRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
    rateLimiter: RequestRateLimiter,
) {
    post("/api/v1/auth/register") {
        if (!rateLimiter.allow("register:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        handleRegister(call, store, config, twoFactor)
    }
    post("/api/v1/auth/login") {
        if (!rateLimiter.allow("login:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        handleLogin(call, store, config, twoFactor)
    }
    post("/api/v1/auth/verify-2fa") {
        if (!rateLimiter.allow("verify-2fa:${extractClientIp(call)}")) {
            return@post call.respond(HttpStatusCode.TooManyRequests, mapOf("error" to "Too many requests"))
        }
        val req = call.receive<VerifyEmail2faRequest>()
        when (val result = twoFactor.verifyChallenge(TwoFactorScope.ACCOUNT_AUTH, req.challengeId, req.code)) {
            is OtpVerifyResult.Rejected -> call.respond(HttpStatusCode.Unauthorized, mapOf("error" to result.reason))
            is OtpVerifyResult.Verified -> {
                val session = store.issueSessionForTenant(result.subjectId, markEmailVerified = true)
                    ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Account unavailable"))
                call.respond(HttpStatusCode.OK, session)
            }
        }
    }
    get("/api/v1/auth/me") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val summary = store.getAccountSummary(tenantId)
            ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        call.respond(HttpStatusCode.OK, summary)
    }
    get("/api/v1/auth/export") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val export = store.exportTenantData(tenantId)
            ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        call.response.header("Content-Disposition", "attachment; filename=mintara-account-export.json")
        call.respondText(export, ContentType.Application.Json)
    }
    delete("/api/v1/auth/account") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@delete call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        if (!store.deleteTenant(tenantId)) {
            return@delete call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        }
        twoFactor.purgeChallengesForSubject(tenantId)
        call.respond(HttpStatusCode.NoContent)
    }
    patch("/api/v1/auth/security") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@patch call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val req = call.receive<UpdateAccountSecurityRequest>()
        val updated = store.updateAccountSecurity(tenantId, req.alwaysRequireLogin2fa)
            ?: return@patch call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        call.respond(HttpStatusCode.OK, updated)
    }
}

private suspend fun handleRegister(
    call: ApplicationCall,
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
) {
    val settings = store.globalSettings
    val req = call.receive<AuthRegisterRequest>()
    val email = req.email.trim().lowercase()
    when {
        !settings.allowNewRegistrations ->
            call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Public account registration is currently disabled on this server"))
        !email.contains("@") || req.password.length < 8 ->
            call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Valid email and password (8+ chars) required"))
        !settings.isUserEmail2faEnabled(config) -> {
            val session = store.registerAccount(email, req.password, req.region.ifBlank { "EU" })
            if (session == null) {
                call.respond(HttpStatusCode.Conflict, mapOf("error" to "Account already exists"))
            } else {
                call.respond(HttpStatusCode.Created, session)
            }
        }
        !twoFactor.isDeliveryConfigured ->
            call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Email 2FA is required, but server SMTP is not configured."))
        else -> {
            val tenantId = store.createAccountOnly(
                email = email,
                password = req.password,
                region = req.region.ifBlank { "EU" },
                emailVerified = false,
            )
            if (tenantId == null) {
                call.respond(HttpStatusCode.Conflict, mapOf("error" to "Account already exists"))
            } else {
                respondWith2faChallenge(call, twoFactor, tenantId, email, "account email verification")
            }
        }
    }
}

private suspend fun handleLogin(
    call: ApplicationCall,
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
) {
    val req = call.receive<AuthLoginRequest>()
    val email = req.email.trim().lowercase()
    val tenantId = store.verifyPasswordForTenant(email, req.password)
    when {
        tenantId == null ->
            call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Invalid email, password, or suspended account"))
        !store.requiresLoginEmail2fa(tenantId, config) -> {
            val session = store.issueSessionForTenant(tenantId)
                ?: return call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Account unavailable"))
            call.respond(HttpStatusCode.OK, session)
        }
        !twoFactor.isDeliveryConfigured ->
            call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Email 2FA is required, but server SMTP is not configured."))
        else -> respondWith2faChallenge(call, twoFactor, tenantId, email, "sign-in")
    }
}

private suspend fun respondWith2faChallenge(
    call: ApplicationCall,
    twoFactor: EmailTwoFactorManager,
    tenantId: String,
    email: String,
    purpose: String,
) {
    runCatching {
        twoFactor.issueChallenge(TwoFactorScope.ACCOUNT_AUTH, tenantId, email, purpose)
    }.onSuccess { challenge ->
        call.respond(HttpStatusCode.Accepted, challenge)
    }.onFailure { ex ->
        call.respond(HttpStatusCode.BadGateway, mapOf("error" to "Unable to deliver the verification email"))
    }
}

internal fun Route.registerFeatureQuotaRoutes(store: TenantIsolatedStore) {
    post("/api/v1/commissions/{commissionId}/messages") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val commissionId = call.parameters["commissionId"].orEmpty()
        val req = call.receive<CommissionMessageRequest>()
        val limits = store.limitsForTenant(tenantId)
        val trimmed = req.body.trim()
        if (trimmed.isEmpty()) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Message cannot be empty"))
        }
        ChatModerationFilter.check(trimmed)?.let { violation ->
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to violation))
        }
        if (trimmed.length > limits.maxMessageChars) {
            return@post call.respond(
                HttpStatusCode.Forbidden,
                mapOf(
                    "error" to "Message exceeds plan limit of ${limits.maxMessageChars} characters. Upgrade to Pro for 500 characters.",
                ),
            )
        }
        val saved = store.recordCommissionMessage(tenantId, commissionId, req.senderRole, trimmed)
        val finalMsgId = req.messageId?.takeIf { it.isNotBlank() } ?: saved.messageId
        store.findSubmissionForTenant(tenantId, commissionId)?.let { sub ->
            store.appendSyncedWebChatMessage(sub, req.senderRole, trimmed, preferredMessageId = finalMsgId)
        }
        call.respond(HttpStatusCode.Created, saved.copy(messageId = finalMsgId))
    }

    get("/api/v1/commissions/submissions") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        call.respond(HttpStatusCode.OK, store.submissionsForTenant(tenantId))
    }

    post("/api/v1/trade/ai-estimate") {
        val tenantId = store.resolveTenant(call.request.header("Authorization"))
            ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Authentication required"))
        val limits = store.limitsForTenant(tenantId)
        if (!limits.aiTradeEstimationEnabled) {
            return@post call.respond(
                HttpStatusCode.Forbidden,
                mapOf("error" to "AI product price estimation in Trade requires a Pro or Self-Hosted plan."),
            )
        }
        val req = call.receive<AiTradeEstimateRequest>()
        if (req.itemTitle.isBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Item title required"))
        }
        call.respond(HttpStatusCode.OK, BackendAiEstimator.estimate(req, store.globalSettings))
    }
}

internal fun Route.registerAdminDashboardRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
    mailer: TransactionalEmailSender? = null,
) {
    get("/") {
        if (!isAllowedAdminHost(call, config)) {
            return@get call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Admin dashboard restricted to ${config.adminDomain}"))
        }
        call.response.header(
            "Content-Security-Policy",
            "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; frame-ancestors 'none'",
        )
        call.respondText(AdminDashboardHtml.render(config.adminDomain), ContentType.Text.Html)
    }

    registerAdminAuthEndpoints(store, config, twoFactor)
    registerAdminManagementEndpoints(store, config, twoFactor, mailer)
    registerAdminMailingAndCampaignRoutes(store, config, mailer)
}

private fun Route.registerAdminAuthEndpoints(
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
) {
    post("/api/v1/admin/login") {
        if (!isAllowedAdminHost(call, config)) {
            return@post call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Unauthorized admin host"))
        }
        val req = call.receive<AdminLoginRequest>()
        val valid = MessageDigest.isEqual(
            req.adminToken.toByteArray(Charsets.UTF_8),
            config.adminBootstrapToken.toByteArray(Charsets.UTF_8),
        )
        if (!valid) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Invalid admin credentials"))
        }
        val adminEmail = config.adminEmail
        if (store.globalSettings.isAdminEmail2faEnabled(config) && !adminEmail.isNullOrBlank()) {
            if (!twoFactor.isDeliveryConfigured) {
                return@post call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    mapOf("error" to "Admin Email 2FA requires SMTP_HOST, SMTP_USER, SMTP_PASS, and SMTP_FROM in .env."),
                )
            }
            val challenge = runCatching {
                twoFactor.issueChallenge(TwoFactorScope.ADMIN_DASHBOARD, "admin", adminEmail, "admin dashboard login")
            }.getOrElse { ex ->
                return@post call.respond(
                    HttpStatusCode.BadGateway,
                    mapOf("error" to "Unable to deliver the administrator verification email"),
                )
            }
            return@post call.respond(HttpStatusCode.Accepted, challenge)
        }
        val token = issuePersistentAdminSession(call, config, store)
        call.respond(HttpStatusCode.OK, mapOf("status" to "authenticated", "domain" to config.adminDomain, "sessionToken" to token))
    }

    post("/api/v1/admin/verify-2fa") {
        if (!isAllowedAdminHost(call, config)) {
            return@post call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Unauthorized admin host"))
        }
        val req = call.receive<VerifyEmail2faRequest>()
        when (val result = twoFactor.verifyChallenge(TwoFactorScope.ADMIN_DASHBOARD, req.challengeId, req.code)) {
            is OtpVerifyResult.Rejected -> call.respond(HttpStatusCode.Unauthorized, mapOf("error" to result.reason))
            is OtpVerifyResult.Verified -> {
                val token = issuePersistentAdminSession(call, config, store)
                call.respond(HttpStatusCode.OK, mapOf("status" to "authenticated", "domain" to config.adminDomain, "sessionToken" to token))
            }
        }
    }

    post("/api/v1/admin/logout") {
        listOf(call.request.cookies[ADMIN_COOKIE_NAME], call.request.header(ADMIN_SESSION_HEADER))
            .forEach { raw ->
                AdminSessionSigner.verifyAndExtractSession(raw, config, store.revokedAdminNonces)
                    ?.let { (nonce, expSec) -> store.revokeAdminSessionNonce(nonce, expSec) }
            }
        call.response.cookies.append(Cookie(name = ADMIN_COOKIE_NAME, value = "", maxAge = 0, path = "/"))
        call.respond(HttpStatusCode.OK, mapOf("status" to "logged_out"))
    }
}

@Suppress("CyclomaticComplexMethod", "LongMethod")
private fun Route.registerAdminManagementEndpoints(
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
    mailer: TransactionalEmailSender? = null,
) {
    get("/api/v1/admin/overview") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        call.respond(HttpStatusCode.OK, store.buildAdminSnapshot(config))
    }

    get("/api/v1/admin/settings") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        call.respond(HttpStatusCode.OK, store.globalSettings.redactedForAdminUi())
    }

    put("/api/v1/admin/settings") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@put call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val req = call.receive<GlobalServerSettings>()
        call.respond(HttpStatusCode.OK, store.updateGlobalSettings(req).redactedForAdminUi())
    }

    post("/api/v1/admin/accounts") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val req = call.receive<AdminCreateAccountRequest>()
        val email = req.email.trim().lowercase()
        if (!email.contains("@") || req.password.length < 8) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Valid email and password (8+ chars) required"))
        }
        val tenantId = store.createAccountOnly(email, req.password, req.region.ifBlank { "EU" }, req.planTier)
            ?: return@post call.respond(HttpStatusCode.Conflict, mapOf("error" to "Account already exists"))
        if (req.planTier != PlanTier.FREE) {
            store.accountsByTenant[tenantId]?.let { acc ->
                applySubscriptionDuration(acc, req.planTier, req.durationCount)
                store.persistState()
                sendSubscriptionLifecycleEmail(mailer, acc, SubscriptionEmailEvent.ACTIVATED, "https://${config.adminDomain}")
            }
        }
        val summary = store.getAccountSummary(tenantId)
            ?: return@post call.respond(HttpStatusCode.InternalServerError, mapOf("error" to "Account creation failed"))
        call.respond(HttpStatusCode.Created, summary)
    }

    patch("/api/v1/admin/accounts/{tenantId}") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@patch call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val tenantId = call.parameters["tenantId"].orEmpty()
        val req = call.receive<AdminUpdateAccountRequest>()
        val prevPlan = store.accountsByTenant[tenantId]?.planTier
        val updated = store.adminUpdateAccount(tenantId, req)
            ?: return@patch call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        val acc = store.accountsByTenant[tenantId]
        val planUpdated = req.planTier != null && (req.planTier != prevPlan || req.durationCount != null)
        if (acc != null && planUpdated) {
            val event = when {
                req.planTier == PlanTier.FREE && prevPlan != PlanTier.FREE -> SubscriptionEmailEvent.CANCELLED
                req.planTier == prevPlan -> SubscriptionEmailEvent.RENEWED
                else -> SubscriptionEmailEvent.ACTIVATED
            }
            sendSubscriptionLifecycleEmail(mailer, acc, event, "https://${config.adminDomain}")
        }
        call.respond(HttpStatusCode.OK, updated)
    }

    post("/api/v1/admin/accounts/{tenantId}/reset-password") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val tenantId = call.parameters["tenantId"].orEmpty()
        val req = call.receive<AdminResetPasswordRequest>()
        if (req.newPassword.length < 8) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Password must be at least 8 characters"))
        }
        if (!store.resetPasswordForTenant(tenantId, req.newPassword)) {
            return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        }
        call.respond(HttpStatusCode.OK, mapOf("status" to "password_reset"))
    }

    post("/api/v1/admin/accounts/{tenantId}/revoke-sessions") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val tenantId = call.parameters["tenantId"].orEmpty()
        if (store.getAccountSummary(tenantId) == null) {
            return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        }
        store.validTokens.entries.removeIf { it.value.substringBefore('|') == tenantId }
        store.persistState()
        call.respond(HttpStatusCode.OK, mapOf("status" to "sessions_revoked"))
    }

    delete("/api/v1/admin/accounts/{tenantId}") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@delete call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val tenantId = call.parameters["tenantId"].orEmpty()
        if (!store.deleteTenant(tenantId)) {
            return@delete call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        }
        twoFactor.purgeChallengesForSubject(tenantId)
        call.respond(HttpStatusCode.NoContent)
    }

    get("/api/v1/admin/support") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        call.respond(HttpStatusCode.OK, store.listSupportTickets())
    }

    patch("/api/v1/admin/support/{ticketId}") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@patch call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val id = call.parameters["ticketId"].orEmpty()
        val body = call.receive<SupportStatusPatchRequest>()
        val updated = store.updateSupportTicketStatus(id, body.status)
            ?: return@patch call.respond(HttpStatusCode.NotFound, mapOf("error" to "Ticket not found"))
        call.respond(HttpStatusCode.OK, updated)
    }

    get("/api/v1/admin/telemetry/crashes") {
        if (!isAdminAuthenticated(call, config, store)) {
            return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        call.respond(HttpStatusCode.OK, store.listCrashReports())
    }
}

private fun issuePersistentAdminSession(
    call: ApplicationCall,
    config: BackendConfig,
    store: TenantIsolatedStore,
): String {
    val ttlDays = store.globalSettings.adminSessionDays.coerceIn(1, 90)
    val signedToken = AdminSessionSigner.issueToken(config, ttlDays)
    val isHttps = isHttpsRequest(call)
    call.response.cookies.append(
        Cookie(
            name = ADMIN_COOKIE_NAME,
            value = signedToken,
            maxAge = ttlDays * 86_400,
            httpOnly = true,
            secure = isHttps,
            path = "/",
            extensions = mapOf("SameSite" to "Lax"),
        ),
    )
    return signedToken
}

private fun isHttpsRequest(call: ApplicationCall): Boolean {
    val proto = call.request.header("X-Forwarded-Proto").orEmpty()
    val cfVisitor = call.request.header("CF-Visitor").orEmpty()
    return proto.contains("https", ignoreCase = true) || cfVisitor.contains("https", ignoreCase = true)
}

internal fun isAllowedAdminHost(call: ApplicationCall, config: BackendConfig): Boolean {
    val rawHost = (call.request.header("X-Forwarded-Host") ?: call.request.header("Host")).orEmpty()
    val hostOnly = rawHost.substringBefore(':').trim().lowercase()
    val isLocalDevHost = hostOnly in setOf("", "localhost", "127.0.0.1")
    return hostOnly == config.adminDomain.trim().lowercase() || (!config.strictAdminDomain && isLocalDevHost)
}

internal fun isAdminAuthenticated(
    call: ApplicationCall,
    config: BackendConfig,
    store: TenantIsolatedStore,
): Boolean {
    if (!isAllowedAdminHost(call, config)) return false
    val revoked = store.revokedAdminNonces
    val cookieToken = call.request.cookies[ADMIN_COOKIE_NAME]
    if (AdminSessionSigner.verifyAndExtractNonce(cookieToken, config, revoked) != null) return true
    val sessionHeader = call.request.header(ADMIN_SESSION_HEADER)
    if (AdminSessionSigner.verifyAndExtractNonce(sessionHeader, config, revoked) != null) return true
    val headerToken = call.request.header("X-Admin-Token").orEmpty()
    return headerToken.isNotBlank() && MessageDigest.isEqual(
        headerToken.toByteArray(Charsets.UTF_8),
        config.adminBootstrapToken.toByteArray(Charsets.UTF_8),
    )
}
