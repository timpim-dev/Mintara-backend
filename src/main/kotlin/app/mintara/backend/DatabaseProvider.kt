package app.mintara.backend

import kotlinx.serialization.Serializable

/**
 * Supported persistence backends selectable via `MINTARA_DB_PROVIDER` in Docker Compose / `.env`.
 */
@Serializable
enum class DatabaseProviderKind(val envName: String, val displayName: String) {
    POSTGRES("postgres", "PostgreSQL"),
    MYSQL("mysql", "MySQL"),
    SUPABASE("supabase", "Supabase"),
    FIREBASE("firebase", "Firebase Firestore"),
    POCKETBASE("pocketbase", "PocketBase"),
    ;

    companion object {
        fun parse(raw: String?): DatabaseProviderKind {
            val normalized = raw?.trim()?.lowercase().orEmpty().ifBlank { "postgres" }
            return entries.firstOrNull { it.envName == normalized }
                ?: throw IllegalArgumentException(
                    "Unsupported MINTARA_DB_PROVIDER='$raw'. Supported: postgres, mysql, supabase, firebase, pocketbase",
                )
        }
    }
}

sealed class DatabaseProviderConfig {
    abstract val kind: DatabaseProviderKind
    abstract fun sanitizedEndpointSummary(): String

    data class Postgres(
        val jdbcUrl: String,
        val username: String,
        val password: String,
    ) : DatabaseProviderConfig() {
        override val kind: DatabaseProviderKind = DatabaseProviderKind.POSTGRES

        init {
            require(jdbcUrl.startsWith("jdbc:postgresql://")) {
                "MINTARA_DB_URL must start with jdbc:postgresql:// when MINTARA_DB_PROVIDER=postgres"
            }
            require(username.isNotBlank() && password.isNotBlank()) {
                "MINTARA_DB_USER and MINTARA_DB_PASSWORD are required for PostgreSQL"
            }
        }

        override fun sanitizedEndpointSummary(): String = "postgres://${jdbcUrl.substringAfter("://").substringBefore("?")}"
    }

    data class MySql(
        val jdbcUrl: String,
        val username: String,
        val password: String,
    ) : DatabaseProviderConfig() {
        override val kind: DatabaseProviderKind = DatabaseProviderKind.MYSQL

        init {
            require(jdbcUrl.startsWith("jdbc:mysql://")) {
                "MINTARA_DB_URL must start with jdbc:mysql:// when MINTARA_DB_PROVIDER=mysql"
            }
            require(username.isNotBlank() && password.isNotBlank()) {
                "MINTARA_DB_USER and MINTARA_DB_PASSWORD are required for MySQL"
            }
        }

        override fun sanitizedEndpointSummary(): String = "mysql://${jdbcUrl.substringAfter("://").substringBefore("?")}"
    }

    data class Supabase(
        val projectUrl: String,
        val serviceRoleKey: String,
        val postgresJdbcUrl: String? = null,
    ) : DatabaseProviderConfig() {
        override val kind: DatabaseProviderKind = DatabaseProviderKind.SUPABASE

        init {
            require(projectUrl.startsWith("https://") || projectUrl.startsWith("http://")) {
                "SUPABASE_URL must be an http(s) URL when MINTARA_DB_PROVIDER=supabase"
            }
            require(serviceRoleKey.isNotBlank() && !serviceRoleKey.contains("CHANGE_ME")) {
                "SUPABASE_SERVICE_ROLE_KEY is required when MINTARA_DB_PROVIDER=supabase"
            }
        }

        override fun sanitizedEndpointSummary(): String = "supabase://${projectUrl.substringAfter("://").trimEnd('/')}"
    }

