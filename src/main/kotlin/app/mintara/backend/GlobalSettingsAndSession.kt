package app.mintara.backend

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Serializable
data class GlobalServerSettings(
    val instanceName: String = "Mintara Cloud",
    val announcementBanner: String = "",
    val allowNewRegistrations: Boolean = true,
    val defaultNewAccountPlan: PlanTier = PlanTier.FREE,
    val requireUserEmail2fa: Boolean? = null,
    val requireAdminEmail2fa: Boolean? = null,
    val adminSessionDays: Int = 30,
    val freeMaxStorageMb: Long = 25L,
    val freeMaxRequestLinks: Int = 5,
    val freeMaxCommissionsPerLink: Int = 10,
    val freeMaxMessageChars: Int = 200,
    val freeMaxDevices: Int = 2,
    val freeAiTradeEstimation: Boolean = false,
    val freeCommissionImages: Boolean = false,
    val proMaxStorageMb: Long = 500L,
    val proMaxRequestLinks: Int = 50,
    val proMaxCommissionsPerLink: Int = 200,
    val proMaxMessageChars: Int = 500,
    val proMaxDevices: Int = 10,
    val proAiTradeEstimation: Boolean = true,
    val proCommissionImages: Boolean = true,
    val aiProvider: String = "GEMINI",
    val aiModel: String = "gemini-2.5-flash",
    val aiApiKey: String = "",
    val aiApiKeyConfigured: Boolean = false,
    val clearAiApiKey: Boolean = false,
) {
    fun sanitized(previousKey: String = ""): GlobalServerSettings {
        val nextKey = when {
            clearAiApiKey -> ""
            aiApiKey.trim().isNotEmpty() -> aiApiKey.trim()
            else -> previousKey
        }
        return copy(
            instanceName = instanceName.trim().ifBlank { "Mintara Cloud" }.take(80),
            announcementBanner = announcementBanner.trim().take(280),
            adminSessionDays = adminSessionDays.coerceIn(1, 90),
            freeMaxStorageMb = freeMaxStorageMb.coerceIn(1L, 1_048_576L),
            freeMaxRequestLinks = freeMaxRequestLinks.coerceIn(1, 10_000),
            freeMaxCommissionsPerLink = freeMaxCommissionsPerLink.coerceIn(1, 100_000),
            freeMaxMessageChars = freeMaxMessageChars.coerceIn(50, 20_000),
            freeMaxDevices = freeMaxDevices.coerceIn(1, 100),
            proMaxStorageMb = proMaxStorageMb.coerceIn(1L, 1_048_576L),
            proMaxRequestLinks = proMaxRequestLinks.coerceIn(1, 100_000),
            proMaxCommissionsPerLink = proMaxCommissionsPerLink.coerceIn(1, 1_000_000),
            proMaxMessageChars = proMaxMessageChars.coerceIn(50, 50_000),
            proMaxDevices = proMaxDevices.coerceIn(1, 500),
            aiProvider = if (aiProvider.equals("OPENAI", ignoreCase = true)) "OPENAI" else "GEMINI",
            aiModel = aiModel.trim().ifBlank { "gemini-2.5-flash" }.take(64),
            aiApiKey = nextKey,
            aiApiKeyConfigured = nextKey.isNotEmpty(),
            clearAiApiKey = false,
        )
    }

    fun redactedForAdminUi(): GlobalServerSettings = copy(
        aiApiKey = "",
        aiApiKeyConfigured = aiApiKey.isNotEmpty() ||
            !System.getenv("GEMINI_API_KEY").isNullOrBlank() ||
            !System.getenv("OPENAI_API_KEY").isNullOrBlank(),
        clearAiApiKey = false,
    )

    fun defaultsFor(tier: PlanTier): AccountQuotaLimits = when (tier) {
        PlanTier.FREE -> AccountQuotaLimits(
            tierName = "Free",
            maxRequestLinks = freeMaxRequestLinks,
            maxCommissionsPerLink = freeMaxCommissionsPerLink,
            maxMessageChars = freeMaxMessageChars,
            aiTradeEstimationEnabled = freeAiTradeEstimation,
            commissionImagesEnabled = freeCommissionImages,
            maxStorageBytes = freeMaxStorageMb * AccountQuotaLimits.BYTES_PER_MB,
            maxDevices = freeMaxDevices,
            maxUploadFileBytes = 5L * AccountQuotaLimits.BYTES_PER_MB,
        )
        PlanTier.PRO_MONTHLY, PlanTier.PRO_YEARLY, PlanTier.SELF_HOSTED -> AccountQuotaLimits(
            tierName = tier.displayName,
            maxRequestLinks = proMaxRequestLinks,
            maxCommissionsPerLink = proMaxCommissionsPerLink,
            maxMessageChars = proMaxMessageChars,
            aiTradeEstimationEnabled = proAiTradeEstimation,
            commissionImagesEnabled = proCommissionImages,
            maxStorageBytes = proMaxStorageMb * AccountQuotaLimits.BYTES_PER_MB,
            maxDevices = proMaxDevices,
            maxUploadFileBytes = 25L * AccountQuotaLimits.BYTES_PER_MB,
        )
    }

    fun isUserEmail2faEnabled(config: BackendConfig): Boolean =
        requireUserEmail2fa ?: config.requireEmail2fa

    fun isAdminEmail2faEnabled(config: BackendConfig): Boolean =
        requireAdminEmail2fa ?: config.requireEmail2fa
}

