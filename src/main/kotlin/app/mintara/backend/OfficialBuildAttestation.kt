package app.mintara.backend

import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic attestation for official Mintara backend Docker images.
 *
 * Uses AES-256-GCM to encrypt and authenticate a unique 64-bit (8-byte / 16-hex) instance tag.
 * - [publicTag64]: Recognizable 64-bit encrypted identifier (16 uppercase hex chars), exposed as
 *   `MINTARA-OFFICIAL-<16-HEX>` in image metadata, headers, and `/api/v1/capabilities`.
 * - [encryptedEnvelope]: AES-256-GCM authenticated ciphertext (`v1:<24-hex-iv>:<cipher+tag-hex>`)
 *   binding the 64-bit ID and edition so third-party builds cannot spoof an official tag.
 * - Signing/encryption key (`MINTARA_OFFICIAL_KEY`) is ALWAYS injected via runtime environment/secrets
 *   and must NEVER be hardcoded in source control or baked into public Docker image layers.
 */
@Serializable
data class OfficialIdentityStatus(
    val imageTag: String,
    val edition: String,
    val officialVerified: Boolean,
    val recognizableTag64: String? = null,
)

data class MintedOfficialTag(
    val publicTag64: String,
    val recognizableTag: String,
    val encryptedEnvelope: String,
)

object OfficialBuildAttestation {
    private const val AES_GCM = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val TAG64_BYTES = 8
    private const val PREFIX = "MINTARA-OFFICIAL-"
    private const val ENVELOPE_VERSION = "v1"
    private val secureRandom = SecureRandom()

    fun mint(secretKey: String, instanceLabel: String = "mintara-official"): MintedOfficialTag {
        require(secretKey.length >= 32) { "MINTARA_OFFICIAL_KEY must be at least 32 characters" }
        val raw64BitId = ByteArray(TAG64_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }

        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, deriveAes256Key(secretKey), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD("mintara:$instanceLabel".toByteArray(Charsets.UTF_8))
        val ciphertextAndAuthTag = cipher.doFinal(raw64BitId)

        // First 8 bytes of AES-GCM output are the encrypted 64-bit unique identifier.
        val encrypted64Hex = ciphertextAndAuthTag.copyOfRange(0, TAG64_BYTES).toHexUpper()
        val envelope = "$ENVELOPE_VERSION:${iv.toHexUpper()}:${ciphertextAndAuthTag.toHexUpper()}"
        return MintedOfficialTag(
            publicTag64 = encrypted64Hex,
            recognizableTag = "$PREFIX$encrypted64Hex",
            encryptedEnvelope = envelope,
        )
    }

    fun verify(
        imageTag: String,
        expectedPublicTag: String?,
        encryptedEnvelope: String?,
        secretKey: String?,
        instanceLabel: String = "mintara-official",
    ): OfficialIdentityStatus {
        val normalizedTag = imageTag.ifBlank { "self-hosted" }
        if (expectedPublicTag.isNullOrBlank() || encryptedEnvelope.isNullOrBlank() || secretKey.isNullOrBlank()) {
            return OfficialIdentityStatus(
                imageTag = normalizedTag,
                edition = if (normalizedTag == "official") "unverified-official" else "self-hosted",
                officialVerified = false,
                recognizableTag64 = null,
            )
        }

        val verified = runCatching {
            verifyEnvelope(expectedPublicTag, encryptedEnvelope, secretKey, instanceLabel)
        }.getOrDefault(false)

        return if (verified) {
            val cleanHex = expectedPublicTag.removePrefix(PREFIX).uppercase()
            OfficialIdentityStatus(
                imageTag = normalizedTag,
                edition = "official",
                officialVerified = true,
                recognizableTag64 = "$PREFIX$cleanHex",
            )
        } else {
            OfficialIdentityStatus(
                imageTag = normalizedTag,
                edition = "unverified",
                officialVerified = false,
                recognizableTag64 = null,
            )
        }
    }

    private fun verifyEnvelope(
        expectedPublicTag: String,
        encryptedEnvelope: String,
        secretKey: String,
        instanceLabel: String,
    ): Boolean {
        val parts = encryptedEnvelope.split(":")
        val cleanExpectedHex = expectedPublicTag.removePrefix(PREFIX).uppercase()
        if (parts.size != 3 || parts[0] != ENVELOPE_VERSION || cleanExpectedHex.length != TAG64_BYTES * 2) {
            return false
        }
        val iv = parts[1].hexToBytes()
        val cipherAndTag = parts[2].hexToBytes()
        if (iv.size != IV_BYTES || cipherAndTag.size != TAG64_BYTES + (GCM_TAG_BITS / 8)) return false

        // Authenticate full AES-256-GCM envelope before accepting the 64-bit tag.
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.DECRYPT_MODE, deriveAes256Key(secretKey), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD("mintara:$instanceLabel".toByteArray(Charsets.UTF_8))
        val plaintext = cipher.doFinal(cipherAndTag)
        val actualEncrypted64Hex = cipherAndTag.copyOfRange(0, TAG64_BYTES).toHexUpper()

        return plaintext.size == TAG64_BYTES && MessageDigest.isEqual(
            actualEncrypted64Hex.toByteArray(Charsets.UTF_8),
            cleanExpectedHex.toByteArray(Charsets.UTF_8),
        )
    }

    private fun deriveAes256Key(secretKey: String): SecretKeySpec {
        val digest = MessageDigest.getInstance("SHA-256").digest(secretKey.toByteArray(Charsets.UTF_8))
        return SecretKeySpec(digest, "AES")
    }

    private fun ByteArray.toHexUpper(): String = joinToString("") { b ->
        ((b.toInt() and 0xFF) + 0x100).toString(16).substring(1).uppercase()
    }

    private fun String.hexToBytes(): ByteArray {
        require(length % 2 == 0) { "Invalid hex length" }
        return ByteArray(length / 2) { i ->
            substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }
}
