package com.example.domain.validation

import com.example.domain.model.MediaValidationConstants
import com.example.domain.model.ValidationResult
import java.io.File
import java.util.Locale

object MediaValidator {

    fun validateImageMetadata(
        sizeBytes: Long,
        width: Int,
        height: Int,
        mimeType: String?
    ): ValidationResult {
        if (sizeBytes <= 0L) {
            return ValidationResult.Invalid("Image file appears to be empty.")
        }
        if (sizeBytes > MediaValidationConstants.MAX_IMAGE_SIZE_BYTES) {
            return ValidationResult.Invalid("Image exceeds the 20 MB maximum size limit.")
        }
        if (width <= 0 || height <= 0) {
            return ValidationResult.Invalid("Could not read valid image dimensions.")
        }
        if (width > MediaValidationConstants.MAX_IMAGE_DIMENSION_PX ||
            height > MediaValidationConstants.MAX_IMAGE_DIMENSION_PX
        ) {
            return ValidationResult.Invalid("Image dimensions exceed the 8000 × 8000 px limit.")
        }
        val normalizedMime = mimeType?.lowercase(Locale.ROOT)?.trim()
        if (normalizedMime != null && normalizedMime !in MediaValidationConstants.SUPPORTED_IMAGE_MIME_TYPES) {
            return ValidationResult.Invalid(
                "Unsupported image format ($normalizedMime). Use PNG, JPG, WebP, or GIF."
            )
        }
        return ValidationResult.Valid
    }

    fun validateAudioMetadata(
        sizeBytes: Long,
        durationMs: Long,
        fileName: String?,
        mimeType: String?
    ): ValidationResult {
        if (sizeBytes <= 0L) {
            return ValidationResult.Invalid("Audio file appears to be empty.")
        }
        if (sizeBytes > MediaValidationConstants.MAX_AUDIO_SIZE_BYTES) {
            return ValidationResult.Invalid("Audio exceeds the 25 MB maximum size limit.")
        }
        if (durationMs <= 0L) {
            return ValidationResult.Invalid("Could not determine audio duration. File may be corrupted.")
        }
        if (durationMs > MediaValidationConstants.MAX_AUDIO_DURATION_MS) {
            return ValidationResult.Invalid("Audio exceeds the 3 minute maximum duration limit.")
        }
        val ext = fileName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT)
        val mime = mimeType?.lowercase(Locale.ROOT).orEmpty()
        val mimeAllowed = mime.startsWith("audio/") || mime == "application/ogg"
        val extAllowed = ext != null && ext in MediaValidationConstants.SUPPORTED_AUDIO_EXTENSIONS
        if (!mimeAllowed && !extAllowed) {
            return ValidationResult.Invalid(
                "Unsupported audio format. Please select MP3, WAV, M4A, OGG, or AAC."
            )
        }
        return ValidationResult.Valid
    }

    /**
     * Strict path-traversal validation for ZIP archive entries.
     * Verifies the entry name contains no traversal sequences and resolves strictly within [destinationDir].
     */
    fun validateZipEntryDestination(destinationDir: File, entryName: String): File? {
        if (entryName.isBlank() ||
            entryName.contains('\u0000') ||
            entryName.startsWith("/") ||
            entryName.startsWith("\\") ||
            entryName.contains("..")
        ) {
            return null
        }

        val canonicalBase = destinationDir.canonicalFile
        val targetFile = File(canonicalBase, entryName)
        val canonicalTarget = targetFile.canonicalFile
        val basePathWithSep = canonicalBase.path.let {
            if (it.endsWith(File.separator)) it else it + File.separator
        }

        return if (canonicalTarget.path.startsWith(basePathWithSep)) {
            canonicalTarget
        } else {
            null
        }
    }

    /**
     * Validates a flat safe media filename referenced inside a project manifest.
     */
    fun isSafeFlatFileName(fileName: String?): Boolean {
        if (fileName.isNullOrBlank()) return false
        if (fileName.length > 128) return false
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains("..")) return false
        return fileName.matches(Regex("^[A-Za-z0-9._-]+$"))
    }
}
