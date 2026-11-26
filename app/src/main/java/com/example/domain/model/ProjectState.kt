package com.example.domain.model

import android.graphics.Color as AndroidColor
import android.net.Uri
import kotlin.math.min
import kotlin.math.roundToInt

object MediaValidationConstants {
    const val MAX_IMAGE_SIZE_BYTES: Long = 20L * 1024L * 1024L // 20 MB
    const val MAX_IMAGE_DIMENSION_PX: Int = 8000
    const val MAX_OUTPUT_DIMENSION_PX: Int = 512

    const val MAX_AUDIO_SIZE_BYTES: Long = 25L * 1024L * 1024L // 25 MB
    const val MAX_AUDIO_DURATION_MS: Long = 3L * 60L * 1000L // 3 minutes

    const val MIN_TRIM_DURATION_MS: Long = 100L // 0.1s
    const val WAVEFORM_PEAK_COUNT: Int = 1024

    const val MYINSTANTS_TIMEOUT_SECONDS: Long = 20L
    const val MYINSTANTS_MAX_HTML_BYTES: Long = 2L * 1024L * 1024L // 2 MB
    const val PROJECT_ZIP_MAX_ENTRIES: Int = 16
    const val PROJECT_ZIP_MAX_TOTAL_BYTES: Long = 50L * 1024L * 1024L // 50 MB

    val SUPPORTED_IMAGE_MIME_TYPES: Set<String> = setOf(
        "image/png",
        "image/jpeg",
        "image/jpg",
        "image/webp",
        "image/gif"
    )

    val SUPPORTED_AUDIO_EXTENSIONS: Set<String> = setOf(
        "mp3", "wav", "m4a", "ogg", "aac"
    )
}

enum class DurationPreset(val maxDurationMs: Long, val label: String) {
    FIVE_SECONDS(5_000L, "5s"),
    TEN_SECONDS(10_000L, "10s")
}

data class ImageAsset(
    val localFilePath: String,
    val displayName: String,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val isAnimatedGif: Boolean,
    val frameCount: Int = 1
) {
    val outputDimensionPx: Int
        get() = computeEvenOutputDimension(width, height)

    companion object {
        /**
         * Caps output resolution to the image's shortest side, up to 512px,
         * and rounds down to an even number (>= 2) for H.264 encoder compatibility.
         */
        fun computeEvenOutputDimension(width: Int, height: Int): Int {
            val shortest = min(width, height).coerceAtLeast(2)
            val capped = min(shortest, MediaValidationConstants.MAX_OUTPUT_DIMENSION_PX)
            val even = capped - (capped % 2)
            return even.coerceAtLeast(2)
        }
    }
}

/**
 * Defines a 1:1 square crop region inside a source image of dimensions [sourceWidth] x [sourceHeight].
 * [offsetXFraction] and [offsetYFraction] are in [0f..1f] representing where the square sits along
 * the available pan range (0.5f = centered).
 */
data class CropConfig(
    val offsetXFraction: Float = 0.5f,
    val offsetYFraction: Float = 0.5f
) {
    fun clamped(): CropConfig = CropConfig(
        offsetXFraction = offsetXFraction.coerceIn(0f, 1f),
        offsetYFraction = offsetYFraction.coerceIn(0f, 1f)
    )

    /**
     * Computes exact integer pixel crop rectangle (left, top, size) for a source image.
     */
    fun toSourceSquareRect(sourceWidth: Int, sourceHeight: Int): SquareCropRect {
        val side = min(sourceWidth, sourceHeight).coerceAtLeast(1)
        val maxPanX = (sourceWidth - side).coerceAtLeast(0)
        val maxPanY = (sourceHeight - side).coerceAtLeast(0)
        val left = (maxPanX * offsetXFraction.coerceIn(0f, 1f)).roundToInt().coerceIn(0, maxPanX)
        val top = (maxPanY * offsetYFraction.coerceIn(0f, 1f)).roundToInt().coerceIn(0, maxPanY)
        return SquareCropRect(left = left, top = top, size = side)
    }

    companion object {
        val Centered = CropConfig(0.5f, 0.5f)
    }
}

data class SquareCropRect(
    val left: Int,
    val top: Int,
    val size: Int
)

data class AudioAsset(
    val localFilePath: String,
    val displayName: String,
    val mimeType: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val sourceLabel: String = "Local file",
    val waveformPeaks: List<Float> = emptyList()
)

