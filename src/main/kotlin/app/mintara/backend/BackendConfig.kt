package app.mintara.backend

import kotlinx.serialization.Serializable

@Serializable
data class HostedTierLimits(
    val tierName: String = "Free",
    val planBanner: String = "Free Tier (5 links, 10/link, 200ch, 25 MB) • Pro & Self-Hosted available",
    val maxSyncStorageBytes: Long = 25L * 1024L * 1024L,
    val maxUploadFileBytes: Long = 5L * 1024L * 1024L,
    val maxUploadedFilesPerTenant: Int = 25,
    val maxDevicesPerTenant: Int = 2,
    val maxRequestLinks: Int = 5,
    val maxCommissionsPerLink: Int = 10,
    val maxMessageChars: Int = 200,
    val aiTradeEstimationEnabled: Boolean = false,
    val commissionImagesEnabled: Boolean = false,
    val publicLinkRequestsPerMinute: Int = 10,
)

data class BackendConfig(
    val port: Int = 8080,
    val jwtSecret: String,
    val webhookSigningSecret: String?,
    val adminBootstrapToken: String = "mintara-dev-admin-token-change-in-prod",
    val adminDomain: String = "cloud-minitra.felixx.dev",
    val strictAdminDomain: Boolean = false,
    val requireEmail2fa: Boolean = false,
    val adminEmail: String? = null,
    val smtpConfig: SmtpConfig? = null,
    val stripeConfigured: Boolean = false,
    val revolutConfigured: Boolean = false,
    val messagingConfiguredChannels: Set<String> = emptySet(),
    val limits: HostedTierLimits = HostedTierLimits(),
    val databaseProvider: DatabaseProviderConfig? = null,
    val officialIdentity: OfficialIdentityStatus = OfficialIdentityStatus(
        imageTag = "self-hosted",
        edition = "self-hosted",
        officialVerified = false,
        recognizableTag64 = null,
    ),
    val requireOfficialAttestation: Boolean = false,
    val clamAvHost: String? = null,
    val clamAvPort: Int = 3310,
    val allowUnscannedQuarantine: Boolean = false,
    val uploadsDir: String? = null,
) {
    init {
        require(jwtSecret.length >= 32 && !jwtSecret.contains("CHANGE_ME")) {
            "MINTARA_JWT_SECRET must be at least 32 characters and not a placeholder value"
        }
        require(adminBootstrapToken.length >= 12 && !adminBootstrapToken.contains("CHANGE_ME")) {
            "MINTARA_ADMIN_BOOTSTRAP_TOKEN must be at least 12 characters and not a placeholder value"
        }
        if (requireOfficialAttestation) {
            require(officialIdentity.officialVerified) {
                "MINTARA_REQUIRE_OFFICIAL=true requires a valid AES-256-GCM verified 64-bit official tag"
            }
        }
    }

    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): BackendConfig {
            val jwtSecret = env["MINTARA_JWT_SECRET"].orEmpty()
            val adminToken = env["MINTARA_ADMIN_BOOTSTRAP_TOKEN"].orEmpty()
            val imageTag = env["MINTARA_IMAGE_TAG"]?.ifBlank { null } ?: "self-hosted"
            val officialIdentity = OfficialBuildAttestation.verify(
                imageTag = imageTag,
                expectedPublicTag = env["MINTARA_OFFICIAL_TAG"],
                encryptedEnvelope = env["MINTARA_OFFICIAL_ENVELOPE"],
                secretKey = env["MINTARA_OFFICIAL_KEY"],
                instanceLabel = env["MINTARA_OFFICIAL_LABEL"]?.ifBlank { null } ?: "mintara-official",
            )
            val dbConfig = DatabaseProviderConfig.fromEnvironment(env)
            return BackendConfig(
                port = env["PORT"]?.toIntOrNull() ?: 8080,
                jwtSecret = jwtSecret,
                webhookSigningSecret = env["STRIPE_WEBHOOK_SECRET"]?.ifBlank { null },
                adminBootstrapToken = adminToken,
                adminDomain = env["MINTARA_ADMIN_DOMAIN"]?.ifBlank { null } ?: "cloud-minitra.felixx.dev",
                strictAdminDomain = env["MINTARA_STRICT_ADMIN_DOMAIN"]?.equals("true", ignoreCase = true) == true,
                requireEmail2fa = !env["MINTARA_REQUIRE_EMAIL_2FA"].equals("false", ignoreCase = true),
                adminEmail = env["MINTARA_ADMIN_EMAIL"]?.trim()?.ifBlank { null },
                smtpConfig = SmtpConfig.fromEnvironment(env),
                stripeConfigured = !env["STRIPE_SECRET_KEY"].isNullOrBlank(),
                revolutConfigured = !env["REVOLUT_API_KEY"].isNullOrBlank(),
                messagingConfiguredChannels = buildSet {
                    if (!env["SMTP_HOST"].isNullOrBlank()) add("EMAIL")
                    if (!env["TELEGRAM_BOT_TOKEN"].isNullOrBlank()) add("TELEGRAM")
                    if (!env["DISCORD_WEBHOOK_URL"].isNullOrBlank()) add("DISCORD")
                },
                limits = HostedTierLimits(
                    maxSyncStorageBytes = env["MINTARA_MAX_SYNC_BYTES"]?.toLongOrNull() ?: (25L * 1024L * 1024L),
                    maxUploadFileBytes = env["MINTARA_MAX_UPLOAD_BYTES"]?.toLongOrNull() ?: (5L * 1024L * 1024L),
                    maxUploadedFilesPerTenant = env["MINTARA_MAX_FILES"]?.toIntOrNull() ?: 25,
                    maxDevicesPerTenant = env["MINTARA_MAX_DEVICES"]?.toIntOrNull() ?: 2,
                ),
                databaseProvider = dbConfig,
                officialIdentity = officialIdentity,
                requireOfficialAttestation = env["MINTARA_REQUIRE_OFFICIAL"]?.equals("true", ignoreCase = true) == true,
                clamAvHost = env["CLAMAV_HOST"]?.trim()?.ifBlank { null },
                clamAvPort = env["CLAMAV_PORT"]?.toIntOrNull() ?: 3310,
                allowUnscannedQuarantine = env["MINTARA_ALLOW_UNSCANNED_QUARANTINE"]?.equals("true", ignoreCase = true) == true,
                uploadsDir = env["MINTARA_UPLOADS_DIR"]?.trim()?.ifBlank { null },
            )
        }
    }
}
