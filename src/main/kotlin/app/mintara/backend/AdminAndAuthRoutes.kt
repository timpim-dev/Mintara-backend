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
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

private const val ADMIN_COOKIE_NAME = "mintara_admin_session"

internal fun Route.registerAuthRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
) {
    post("/api/v1/auth/register") {
        handleRegister(call, store, config, twoFactor)
    }
    post("/api/v1/auth/login") {
        handleLogin(call, store, config, twoFactor)
    }
    post("/api/v1/auth/verify-2fa") {
        val req = call.receive<VerifyEmail2faRequest>()
        when (val result = twoFactor.verifyChallenge(TwoFactorScope.ACCOUNT_AUTH, req.challengeId, req.code)) {
            is OtpVerifyResult.Rejected -> call.respond(HttpStatusCode.Unauthorized, mapOf("error" to result.reason))
            is OtpVerifyResult.Verified -> {
                val session = store.issueSessionForTenant(result.subjectId)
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
}

private suspend fun handleRegister(
    call: ApplicationCall,
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
) {
    val req = call.receive<AuthRegisterRequest>()
    val email = req.email.trim().lowercase()
    if (!email.contains("@") || req.password.length < 8) {
        call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Valid email and password (8+ chars) required"))
        return
    }
    if (!config.requireEmail2fa) {
        val session = store.registerAccount(email, req.password, req.region.ifBlank { "EU" })
        if (session == null) {
            call.respond(HttpStatusCode.Conflict, mapOf("error" to "Account already exists"))
        } else {
            call.respond(HttpStatusCode.Created, session)
        }
        return
    }
    if (!twoFactor.isDeliveryConfigured) {
        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Email 2FA is required, but server SMTP is not configured."))
        return
    }
    val tenantId = store.createAccountOnly(email, req.password, req.region.ifBlank { "EU" })
        ?: return call.respond(HttpStatusCode.Conflict, mapOf("error" to "Account already exists"))
    respondWith2faChallenge(call, twoFactor, tenantId, email, "account sign-up")
}

private suspend fun handleLogin(
    call: ApplicationCall,
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
) {
    val req = call.receive<AuthLoginRequest>()
    val email = req.email.trim().lowercase()
    if (!config.requireEmail2fa) {
        val session = store.authenticateAccount(email, req.password)
        if (session == null) {
            call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Invalid email, password, or suspended account"))
        } else {
            call.respond(HttpStatusCode.OK, session)
        }
        return
    }
    if (!twoFactor.isDeliveryConfigured) {
        call.respond(HttpStatusCode.ServiceUnavailable, mapOf("error" to "Email 2FA is required, but server SMTP is not configured."))
        return
    }
    val tenantId = store.verifyPasswordForTenant(email, req.password)
        ?: return call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Invalid email, password, or suspended account"))
    respondWith2faChallenge(call, twoFactor, tenantId, email, "sign-in")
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
        call.respond(HttpStatusCode.BadGateway, mapOf("error" to "Failed to send 2FA email: ${ex.message}"))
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
        if (trimmed.length > limits.maxMessageChars) {
            return@post call.respond(
                HttpStatusCode.Forbidden,
                mapOf(
                    "error" to "Message exceeds plan limit of ${limits.maxMessageChars} characters. Upgrade to Pro for 500 characters.",
                ),
            )
        }
        val saved = store.recordCommissionMessage(tenantId, commissionId, req.senderRole, trimmed)
        call.respond(HttpStatusCode.Created, saved)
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
        val base = req.baselineMinor.coerceAtLeast(1000L)
        val factor = when (req.condition.uppercase()) {
            "NEW", "MINT" -> 115L
            "FAIR", "WORN" -> 78L
            else -> 100L
        }
        val mid = (base * factor) / 100L
        call.respond(
            HttpStatusCode.OK,
            AiTradeEstimateResponse(
                itemTitle = req.itemTitle.trim(),
                estimatedLowMinor = (mid * 85L) / 100L,
                estimatedMidMinor = mid,
                estimatedHighMinor = (mid * 115L) / 100L,
                currencyCode = req.currencyCode.uppercase(),
                confidenceNote = "Pro estimation range based on item condition (${req.condition}) and market variance.",
            ),
        )
    }
}

internal fun Route.registerAdminDashboardRoutes(
    store: TenantIsolatedStore,
    config: BackendConfig,
    twoFactor: EmailTwoFactorManager,
) {
    val adminSessions = ConcurrentHashMap<String, Long>()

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
        if (config.requireEmail2fa && !adminEmail.isNullOrBlank()) {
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
                    mapOf("error" to "Failed to send admin 2FA email: ${ex.message}"),
                )
            }
            return@post call.respond(HttpStatusCode.Accepted, challenge)
        }
        issueAdminCookie(call, adminSessions)
        call.respond(HttpStatusCode.OK, mapOf("status" to "authenticated", "domain" to config.adminDomain))
    }

    post("/api/v1/admin/verify-2fa") {
        if (!isAllowedAdminHost(call, config)) {
            return@post call.respond(HttpStatusCode.Forbidden, mapOf("error" to "Unauthorized admin host"))
        }
        val req = call.receive<VerifyEmail2faRequest>()
        when (val result = twoFactor.verifyChallenge(TwoFactorScope.ADMIN_DASHBOARD, req.challengeId, req.code)) {
            is OtpVerifyResult.Rejected -> call.respond(HttpStatusCode.Unauthorized, mapOf("error" to result.reason))
            is OtpVerifyResult.Verified -> {
                issueAdminCookie(call, adminSessions)
                call.respond(HttpStatusCode.OK, mapOf("status" to "authenticated", "domain" to config.adminDomain))
            }
        }
    }

    post("/api/v1/admin/logout") {
        call.request.cookies[ADMIN_COOKIE_NAME]?.let { adminSessions.remove(it) }
        call.response.cookies.append(Cookie(name = ADMIN_COOKIE_NAME, value = "", maxAge = 0, path = "/"))
        call.respond(HttpStatusCode.OK, mapOf("status" to "logged_out"))
    }

    get("/api/v1/admin/overview") {
        if (!isAdminAuthenticated(call, config, adminSessions)) {
            return@get call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        call.respond(HttpStatusCode.OK, store.buildAdminSnapshot(config))
    }

    patch("/api/v1/admin/accounts/{tenantId}") {
        if (!isAdminAuthenticated(call, config, adminSessions)) {
            return@patch call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Admin session required"))
        }
        val tenantId = call.parameters["tenantId"].orEmpty()
        val req = call.receive<AdminUpdateAccountRequest>()
        val updated = store.adminUpdateAccount(tenantId, req)
            ?: return@patch call.respond(HttpStatusCode.NotFound, mapOf("error" to "Account not found"))
        call.respond(HttpStatusCode.OK, updated)
    }
}