data class AudioTrimConfig(
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    val preset: DurationPreset = DurationPreset.TEN_SECONDS
) {
    val durationMs: Long
        get() = (endMs - startMs).coerceAtLeast(0L)

    fun normalized(totalAudioDurationMs: Long): AudioTrimConfig {
        if (totalAudioDurationMs <= 0L) {
            return copy(startMs = 0L, endMs = 0L)
        }
        val minClip = min(MediaValidationConstants.MIN_TRIM_DURATION_MS, totalAudioDurationMs)
        val maxClip = min(preset.maxDurationMs, totalAudioDurationMs)
        val safeStart = startMs.coerceIn(0L, (totalAudioDurationMs - minClip).coerceAtLeast(0L))
        val desiredLen = (endMs - startMs).coerceIn(minClip, maxClip)
        val safeEnd = (safeStart + desiredLen).coerceAtMost(totalAudioDurationMs)
        val finalStart = if (safeEnd - safeStart < minClip) {
            (safeEnd - minClip).coerceAtLeast(0L)
        } else {
            safeStart
        }
        return copy(startMs = finalStart, endMs = safeEnd)
    }

    companion object {
        fun initialForDuration(
            totalAudioDurationMs: Long,
            preset: DurationPreset = DurationPreset.TEN_SECONDS
        ): AudioTrimConfig {
            val end = min(totalAudioDurationMs, preset.maxDurationMs)
            return AudioTrimConfig(startMs = 0L, endMs = end, preset = preset)
        }
    }
}

data class BackgroundColorOption(
    val argb: Int = AndroidColor.WHITE,
    val label: String = "White"
) {
    val hexString: String
        get() = String.format("#%06X", 0xFFFFFF and argb)

    companion object {
        val White = BackgroundColorOption(AndroidColor.WHITE, "White")
        val Black = BackgroundColorOption(AndroidColor.BLACK, "Black")
        val Emerald = BackgroundColorOption(0xFF25D366.toInt(), "Emerald")
        val Cobalt = BackgroundColorOption(0xFF1D4ED8.toInt(), "Cobalt")
        val Sunset = BackgroundColorOption(0xFFF97316.toInt(), "Sunset")

        val Presets: List<BackgroundColorOption> = listOf(White, Black, Emerald, Cobalt, Sunset)
    }
}

enum class ExportActionMode {
    SAVE_ONLY,
    SAVE_AND_SHARE_WHATSAPP
}

/**
 * Value signature representing all inputs that affect the rendered MP4 output.
 * Allows instant direct WhatsApp sharing when the user hasn't modified the sticker since last export.
 */
data class ExportSignature(
    val imageFilePath: String,
    val cropOffsetXFraction: Float,
    val cropOffsetYFraction: Float,
    val backgroundColorArgb: Int,
    val audioFilePath: String,
    val trimStartMs: Long,
    val trimEndMs: Long
) {
    companion object {
        fun fromProjectState(state: ProjectState): ExportSignature? {
            val image = state.imageAsset ?: return null
            val audio = state.audioAsset ?: return null
            return ExportSignature(
                imageFilePath = image.localFilePath,
                cropOffsetXFraction = state.cropConfig.offsetXFraction,
                cropOffsetYFraction = state.cropConfig.offsetYFraction,
                backgroundColorArgb = state.backgroundColor.argb,
                audioFilePath = audio.localFilePath,
                trimStartMs = state.trimConfig.startMs,
                trimEndMs = state.trimConfig.endMs
            )
        }
    }
}

sealed class ExportState {
    data object Idle : ExportState()
    data class Exporting(
        val progress: Float,
        val stageLabel: String,
        val mode: ExportActionMode = ExportActionMode.SAVE_ONLY
    ) : ExportState()
    data class Success(
        val outputUri: Uri,
        val fileName: String,
        val resolutionPx: Int,
        val durationMs: Long,
        val showGuideSheet: Boolean = true
    ) : ExportState()
    data class Error(val message: String) : ExportState()
}

data class ProjectState(
    val imageAsset: ImageAsset? = null,
    val cropConfig: CropConfig = CropConfig.Centered,
    val backgroundColor: BackgroundColorOption = BackgroundColorOption.White,
    val audioAsset: AudioAsset? = null,
    val trimConfig: AudioTrimConfig = AudioTrimConfig(),
    val isLoadingImage: Boolean = false,
    val isLoadingAudio: Boolean = false,
    val isFetchingMyInstants: Boolean = false,
    val isExtractingWaveform: Boolean = false,
    val isPlayingPreview: Boolean = false,
    val previewPlayheadMs: Long = 0L,
    val isSavingOrLoadingProject: Boolean = false,
    val exportState: ExportState = ExportState.Idle,
    val statusMessage: String? = null,
    val errorMessage: String? = null
) {
    val canExport: Boolean
        get() = imageAsset != null &&
            audioAsset != null &&
            trimConfig.durationMs >= min(
                MediaValidationConstants.MIN_TRIM_DURATION_MS,
                audioAsset.durationMs
            ) &&
            !isLoadingImage &&
            !isLoadingAudio &&
            !isFetchingMyInstants &&
            exportState !is ExportState.Exporting
}

data class ProjectManifest(
    val version: Int = 1,
    val imageFileName: String?,
    val imageMimeType: String?,
    val audioFileName: String?,
    val audioMimeType: String?,
    val audioSourceLabel: String?,
    val cropOffsetXFraction: Float,
    val cropOffsetYFraction: Float,
    val backgroundColorHex: String,
    val startMs: Long,
    val endMs: Long,
    val durationPreset: String
)

sealed class ValidationResult {
    data object Valid : ValidationResult()
    data class Invalid(val reason: String) : ValidationResult()
}
