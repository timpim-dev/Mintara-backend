package app.mintara.backend

import jakarta.mail.Authenticator
import jakarta.mail.Message
import jakarta.mail.PasswordAuthentication
import jakarta.mail.Session
import jakarta.mail.Transport
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeBodyPart
import jakarta.mail.internet.MimeMessage
import jakarta.mail.internet.MimeMultipart
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class Email2faChallengeResponse(
    val requiresEmail2fa: Boolean = true,
    val challengeId: String,
    val emailMasked: String,
    val expiresInSeconds: Int = 600,
    val message: String = "Enter the 6-digit verification code sent to your email.",
)

@Serializable
data class VerifyEmail2faRequest(
    val challengeId: String,
    val code: String,
)

data class SmtpConfig(
    val host: String,
    val port: Int = 587,
    val username: String,
    val password: String,
    val fromAddress: String,
    val useStartTls: Boolean = true,
) {
    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): SmtpConfig? {
            val host = env["SMTP_HOST"]?.trim().orEmpty()
            val user = env["SMTP_USER"]?.trim().orEmpty()
            val pass = env["SMTP_PASS"].orEmpty()
            val from = env["SMTP_FROM"]?.trim().orEmpty().ifBlank { user }
            if (listOf(host, user, pass, from).any { it.isBlank() }) return null
            return SmtpConfig(
                host = host,
                port = env["SMTP_PORT"]?.toIntOrNull() ?: 587,
                username = user,
                password = pass,
                fromAddress = from,
                useStartTls = !env["SMTP_USE_TLS"].equals("false", ignoreCase = true),
            )
        }
    }
}

fun interface EmailOtpSender {
    fun sendOtpEmail(toEmail: String, code: String, purpose: String)
}

fun interface TransactionalEmailSender {
    fun sendEmail(toEmail: String, subject: String, textBody: String, htmlBody: String?)
}

class SmtpEmailOtpSender(
    private val config: SmtpConfig,
) : EmailOtpSender, TransactionalEmailSender {
    override fun sendOtpEmail(toEmail: String, code: String, purpose: String) {
        sendEmail(
            toEmail = toEmail,
            subject = "Mintara Security Code • $code",
            textBody = "Your Mintara $purpose verification code is:\n\n" +
                "    $code\n\n" +
                "This code expires in 10 minutes. Never share it with anyone.",
            htmlBody = MintaraBrandedEmailTemplates.renderOtpHtml(code, purpose),
        )
    }

    override fun sendEmail(toEmail: String, subject: String, textBody: String, htmlBody: String?) {
        val props = Properties().apply {
            put("mail.smtp.auth", "true")
            put("mail.smtp.host", config.host)
            put("mail.smtp.port", config.port.toString())
            put("mail.smtp.connectiontimeout", "10000")
            put("mail.smtp.timeout", "10000")
            if (config.port == 465) {
                put("mail.smtp.ssl.enable", "true")
            } else if (config.useStartTls) {
                put("mail.smtp.starttls.enable", "true")
                put("mail.smtp.starttls.required", "true")
            }
        }
        val session = Session.getInstance(
            props,
            object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication =
                    PasswordAuthentication(config.username, config.password)
            },
        )
        val msg = MimeMessage(session).apply {
            setFrom(InternetAddress(config.fromAddress))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(toEmail, false))
            this.subject = subject
            if (htmlBody.isNullOrBlank()) {
                setText(textBody, "UTF-8")
            } else {
                val multipart = MimeMultipart("alternative").apply {
                    addBodyPart(MimeBodyPart().apply { setText(textBody, "UTF-8") })
                    addBodyPart(MimeBodyPart().apply { setContent(htmlBody, "text/html; charset=UTF-8") })
                }
                setContent(multipart)
            }
        }
        Transport.send(msg)
    }
}

enum class TwoFactorScope { ACCOUNT_AUTH, ADMIN_DASHBOARD }

internal data class PendingOtpChallenge(
    val challengeId: String,
    val scope: TwoFactorScope,
    val subjectId: String,
    val email: String,
    val codeHashHex: String,
    val expiresAtUtc: Long,
    var attempts: Int = 0,
)