private fun issueAdminCookie(
    call: ApplicationCall,
    adminSessions: ConcurrentHashMap<String, Long>,
) {
    val sessionId = BackendIdGenerator.randomHexToken(32)
    adminSessions[sessionId] = System.currentTimeMillis()
    val isHttps = call.request.header("X-Forwarded-Proto").equals("https", ignoreCase = true)
    call.response.cookies.append(
        Cookie(
            name = ADMIN_COOKIE_NAME,
            value = sessionId,
            httpOnly = true,
            secure = isHttps,
            path = "/",
            extensions = mapOf("SameSite" to "Strict"),
        ),
    )
}

private fun isAllowedAdminHost(call: ApplicationCall, config: BackendConfig): Boolean {
    val rawHost = (call.request.header("X-Forwarded-Host") ?: call.request.header("Host")).orEmpty()
    val hostOnly = rawHost.substringBefore(':').trim().lowercase()
    val isLocalDevHost = hostOnly in setOf("", "localhost", "127.0.0.1")
    return hostOnly == config.adminDomain.trim().lowercase() || (!config.strictAdminDomain && isLocalDevHost)
}

private fun isAdminAuthenticated(
    call: ApplicationCall,
    config: BackendConfig,
    sessions: ConcurrentHashMap<String, Long>,
): Boolean {
    if (!isAllowedAdminHost(call, config)) return false
    val cookieToken = call.request.cookies[ADMIN_COOKIE_NAME]
    if (!cookieToken.isNullOrBlank() && sessions.containsKey(cookieToken)) return true
    val headerToken = call.request.header("X-Admin-Token").orEmpty()
    return headerToken.isNotBlank() && MessageDigest.isEqual(
        headerToken.toByteArray(Charsets.UTF_8),
        config.adminBootstrapToken.toByteArray(Charsets.UTF_8),
    )
}