    data class Firebase(
        val projectId: String,
        val credentialsPath: String?,
        val serviceAccountJson: String?,
        val emulatorHost: String? = null,
    ) : DatabaseProviderConfig() {
        override val kind: DatabaseProviderKind = DatabaseProviderKind.FIREBASE

        init {
            require(projectId.isNotBlank()) {
                "FIREBASE_PROJECT_ID is required when MINTARA_DB_PROVIDER=firebase"
            }
            require(
                !credentialsPath.isNullOrBlank() ||
                    !serviceAccountJson.isNullOrBlank() ||
                    !emulatorHost.isNullOrBlank(),
            ) {
                "Provide GOOGLE_APPLICATION_CREDENTIALS, FIREBASE_SERVICE_ACCOUNT_JSON, or FIRESTORE_EMULATOR_HOST"
            }
        }

        override fun sanitizedEndpointSummary(): String = "firebase://$projectId"
    }

    data class PocketBase(
        val baseUrl: String,
        val authToken: String?,
        val adminEmail: String?,
        val adminPassword: String?,
    ) : DatabaseProviderConfig() {
        override val kind: DatabaseProviderKind = DatabaseProviderKind.POCKETBASE

        init {
            require(baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) {
                "POCKETBASE_URL must be an http(s) URL when MINTARA_DB_PROVIDER=pocketbase"
            }
            val hasToken = !authToken.isNullOrBlank()
            val hasAdminCreds = !adminEmail.isNullOrBlank() && !adminPassword.isNullOrBlank()
            require(hasToken || hasAdminCreds) {
                "Provide POCKETBASE_AUTH_TOKEN or POCKETBASE_ADMIN_EMAIL + POCKETBASE_ADMIN_PASSWORD"
            }
        }

        override fun sanitizedEndpointSummary(): String = "pocketbase://${baseUrl.substringAfter("://").trimEnd('/')}"
    }

    companion object {
        fun fromEnvironment(env: Map<String, String> = System.getenv()): DatabaseProviderConfig {
            return when (DatabaseProviderKind.parse(env["MINTARA_DB_PROVIDER"])) {
                DatabaseProviderKind.POSTGRES -> Postgres(
                    jdbcUrl = env["MINTARA_DB_URL"].orEmpty().ifBlank { "jdbc:postgresql://postgres:5432/mintara" },
                    username = env["MINTARA_DB_USER"].orEmpty(),
                    password = env["MINTARA_DB_PASSWORD"].orEmpty(),
                )
                DatabaseProviderKind.MYSQL -> MySql(
                    jdbcUrl = env["MINTARA_DB_URL"].orEmpty().ifBlank { "jdbc:mysql://mysql:3306/mintara" },
                    username = env["MINTARA_DB_USER"].orEmpty(),
                    password = env["MINTARA_DB_PASSWORD"].orEmpty(),
                )
                DatabaseProviderKind.SUPABASE -> Supabase(
                    projectUrl = env["SUPABASE_URL"].orEmpty(),
                    serviceRoleKey = env["SUPABASE_SERVICE_ROLE_KEY"].orEmpty(),
                    postgresJdbcUrl = env["MINTARA_DB_URL"]?.ifBlank { null },
                )
                DatabaseProviderKind.FIREBASE -> Firebase(
                    projectId = env["FIREBASE_PROJECT_ID"].orEmpty(),
                    credentialsPath = env["GOOGLE_APPLICATION_CREDENTIALS"]?.ifBlank { null },
                    serviceAccountJson = env["FIREBASE_SERVICE_ACCOUNT_JSON"]?.ifBlank { null },
                    emulatorHost = env["FIRESTORE_EMULATOR_HOST"]?.ifBlank { null },
                )
                DatabaseProviderKind.POCKETBASE -> PocketBase(
                    baseUrl = env["POCKETBASE_URL"].orEmpty().ifBlank { "http://pocketbase:8090" },
                    authToken = env["POCKETBASE_AUTH_TOKEN"]?.ifBlank { null },
                    adminEmail = env["POCKETBASE_ADMIN_EMAIL"]?.ifBlank { null },
                    adminPassword = env["POCKETBASE_ADMIN_PASSWORD"]?.ifBlank { null },
                )
            }
        }
    }
}