sealed interface OtpVerifyResult {
    data class Verified(val subjectId: String, val email: String) : OtpVerifyResult
    data class Rejected(val reason: String) : OtpVerifyResult
}

/**
 * Cryptographic 6-digit Email 2FA manager:
 * - CSPRNG 6-digit OTP stored ONLY as salted SHA-256 hash.
 * - 10-minute expiration, 5-attempt lockout, constant-time comparison, single-use burn.
 */
class EmailTwoFactorManager(
    private val sender: EmailOtpSender?,
    private val nowMillisProvider: () -> Long = { System.currentTimeMillis() },
) {
    private val challenges = ConcurrentHashMap<String, PendingOtpChallenge>()
    private val secureRandom = SecureRandom()

    val isDeliveryConfigured: Boolean get() = sender != null

    fun issueChallenge(
        scope: TwoFactorScope,
        subjectId: String,
        toEmail: String,
        purpose: String,
    ): Email2faChallengeResponse {
        val activeSender = sender ?: error(
            "Email 2FA is enabled, but SMTP is not configured. Set SMTP_HOST, SMTP_PORT, SMTP_USER, SMTP_PASS, and SMTP_FROM in .env.",
        )
        val challengeId = BackendIdGenerator.randomHexToken(24)
        val code = "%06d".format(secureRandom.nextInt(1_000_000))
        val hash = sha256Hex("$challengeId:$code")
        val now = nowMillisProvider()

        activeSender.sendOtpEmail(toEmail, code, purpose)

        challenges[challengeId] = PendingOtpChallenge(
            challengeId = challengeId,
            scope = scope,
            subjectId = subjectId,
            email = toEmail,
            codeHashHex = hash,
            expiresAtUtc = now + EXPIRY_MILLIS,
        )

        return Email2faChallengeResponse(
            challengeId = challengeId,
            emailMasked = maskEmail(toEmail),
            expiresInSeconds = (EXPIRY_MILLIS / 1000L).toInt(),
        )
    }

    fun verifyChallenge(scope: TwoFactorScope, challengeId: String, rawCode: String): OtpVerifyResult {
        val cleanCode = rawCode.trim()
        val pending = challenges[challengeId]
            ?: return OtpVerifyResult.Rejected("Verification code invalid or expired")
        if (pending.scope != scope) {
            return OtpVerifyResult.Rejected("Verification code invalid or expired")
        }
        val now = nowMillisProvider()
        if (now > pending.expiresAtUtc) {
            challenges.remove(challengeId)
            return OtpVerifyResult.Rejected("Verification code expired. Please request a new one.")
        }
        pending.attempts++
        val candidateHash = sha256Hex("$challengeId:$cleanCode")
        val matches = MessageDigest.isEqual(
            candidateHash.toByteArray(Charsets.UTF_8),
            pending.codeHashHex.toByteArray(Charsets.UTF_8),
        )
        return when {
            matches -> {
                challenges.remove(challengeId)
                OtpVerifyResult.Verified(pending.subjectId, pending.email)
            }
            pending.attempts >= MAX_ATTEMPTS -> {
                challenges.remove(challengeId)
                OtpVerifyResult.Rejected("Too many invalid attempts. Please sign in again.")
            }
            else -> OtpVerifyResult.Rejected("Invalid 6-digit code (${MAX_ATTEMPTS - pending.attempts} attempts remaining)")
        }
    }

    fun purgeChallengesForSubject(subjectId: String): Int {
        var removed = 0
        challenges.entries.removeIf { entry ->
            val match = entry.value.subjectId == subjectId
            if (match) removed++
            match
        }
        return removed
    }

    fun purgeExpiredChallenges(): Int {
        val now = nowMillisProvider()
        var removed = 0
        challenges.entries.removeIf { entry ->
            val expired = now > entry.value.expiresAtUtc
            if (expired) removed++
            expired
        }
        return removed
    }

    companion object {
        private const val EXPIRY_MILLIS = 10L * 60L * 1000L
        private const val MAX_ATTEMPTS = 5

        fun maskEmail(email: String): String {
            val parts = email.split("@")
            if (parts.size != 2 || parts[0].isEmpty()) return "***"
            val local = parts[0]
            val visible = local.take(2)
            return "$visible***@${parts[1]}"
        }
    }
}
