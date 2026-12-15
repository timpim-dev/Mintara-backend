package app.mintara.backend

import kotlinx.serialization.Serializable

@Serializable
data class HostedTierLimits(
    val tierName: String = "Free",
    val planBanner: String = "Free Tier • Pro plan coming soon",
    val maxSyncStorageBytes: Long = 50L * 1024L * 1024L,
    val maxUploadFileBytes: Long = 10L * 1024L * 1024L,
    val maxUploadedFilesPerTenant: Int = 50,
    val maxDevicesPerTenant: Int = 5,
    val publicLinkRequestsPerMinute: Int = 10,
)

data class BackendConfig(
    val port: Int = 8080,
    val jwtSecret: String,
    val webhookSigningSecret: String?,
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
) {
    init {
        require(jwtSecret.length >= 32 && !jwtSecret.contains("CHANGE_ME")) {
            "MINTARA_JWT_SECRET must be at least 32 characters and not a placeholder value"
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
                stripeConfigured = !env["STRIPE_SECRET_KEY"].isNullOrBlank(),
                revolutConfigured = !env["REVOLUT_API_KEY"].isNullOrBlank(),
                messagingConfiguredChannels = buildSet {
                    if (!env["SMTP_HOST"].isNullOrBlank()) add("EMAIL")
                    if (!env["TELEGRAM_BOT_TOKEN"].isNullOrBlank()) add("TELEGRAM")
                    if (!env["DISCORD_WEBHOOK_URL"].isNullOrBlank()) add("DISCORD")
                },
                limits = HostedTierLimits(
                    maxSyncStorageBytes = env["MINTARA_MAX_SYNC_BYTES"]?.toLongOrNull() ?: (50L * 1024L * 1024L),
                    maxUploadFileBytes = env["MINTARA_MAX_UPLOAD_BYTES"]?.toLongOrNull() ?: (10L * 1024L * 1024L),
                    maxUploadedFilesPerTenant = env["MINTARA_MAX_FILES"]?.toIntOrNull() ?: 50,
                    maxDevicesPerTenant = env["MINTARA_MAX_DEVICES"]?.toIntOrNull() ?: 5,
                ),
                databaseProvider = dbConfig,
                officialIdentity = officialIdentity,
                requireOfficialAttestation = env["MINTARA_REQUIRE_OFFICIAL"]?.equals("true", ignoreCase = true) == true,
            )
        }
    }
}
