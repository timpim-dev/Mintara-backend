package app.mintara.backend

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

enum class PaymentProviderKind { STRIPE, REVOLUT }

enum class PaymentLinkStatus { CREATED, OPENED, PAID_VERIFIED, EXPIRED, CANCELLED, FAILED }

sealed interface PaymentLinkResult {
    data class SetupRequired(val provider: PaymentProviderKind, val reason: String) : PaymentLinkResult
    data class Created(
        val referenceId: String,
        val checkoutUrl: String,
        val status: PaymentLinkStatus = PaymentLinkStatus.CREATED,
    ) : PaymentLinkResult
}

interface PaymentProviderAdapter {
    val provider: PaymentProviderKind
    val isConfigured: Boolean
    fun createPaymentLink(amount: BackendMoney, description: String, referenceId: String): PaymentLinkResult
}

class SetupRequiredPaymentAdapter(
    override val provider: PaymentProviderKind,
) : PaymentProviderAdapter {
    override val isConfigured: Boolean = false
    override fun createPaymentLink(amount: BackendMoney, description: String, referenceId: String): PaymentLinkResult =
        PaymentLinkResult.SetupRequired(
            provider = provider,
            reason = "${provider.name} server credentials are not configured. " +
                "Add official server-side API keys in your deployment environment; never embed keys in the mobile app.",
        )
}

/**
 * Constant-time HMAC-SHA256 webhook signature verifier with replay timestamp window
 * and idempotent event deduplication.
 */
class WebhookSignatureVerifier(
    private val secret: String,
    private val maxAgeSeconds: Long = 300L,
) {
    private val processedEvents = mutableSetOf<String>()

    fun computeSignatureHex(timestampSeconds: Long, rawPayload: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val signedPayload = "$timestampSeconds.$rawPayload"
        return mac.doFinal(signedPayload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun verifyAndDeduplicate(
        provider: PaymentProviderKind,
        eventId: String,
        timestampSeconds: Long,
        signatureHex: String,
        rawPayload: String,
        nowSeconds: Long,
    ): WebhookVerificationResult {
        if (abs(nowSeconds - timestampSeconds) > maxAgeSeconds) {
            return WebhookVerificationResult.Rejected("Webhook timestamp outside replay window")
        }
        val expected = computeSignatureHex(timestampSeconds, rawPayload)
        val valid = MessageDigest.isEqual(
            expected.lowercase().toByteArray(Charsets.UTF_8),
            signatureHex.lowercase().toByteArray(Charsets.UTF_8),
        )
        if (!valid) {
            return WebhookVerificationResult.Rejected("Invalid HMAC-SHA256 webhook signature")
        }
        val dedupeKey = "${provider.name}:$eventId"
        if (!processedEvents.add(dedupeKey)) {
            return WebhookVerificationResult.DuplicateIgnored
        }
        return WebhookVerificationResult.Verified
    }
}

sealed interface WebhookVerificationResult {
    data object Verified : WebhookVerificationResult
    data object DuplicateIgnored : WebhookVerificationResult
    data class Rejected(val reason: String) : WebhookVerificationResult
}

enum class MessagingChannel { SMS, WHATSAPP_BUSINESS, DISCORD, TELEGRAM, EMAIL }

sealed interface ReminderSendResult {
    data class SetupRequired(val channel: MessagingChannel, val reason: String) : ReminderSendResult
    data class ConsentRequired(val reason: String) : ReminderSendResult
    data class Dispatched(val providerMessageId: String) : ReminderSendResult
}

/**
 * Provider-neutral messaging gateway enforcing explicit user preview/approval before dispatch.
 * Explicitly does not support unauthorized consumer-client scraping (e.g., Snapchat).
 */
class ReminderDispatchGateway(
    private val configuredChannels: Set<MessagingChannel>,
) {
    fun sendReminder(
        channel: MessagingChannel,
        recipient: String,
        previewApprovedByUser: Boolean,
        messageBody: String,
    ): ReminderSendResult {
        if (!previewApprovedByUser) {
            return ReminderSendResult.ConsentRequired("User must preview and explicitly approve each outgoing reminder.")
        }
        require(recipient.isNotBlank() && messageBody.isNotBlank()) { "Recipient and message body are required" }
        if (channel !in configuredChannels) {
            return ReminderSendResult.SetupRequired(
                channel = channel,
                reason = "${channel.name} provider credentials are not configured on this backend.",
            )
        }
        return ReminderSendResult.Dispatched(providerMessageId = "msg-${channel.name.lowercase()}-sandbox")
    }
}
