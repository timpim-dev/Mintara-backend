package app.mintara.backend

import kotlinx.serialization.Serializable
import java.security.SecureRandom
import java.util.UUID

/**
 * Cryptographically secure ID & token generator for the standalone Mintara backend.
 */
object BackendIdGenerator {
    private val secureRandom = SecureRandom()

    fun newUuid(): String = UUID.randomUUID().toString()

    fun randomHexToken(byteCount: Int = 32): String {
        require(byteCount >= 16) { "Security tokens must be at least 128 bits (16 bytes)" }
        val bytes = ByteArray(byteCount)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Exact minor-unit monetary value (never uses Float/Double).
 */
@Serializable
data class BackendMoney(
    val amountMinor: Long,
    val currencyCode: String,
)

@Serializable
enum class BackendSyncOperationType { UPSERT, DELETE }

/**
 * Wire-compatible sync protocol DTOs matching the Mintara mobile client (`app.mintara.sync`).
 */
@Serializable
data class BackendSyncOperation(
    val operationId: String,
    val workspaceId: String,
    val deviceId: String,
    val entityType: String,
    val entityId: String,
    val operationType: BackendSyncOperationType,
    val baseVersion: Long,
    val fields: Map<String, String>,
    val createdAtUtc: Long,
)

@Serializable
data class BackendSyncPushRequest(
    val deviceId: String,
    val checkpoint: Long,
    val operations: List<BackendSyncOperation>,
)

@Serializable
data class BackendSyncOperationAck(
    val operationId: String,
    val accepted: Boolean,
    val duplicateIgnored: Boolean = false,
    val serverVersion: Long? = null,
    val conflictReason: String? = null,
)

@Serializable
data class BackendSyncPushResponse(
    val newCheckpoint: Long,
    val acks: List<BackendSyncOperationAck>,
)
