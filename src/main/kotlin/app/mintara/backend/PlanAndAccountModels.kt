package app.mintara.backend

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

@Serializable
enum class PlanTier(val displayName: String) {
    FREE("Free"),
    PRO_MONTHLY("Pro (Monthly)"),
    PRO_YEARLY("Pro (Yearly)"),
    SELF_HOSTED("Self-Hosted Pro"),
}

@Serializable
data class AccountQuotaLimits(
    val tierName: String,
    val maxRequestLinks: Int,
    val maxCommissionsPerLink: Int,
    val maxMessageChars: Int,
    val aiTradeEstimationEnabled: Boolean,
    val commissionImagesEnabled: Boolean,
    val maxStorageBytes: Long,
    val maxDevices: Int,
    val maxUploadFileBytes: Long = 10L * 1024L * 1024L,
    val publicLinkRequestsPerMinute: Int = 10,
) {
    companion object {
        const val BYTES_PER_MB: Long = 1024L * 1024L

        fun defaultsFor(tier: PlanTier): AccountQuotaLimits = when (tier) {
            PlanTier.FREE -> AccountQuotaLimits(
                tierName = "Free",
                maxRequestLinks = 5,
                maxCommissionsPerLink = 10,
                maxMessageChars = 200,
                aiTradeEstimationEnabled = false,
                commissionImagesEnabled = false,
                maxStorageBytes = 25L * BYTES_PER_MB,
                maxDevices = 2,
                maxUploadFileBytes = 5L * BYTES_PER_MB,
            )
            PlanTier.PRO_MONTHLY, PlanTier.PRO_YEARLY, PlanTier.SELF_HOSTED -> AccountQuotaLimits(
                tierName = tier.displayName,
                maxRequestLinks = 50,
                maxCommissionsPerLink = 200,
                maxMessageChars = 500,
                aiTradeEstimationEnabled = true,
                commissionImagesEnabled = true,
                maxStorageBytes = 500L * BYTES_PER_MB,
                maxDevices = 10,
                maxUploadFileBytes = 25L * BYTES_PER_MB,
            )
        }
    }
}

@Serializable
data class CustomAccountOverrides(
    val maxRequestLinks: Int? = null,
    val maxCommissionsPerLink: Int? = null,
    val maxMessageChars: Int? = null,
    val aiTradeEstimationEnabled: Boolean? = null,
    val commissionImagesEnabled: Boolean? = null,
    val maxStorageBytes: Long? = null,
    val maxDevices: Int? = null,
) {
    fun applyTo(base: AccountQuotaLimits): AccountQuotaLimits = base.copy(
        maxRequestLinks = maxRequestLinks ?: base.maxRequestLinks,
        maxCommissionsPerLink = maxCommissionsPerLink ?: base.maxCommissionsPerLink,
        maxMessageChars = maxMessageChars ?: base.maxMessageChars,
        aiTradeEstimationEnabled = aiTradeEstimationEnabled ?: base.aiTradeEstimationEnabled,
        commissionImagesEnabled = commissionImagesEnabled ?: base.commissionImagesEnabled,
        maxStorageBytes = maxStorageBytes ?: base.maxStorageBytes,
        maxDevices = maxDevices ?: base.maxDevices,
    )
}

@Serializable
data class AccountSummaryView(
    val tenantId: String,
    val email: String,
    val planTier: PlanTier,
    val region: String,
    val suspended: Boolean,
    val storageUsedBytes: Long,
    val activeLinksCount: Int,
    val totalCommissionsCount: Int,
    val totalMessagesCount: Int,
    val createdAtUtc: Long,
    val lastActiveUtc: Long,
    val customOverrides: CustomAccountOverrides,
    val effectiveLimits: AccountQuotaLimits,
    val emailVerified: Boolean = true,
    val alwaysRequireLogin2fa: Boolean = false,
    val subscriptionExpiresAtUtc: Long? = null,
    val subscriptionDurationLabel: String? = null,
)

@Serializable
data class AuthRegisterRequest(
    val email: String,
    val password: String,
    val region: String = "EU",
)

@Serializable
data class AuthLoginRequest(
    val email: String,
    val password: String,
)

@Serializable
data class AuthSessionResponse(
    val accessToken: String,
    val tenantId: String,
    val email: String,
    val planTier: PlanTier,
    val limits: AccountQuotaLimits,
    val storageUsedBytes: Long,
    val emailVerified: Boolean = true,
    val alwaysRequireLogin2fa: Boolean = false,
    val subscriptionExpiresAtUtc: Long? = null,
    val subscriptionDurationLabel: String? = null,
)

