package app.mintara.backend

import kotlinx.serialization.Serializable
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

enum class AllowedUploadFormat { PNG, JPEG, PDF, STL, THREE_MF, OBJ }
enum class MalwareScanStatus { CLEAN, QUARANTINED, SCAN_UNAVAILABLE }

interface MalwareScannerHook {
    fun scan(bytes: ByteArray, format: AllowedUploadFormat): MalwareScanStatus
}

object DefaultUnconfiguredScannerHook : MalwareScannerHook {
    override fun scan(bytes: ByteArray, format: AllowedUploadFormat): MalwareScanStatus =
        MalwareScanStatus.SCAN_UNAVAILABLE
}

sealed interface UploadValidationResult {
    data class Accepted(
        val objectKey: String,
        val sanitizedFilename: String,
        val verifiedFormat: AllowedUploadFormat,
        val sha256Hex: String,
        val scanStatus: MalwareScanStatus,
        val sizeBytes: Int,
    ) : UploadValidationResult

    data class Rejected(val reason: String) : UploadValidationResult
}

/**
 * Hardened file upload validator for customer 3D models & reference images:
 * - Strict size limit & path-traversal filename sanitization.
 * - Magic-byte + structural verification (never trusts extensions alone).
 * - Bounded 3MF ZIP decompression check to block zip-bombs.
 * - Rejects script/HTML/executable polyglots in OBJ/STL.
 * - Random UUID object key stored outside webroot.
 */
object UploadSecurityValidator {
    private const val MAX_3MF_UNCOMPRESSED_BYTES = 50L * 1024L * 1024L
    private const val MAX_3MF_ENTRIES = 128

    fun validate(
        originalFilename: String,
        bytes: ByteArray,
        maxSizeBytes: Long,
        scannerHook: MalwareScannerHook = DefaultUnconfiguredScannerHook,
    ): UploadValidationResult {
        val preflightError = when {
            bytes.isEmpty() -> "Uploaded file is empty"
            bytes.size.toLong() > maxSizeBytes -> "File exceeds maximum allowed size ($maxSizeBytes bytes)"
            else -> null
        }
        val sanitized = if (preflightError == null) sanitizeFilename(originalFilename) else null
        val format = sanitized?.let { verifyContentSignature(it.substringAfterLast('.', "").lowercase(), bytes) }
        val scanStatus = format?.let { scannerHook.scan(bytes, it) }

        return when {
            preflightError != null -> UploadValidationResult.Rejected(preflightError)
            sanitized == null -> UploadValidationResult.Rejected("Invalid or unsafe filename")
            format == null -> UploadValidationResult.Rejected(
                "File signature does not match an allowed format (PNG, JPEG, PDF, STL, 3MF, OBJ)",
            )
            scanStatus == MalwareScanStatus.QUARANTINED -> UploadValidationResult.Rejected(
                "File quarantined by malware scanner",
            )
            else -> {
                val sha256 = MessageDigest.getInstance("SHA-256")
                    .digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                UploadValidationResult.Accepted(
                    objectKey = "quarantine/${BackendIdGenerator.newUuid()}",
                    sanitizedFilename = sanitized,
                    verifiedFormat = format,
                    sha256Hex = sha256,
                    scanStatus = scanStatus ?: MalwareScanStatus.SCAN_UNAVAILABLE,
                    sizeBytes = bytes.size,
                )
            }
        }
    }

    internal fun sanitizeFilename(raw: String): String? {
        val unsafeTokens = listOf("..", "/", "\\", "\u0000")
        if (unsafeTokens.any { raw.contains(it) }) return null
        val cleaned = raw.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (cleaned.isEmpty() || cleaned.length > 120 || cleaned.startsWith('.')) return null
        return cleaned
    }