@Serializable
data class AdminCreateAccountRequest(
    val email: String,
    val password: String,
    val region: String = "EU",
    val planTier: PlanTier = PlanTier.FREE,
    val durationCount: Int? = null,
)

@Serializable
data class StoredMailingList(
    val id: String,
    var name: String,
    var description: String = "",
    val memberEmails: MutableList<String> = mutableListOf(),
    val createdAtUtc: Long,
)

@Serializable
data class MailingListViewDto(
    val id: String,
    val name: String,
    val description: String,
    val isAuto: Boolean,
    val memberEmails: List<String>,
    val memberCount: Int,
)

@Serializable
data class MailingListUpsertRequest(
    val name: String,
    val description: String = "",
    val memberEmails: List<String> = emptyList(),
)

@Serializable
data class AdminCampaignSendRequest(
    val targetMode: String = "ALL",
    val listIds: List<String> = emptyList(),
    val accountEmails: List<String> = emptyList(),
    val subject: String,
    val badgeText: String = "MINTARA UPDATE",
    val heroAccent: String = "LIME",
    val headline: String,
    val subtitle: String = "",
    val bodyText: String,
    val ctaLabel: String = "",
    val ctaUrl: String = "",
)

@Serializable
data class AdminCampaignSendResponse(
    val sentCount: Int,
    val recipientEmails: List<String>,
)

@Serializable
data class StoredEmailMessage(
    val id: String,
    var status: String,
    var targetMode: String = "ALL",
    var listIds: List<String> = emptyList(),
    var accountEmails: List<String> = emptyList(),
    var subject: String,
    var badgeText: String = "MINTARA UPDATE",
    var heroAccent: String = "LIME",
    var headline: String,
    var subtitle: String = "",
    var bodyText: String,
    var ctaLabel: String = "",
    var ctaUrl: String = "",
    var scheduledAtUtc: Long? = null,
    var sentAtUtc: Long? = null,
    var sentCount: Int = 0,
    var updatedAtUtc: Long = 0L,
)

@Serializable
data class EmailDraftOrScheduleRequest(
    val id: String? = null,
    val status: String = "DRAFT",
    val targetMode: String = "ALL",
    val listIds: List<String> = emptyList(),
    val accountEmails: List<String> = emptyList(),
    val subject: String = "",
    val badgeText: String = "MINTARA UPDATE",
    val heroAccent: String = "LIME",
    val headline: String = "",
    val subtitle: String = "",
    val bodyText: String = "",
    val ctaLabel: String = "",
    val ctaUrl: String = "",
    val scheduledAtUtc: Long? = null,
)

@Serializable
data class MailPresetDto(
    val id: String,
    val name: String,
    val description: String,
    val subject: String,
    val badgeText: String,
    val heroAccent: String,
    val headline: String,
    val subtitle: String,
    val bodyText: String,
    val ctaLabel: String,
    val ctaUrl: String,
)

@Serializable
data class CampaignPreviewCountRequest(
    val targetMode: String = "ALL",
    val listIds: List<String> = emptyList(),
    val accountEmails: List<String> = emptyList(),
)

@Serializable
data class CampaignPreviewCountResponse(
    val recipientCount: Int,
    val sampleEmails: List<String>,
)