@Serializable
data class UpdateAccountSecurityRequest(
    val alwaysRequireLogin2fa: Boolean,
)

@Serializable
data class CommissionMessageRequest(
    val senderRole: String = "MAKER",
    val body: String,
    val messageId: String? = null,
)

@Serializable
data class UpdateCommissionStatusRequest(
    val status: String,
    val quotedPriceMinor: Long? = null,
)

@Serializable
data class CommissionMessageResponse(
    val messageId: String,
    val commissionId: String,
    val senderRole: String,
    val body: String,
    val sentAtUtc: Long,
)

@Serializable
data class AiTradeEstimateRequest(
    val itemTitle: String,
    val condition: String = "GOOD",
    val currencyCode: String = "EUR",
    val baselineMinor: Long = 0L,
)

@Serializable
data class AiTradeEstimateResponse(
    val itemTitle: String,
    val estimatedLowMinor: Long,
    val estimatedMidMinor: Long,
    val estimatedHighMinor: Long,
    val currencyCode: String,
    val confidenceNote: String,
)

@Serializable
data class AdminLoginRequest(
    val adminToken: String,
)

@Serializable
data class AdminUpdateAccountRequest(
    val planTier: PlanTier? = null,
    val suspended: Boolean? = null,
    val customStorageMb: Long? = null,
    val customMaxLinks: Int? = null,
    val customMaxCommissionsPerLink: Int? = null,
    val customMaxMessageChars: Int? = null,
    val customAiTradeEstimation: Boolean? = null,
    val customCommissionImages: Boolean? = null,
    val clearCustomOverrides: Boolean = false,
    val durationCount: Int? = null,
)

@Serializable
data class RegionUsageBucket(
    val region: String,
    val accountCount: Int,
    val storageUsedBytes: Long,
    val activeLinks: Int,
)

@Serializable
data class AdminDashboardSnapshot(
    val adminDomain: String,
    val databaseProvider: String,
    val officialIdentity: OfficialIdentityStatus,
    val totalAccounts: Int,
    val freeAccounts: Int,
    val proAccounts: Int,
    val totalStorageUsedBytes: Long,
    val totalStorageQuotaBytes: Long,
    val totalActiveLinks: Int,
    val totalCommissions: Int,
    val regionUsageMap: List<RegionUsageBucket>,
    val accounts: List<AccountSummaryView>,
    val globalSettings: GlobalServerSettings = GlobalServerSettings(),
)

internal data class StoredAccount(
    val tenantId: String,
    val email: String,
    var passwordHash: String,
    var planTier: PlanTier = PlanTier.FREE,
    var region: String = "EU",
    var suspended: Boolean = false,
    var storageUsedBytes: Long = 0L,
    var totalMessagesCount: Int = 0,
    val createdAtUtc: Long,
    var lastActiveUtc: Long,
    var customOverrides: CustomAccountOverrides = CustomAccountOverrides(),
    var emailVerified: Boolean = true,
    var alwaysRequireLogin2fa: Boolean = false,
    var subscriptionExpiresAtUtc: Long? = null,
    var subscriptionDurationLabel: String? = null,
    var lastRenewalReminderSentForExpiryUtc: Long? = null,
) {
    fun effectiveLimits(settings: GlobalServerSettings = GlobalServerSettings()): AccountQuotaLimits =
        customOverrides.applyTo(settings.defaultsFor(planTier))
}

internal object PasswordHasher {
    private const val ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private val random = SecureRandom()

    fun hash(password: String): String {
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val derived = pbkdf2(password, salt, ITERATIONS)
        return "pbkdf2:$ITERATIONS:${salt.toHex()}:${derived.toHex()}"
    }

    fun verify(password: String, encoded: String): Boolean {
        val parts = encoded.split(":")
        if (parts.size != 4 || parts[0] != "pbkdf2") return false
        val iterations = parts[1].toIntOrNull() ?: return false
        val salt = parts[2].hexBytes()
        val expected = parts[3].hexBytes()
        val actual = pbkdf2(password, salt, iterations)
        return MessageDigest.isEqual(actual, expected)
    }

    private fun pbkdf2(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LENGTH_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    private fun String.hexBytes(): ByteArray = ByteArray(length / 2) { i ->
        substring(i * 2, i * 2 + 2).toInt(16).toByte()
    }
}