    private fun verifyContentSignature(ext: String, bytes: ByteArray): AllowedUploadFormat? = when (ext) {
        "png" -> if (hasPrefix(bytes, byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))) {
            AllowedUploadFormat.PNG
        } else {
            null
        }
        "jpg", "jpeg" -> if (hasPrefix(bytes, byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))) {
            AllowedUploadFormat.JPEG
        } else {
            null
        }
        "pdf" -> if (hasPrefix(bytes, "%PDF-".toByteArray(Charsets.US_ASCII))) AllowedUploadFormat.PDF else null
        "stl" -> if (isValidStl(bytes)) AllowedUploadFormat.STL else null
        "3mf" -> if (isValidBounded3mf(bytes)) AllowedUploadFormat.THREE_MF else null
        "obj" -> if (isValidObjText(bytes)) AllowedUploadFormat.OBJ else null
        else -> null
    }

    private fun hasPrefix(bytes: ByteArray, prefix: ByteArray): Boolean =
        bytes.size >= prefix.size && prefix.indices.all { bytes[it] == prefix[it] }

    private fun isValidStl(bytes: ByteArray): Boolean {
        val asciiHead = bytes.copyOfRange(0, minOf(bytes.size, 80)).toString(Charsets.US_ASCII)
        if (asciiHead.startsWith("solid ") && !asciiHead.contains("<script", ignoreCase = true)) {
            return true
        }
        // Binary STL: 80-byte header + 4-byte uint32 triangle count + 50 bytes per triangle
        if (bytes.size >= 84) {
            val count = (bytes[80].toInt() and 0xFF) or
                ((bytes[81].toInt() and 0xFF) shl 8) or
                ((bytes[82].toInt() and 0xFF) shl 16) or
                ((bytes[83].toInt() and 0xFF) shl 24)
            if (count in 1..2_000_000 && bytes.size.toLong() == 84L + count.toLong() * 50L) {
                return true
            }
        }
        return false
    }

    private fun isValidBounded3mf(bytes: ByteArray): Boolean {
        if (!hasPrefix(bytes, byteArrayOf(0x50, 0x4B, 0x03, 0x04))) return false
        return runCatching {
            var entries = 0
            var totalUncompressed = 0L
            var hasModelOrContentTypes = false
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    entries++
                    if (entries > MAX_3MF_ENTRIES || entry.name.contains("..")) return false
                    if (entry.name.equals("[Content_Types].xml", ignoreCase = true) ||
                        entry.name.endsWith(".model", ignoreCase = true)
                    ) {
                        hasModelOrContentTypes = true
                    }
                    val buf = ByteArray(4096)
                    var read = zis.read(buf)
                    while (read > 0) {
                        totalUncompressed += read
                        if (totalUncompressed > MAX_3MF_UNCOMPRESSED_BYTES) return false
                        read = zis.read(buf)
                    }
                    entry = zis.nextEntry
                }
            }
            hasModelOrContentTypes
        }.getOrDefault(false)
    }

    private fun isValidObjText(bytes: ByteArray): Boolean {
        val text = bytes.toString(Charsets.UTF_8)
        if (text.contains("<script", ignoreCase = true) || text.contains("<?php", ignoreCase = true)) return false
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith('#') }
        return lines.any { it.startsWith("v ") || it.startsWith("f ") }
    }
}

@Serializable
data class CreatePublicLinkRequest(
    val title: String,
    val allowedMaterials: List<String> = listOf("PLA", "PETG"),
    val allowedColors: List<String> = listOf("Black", "White"),
    val privacyNotice: String = "Uploaded files and contact details are reviewed by the maker only and deleted after retention.",
    val maxRequests: Int = 20,
    val expiresAtUtc: Long? = null,
    val allowFileUploads: Boolean = true,
)

/**
 * Whitelisted public view of an estimate link — NEVER exposes internal filament purchase cost,
 * labor rates, other clients, private commissions, or secrets.
 */
@Serializable
data class PublicLinkView(
    val title: String,
    val allowedMaterials: List<String>,
    val allowedColors: List<String>,
    val privacyNotice: String,
    val allowFileUploads: Boolean,
    val nonBindingQuoteNotice: String = "Public requests are non-binding until reviewed and quoted by the maker.",
)

@Serializable
data class CustomerSubmissionRequest(
    val customerName: String,
    val customerContact: String,
    val requestedItem: String,
    val desiredMaterial: String,
    val desiredColor: String,
    val quantity: Int = 1,
    val notes: String? = null,
    val budgetMinor: Long = 0L,
    val currencyCode: String = "USD",
    val privacyAccepted: Boolean,
)

@Serializable
data class StoredWebSubmission(
    val submissionId: String,
    val tenantId: String,
    val customerName: String,
    val customerContact: String,
    val requestedItem: String,
    val notes: String = "",
    val budgetMinor: Long = 0L,
    val currencyCode: String = "USD",
    val createdAtUtc: Long = 0L,
    val linkTitle: String = "Commission Request",
    val desiredMaterial: String = "Custom",
    val desiredColor: String = "Standard",
    val quantity: Int = 1,
    val trackingTokenHash: String = "",
    val trackingPath: String = "",
    var status: String = "REQUESTED",
    var quotedPriceMinor: Long = 0L,
)

@Serializable
data class StoredWebChatMessage(
    val messageId: String,
    val submissionId: String,
    val senderRole: String,
    val body: String,
    val sentAtUtc: Long,
)

@Serializable
internal data class StoredPublicLink(
    val id: String,
    val tenantId: String,
    val tokenHash: String,
    val view: PublicLinkView,
    val maxRequests: Int,
    var requestCount: Int = 0,
    val expiresAtUtc: Long? = null,
    var revoked: Boolean = false,
)

internal fun sha256Hex(raw: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(raw.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