@Serializable
internal data class PersistedAccountRecord(
    val tenantId: String,
    val email: String,
    val passwordHash: String,
    val planTier: PlanTier = PlanTier.FREE,
    val region: String = "EU",
    val suspended: Boolean = false,
    val storageUsedBytes: Long = 0L,
    val totalMessagesCount: Int = 0,
    val createdAtUtc: Long,
    val lastActiveUtc: Long,
    val customOverrides: CustomAccountOverrides = CustomAccountOverrides(),
    val emailVerified: Boolean = true,
    val alwaysRequireLogin2fa: Boolean = false,
    val subscriptionExpiresAtUtc: Long? = null,
    val subscriptionDurationLabel: String? = null,
    val lastRenewalReminderSentForExpiryUtc: Long? = null,
) {
    fun toStoredAccount(): StoredAccount = StoredAccount(
        tenantId = tenantId,
        email = email,
        passwordHash = passwordHash,
        planTier = planTier,
        region = region,
        suspended = suspended,
        storageUsedBytes = storageUsedBytes,
        totalMessagesCount = totalMessagesCount,
        createdAtUtc = createdAtUtc,
        lastActiveUtc = lastActiveUtc,
        customOverrides = customOverrides,
        emailVerified = emailVerified,
        alwaysRequireLogin2fa = alwaysRequireLogin2fa,
        subscriptionExpiresAtUtc = subscriptionExpiresAtUtc,
        subscriptionDurationLabel = subscriptionDurationLabel,
        lastRenewalReminderSentForExpiryUtc = lastRenewalReminderSentForExpiryUtc,
    )

    companion object {
        fun fromStored(acc: StoredAccount): PersistedAccountRecord = PersistedAccountRecord(
            tenantId = acc.tenantId,
            email = acc.email,
            passwordHash = acc.passwordHash,
            planTier = acc.planTier,
            region = acc.region,
            suspended = acc.suspended,
            storageUsedBytes = acc.storageUsedBytes,
            totalMessagesCount = acc.totalMessagesCount,
            createdAtUtc = acc.createdAtUtc,
            lastActiveUtc = acc.lastActiveUtc,
            customOverrides = acc.customOverrides,
            emailVerified = acc.emailVerified,
            alwaysRequireLogin2fa = acc.alwaysRequireLogin2fa,
            subscriptionExpiresAtUtc = acc.subscriptionExpiresAtUtc,
            subscriptionDurationLabel = acc.subscriptionDurationLabel,
            lastRenewalReminderSentForExpiryUtc = acc.lastRenewalReminderSentForExpiryUtc,
        )
    }
}

@Serializable
data class SupportTicketRecord(
    val id: String,
    val email: String,
    val subject: String,
    val message: String,
    val continent: String = "UNSPECIFIED",
    val status: String = "OPEN",
    val createdAtUtc: Long,
)

@Serializable
data class AnonymousCrashRecord(
    val id: String,
    val appVersion: String,
    val platform: String,
    val continentCode: String,
    val summary: String,
    val receivedAtUtc: Long,
)

@Serializable
data class EncryptedBackupEnvelope(
    val tenantId: String = "",
    val schemaVersion: Int = 1,
    val ciphertext: String,
    val sizeBytes: Long = 0L,
    val updatedAtUtc: Long = 0L,
)

@Serializable
internal data class PersistedStoreSnapshot(
    val globalSettings: GlobalServerSettings = GlobalServerSettings(),
    val accounts: List<PersistedAccountRecord> = emptyList(),
    val validTokens: Map<String, String> = emptyMap(),
    val revokedAdminSessionNonces: Set<String> = emptySet(),
    val revokedAdminSessionExpiries: Map<String, Long> = emptyMap(),
    val publicLinks: List<StoredPublicLink> = emptyList(),
    val webSubmissions: List<StoredWebSubmission> = emptyList(),
    val webChatMessages: List<StoredWebChatMessage> = emptyList(),
    val supportTickets: List<SupportTicketRecord> = emptyList(),
    val crashReports: List<AnonymousCrashRecord> = emptyList(),
    val encryptedBackups: Map<String, EncryptedBackupEnvelope> = emptyMap(),
    val uploadedFiles: List<StoredUploadRecord> = emptyList(),
    val mailingLists: List<StoredMailingList> = emptyList(),
    val emailMessages: List<StoredEmailMessage> = emptyList(),
    val presets: List<MailPresetDto> = emptyList(),
    val presetsInitialized: Boolean = false,
)

@Serializable
data class ExportAccountProfileDto(
    val tenantId: String,
    val email: String,
    val planTier: PlanTier,
    val region: String,
    val suspended: Boolean,
    val storageUsedBytes: Long,
    val totalMessagesCount: Int,
    val createdAtUtc: Long,
    val lastActiveUtc: Long,
    val emailVerified: Boolean,
    val alwaysRequireLogin2fa: Boolean,
)

@Serializable
data class ExportPublicLinkDto(
    val id: String,
    val title: String,
    val allowedMaterials: List<String>,
    val allowedColors: List<String>,
    val maxRequests: Int,
    val requestCount: Int,
    val expiresAtUtc: Long?,
    val revoked: Boolean,
)

@Serializable
data class ExportWebSubmissionDto(
    val submissionId: String,
    val customerName: String,
    val customerContact: String,
    val requestedItem: String,
    val notes: String,
    val budgetMinor: Long,
    val currencyCode: String,
    val createdAtUtc: Long,
    val linkTitle: String,
    val status: String,
    val quotedPriceMinor: Long,
)

@Serializable
data class TenantDataExportDto(
    val exportedAtUtc: Long,
    val account: ExportAccountProfileDto,
    val publicLinks: List<ExportPublicLinkDto>,
    val webSubmissions: List<ExportWebSubmissionDto>,
    val webChatMessages: List<StoredWebChatMessage>,
    val supportTickets: List<SupportTicketRecord>,
    val uploadedFiles: List<StoredUploadRecord>,
    val encryptedBackup: EncryptedBackupEnvelope?,
)

internal object AdminSessionSigner {
    private const val PREFIX = "mas1"

    fun issueToken(config: BackendConfig, ttlDays: Int, nowEpochSec: Long = System.currentTimeMillis() / 1000L): String {
        val expiresAt = nowEpochSec + (ttlDays.coerceIn(1, 90).toLong() * 86_400L)
        val nonce = BackendIdGenerator.randomHexToken(16)
        val payload = "$PREFIX.$expiresAt.$nonce"
        val sig = hmacHex(signingKey(config), payload)
        return "$payload.$sig"
    }

    fun verifyAndExtractSession(
        token: String?,
        config: BackendConfig,
        revokedNonces: Set<String>,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): Pair<String, Long>? {
        val parts = token?.trim()?.split('.') ?: return null
        val expiresAt = parts.getOrNull(1)?.toLongOrNull()
        val nonce = parts.getOrNull(2).orEmpty()
        val providedSig = parts.getOrNull(3).orEmpty()
        val structurallyValid = parts.size == 4 && parts[0] == PREFIX &&
            expiresAt != null && nonce.isNotBlank() && nonce !in revokedNonces && nowEpochSec < expiresAt
        if (!structurallyValid) return null
        val expectedSig = hmacHex(signingKey(config), "$PREFIX.$expiresAt.$nonce")
        val matches = MessageDigest.isEqual(
            providedSig.lowercase().toByteArray(Charsets.UTF_8),
            expectedSig.toByteArray(Charsets.UTF_8),
        )
        return if (matches) nonce to expiresAt else null
    }

    fun verifyAndExtractNonce(
        token: String?,
        config: BackendConfig,
        revokedNonces: Set<String>,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): String? = verifyAndExtractSession(token, config, revokedNonces, nowEpochSec)?.first

    private fun signingKey(config: BackendConfig): ByteArray =
        "${config.jwtSecret}:admin-session:${config.adminBootstrapToken}:${config.adminDomain.lowercase()}"
            .toByteArray(Charsets.UTF_8)

    private fun hmacHex(key: ByteArray, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

internal fun TenantIsolatedStore.revokeAdminSessionNonce(
    nonce: String,
    expiresAtEpochSec: Long = (System.currentTimeMillis() / 1000L) + 90L * 86_400L,
) {
    if (nonce.isNotBlank()) {
        revokedAdminNonces.add(nonce)
        revokedAdminNonceExpiries[nonce] = expiresAtEpochSec
        persistState()
    }
}

internal fun TenantIsolatedStore.requiresLoginEmail2fa(tenantId: String, config: BackendConfig): Boolean {
    val acc = accountsByTenant[tenantId] ?: return false
    val needsInitialVerification = !acc.emailVerified && globalSettings.isUserEmail2faEnabled(config)
    return needsInitialVerification || acc.alwaysRequireLogin2fa
}

internal fun TenantIsolatedStore.updateAccountSecurity(
    tenantId: String,
    alwaysRequireLogin2fa: Boolean,
): AccountSummaryView? {
    val acc = accountsByTenant[tenantId] ?: return null
    acc.alwaysRequireLogin2fa = alwaysRequireLogin2fa
    acc.lastActiveUtc = System.currentTimeMillis()
    persistState()
    return getAccountSummary(tenantId)
}

internal fun TenantIsolatedStore.submissionsForTenant(tenantId: String): List<StoredWebSubmission> =
    webSubmissionsByTenant[tenantId]?.toList().orEmpty()
