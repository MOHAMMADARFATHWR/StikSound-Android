package com.example.data.storage

import android.content.Context
import android.graphics.Color as AndroidColor
import android.net.Uri
import com.example.data.media.AudioWaveformExtractor
import com.example.data.media.ImageInspector
import com.example.domain.model.AudioAsset
import com.example.domain.model.AudioTrimConfig
import com.example.domain.model.BackgroundColorOption
import com.example.domain.model.CropConfig
import com.example.domain.model.DurationPreset
import com.example.domain.model.ImageAsset
import com.example.domain.model.MediaValidationConstants
import com.example.domain.model.ProjectManifest
import com.example.domain.model.ProjectState
import com.example.domain.validation.MediaValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class LoadedProjectBundle(
    val imageAsset: ImageAsset?,
    val audioAsset: AudioAsset?,
    val cropConfig: CropConfig,
    val backgroundColor: BackgroundColorOption,
    val trimConfig: AudioTrimConfig
)

/**
 * Saves and loads portable `.stiksound.zip` project bundles containing `manifest.json`
 * and raw media assets, with strict path-traversal (`../`) and zip-bomb protection.
 */
class ProjectBundleManager(
    private val context: Context,
    private val imageInspector: ImageInspector,
    private val audioWaveformExtractor: AudioWaveformExtractor
) {

    companion object {
        private const val MANIFEST_FILENAME = "manifest.json"
    }

    suspend fun saveProjectBundle(
        targetUri: Uri,
        projectState: ProjectState
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val imageFile = projectState.imageAsset?.let { File(it.localFilePath) }
                ?.takeIf { it.exists() }
            val audioFile = projectState.audioAsset?.let { File(it.localFilePath) }
                ?.takeIf { it.exists() }

            val imageEntryName = imageFile?.let { file ->
                val ext = file.extension.lowercase(Locale.ROOT).ifBlank { "png" }
                "image.$ext"
            }
            val audioEntryName = audioFile?.let { file ->
                val ext = file.extension.lowercase(Locale.ROOT).ifBlank { "mp3" }
                "audio.$ext"
            }

            val manifestJson = JSONObject().apply {
                put("version", 1)
                put("image_file", imageEntryName ?: JSONObject.NULL)
                put("image_mime", projectState.imageAsset?.mimeType ?: JSONObject.NULL)
                put("image_display_name", projectState.imageAsset?.displayName ?: JSONObject.NULL)
                put("audio_file", audioEntryName ?: JSONObject.NULL)
                put("audio_mime", projectState.audioAsset?.mimeType ?: JSONObject.NULL)
                put("audio_display_name", projectState.audioAsset?.displayName ?: JSONObject.NULL)
                put("audio_source_label", projectState.audioAsset?.sourceLabel ?: JSONObject.NULL)
                put("crop_offset_x", projectState.cropConfig.offsetXFraction.toDouble())
                put("crop_offset_y", projectState.cropConfig.offsetYFraction.toDouble())
                put("background_color_hex", projectState.backgroundColor.hexString)
                put("start_ms", projectState.trimConfig.startMs)
                put("end_ms", projectState.trimConfig.endMs)
                put("duration_preset", projectState.trimConfig.preset.name)
            }

            context.contentResolver.openOutputStream(targetUri)?.use { rawOut ->
                ZipOutputStream(BufferedOutputStream(rawOut)).use { zos ->
                    // Write manifest.json
                    zos.putNextEntry(ZipEntry(MANIFEST_FILENAME))
                    zos.write(manifestJson.toString(2).toByteArray(Charsets.UTF_8))
                    zos.closeEntry()

                    // Write raw image asset if present
                    if (imageFile != null && imageEntryName != null) {
                        writeFileToZip(zos, imageEntryName, imageFile)
                    }

                    // Write raw audio asset if present
                    if (audioFile != null && audioEntryName != null) {
                        writeFileToZip(zos, audioEntryName, audioFile)
                    }
                }
            } ?: throw IOException("Unable to open destination file for saving project.")

            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun loadProjectBundle(sourceUri: Uri): Result<LoadedProjectBundle> =
        withContext(Dispatchers.IO) {
            val extractDir = File(
                context.cacheDir,
                "imported_project_${System.currentTimeMillis()}"
            ).apply { mkdirs() }

            try {
                var entryCount = 0
                var totalExtractedBytes = 0L

                context.contentResolver.openInputStream(sourceUri)?.use { rawIn ->
                    ZipInputStream(BufferedInputStream(rawIn)).use { zis ->
                        while (true) {
                            val entry = zis.nextEntry ?: break
                            entryCount++
                            if (entryCount > MediaValidationConstants.PROJECT_ZIP_MAX_ENTRIES) {
                                throw SecurityException("Archive contains too many entries.")
                            }

                            // Strict path-traversal validation before touching filesystem
                            val safeTarget = MediaValidator.validateZipEntryDestination(
                                destinationDir = extractDir,
                                entryName = entry.name
                            ) ?: throw SecurityException(
                                "Blocked unsafe archive entry path: ${entry.name}"
                            )

                            if (entry.isDirectory) {
                                safeTarget.mkdirs()
                                zis.closeEntry()
                                continue
                            }

                            safeTarget.parentFile?.mkdirs()
                            FileOutputStream(safeTarget).use { fos ->
                                val buffer = ByteArray(16 * 1024)
                                while (true) {
                                    val read = zis.read(buffer)
                                    if (read <= 0) break
                                    totalExtractedBytes += read
                                    if (totalExtractedBytes > MediaValidationConstants.PROJECT_ZIP_MAX_TOTAL_BYTES) {
                                        throw SecurityException(
                                            "Project archive exceeds the 50 MB uncompressed safety limit."
                                        )
                                    }
                                    fos.write(buffer, 0, read)
                                }
                            }
                            zis.closeEntry()
                        }
                    }
                } ?: throw IOException("Unable to open selected project bundle.")

                val manifestFile = File(extractDir, MANIFEST_FILENAME)
                if (!manifestFile.exists()) {
                    throw IllegalArgumentException("Invalid .stiksound.zip: missing manifest.json.")
                }

                val json = JSONObject(manifestFile.readText(Charsets.UTF_8))
                val manifest = parseManifest(json)

                val imageAsset = manifest.imageFileName?.let { safeName ->
                    if (!MediaValidator.isSafeFlatFileName(safeName)) {
                        throw SecurityException("Manifest references invalid image filename.")
                    }
                    val imgFile = MediaValidator.validateZipEntryDestination(extractDir, safeName)
                        ?.takeIf { it.exists() }
                        ?: throw IOException("Manifest image asset is missing from archive.")
                    val displayName = json.optString("image_display_name", safeName)
                        .ifBlank { safeName }
                    imageInspector.inspectLocalImageFile(
                        file = imgFile,
                        displayName = displayName,
                        mimeTypeHint = manifest.imageMimeType
                    )
                }

                val audioAsset = manifest.audioFileName?.let { safeName ->
                    if (!MediaValidator.isSafeFlatFileName(safeName)) {
                        throw SecurityException("Manifest references invalid audio filename.")
                    }
                    val audFile = MediaValidator.validateZipEntryDestination(extractDir, safeName)
                        ?.takeIf { it.exists() }
                        ?: throw IOException("Manifest audio asset is missing from archive.")
                    val displayName = json.optString("audio_display_name", safeName)
                        .ifBlank { safeName }
                    audioWaveformExtractor.inspectLocalAudioFile(
                        file = audFile,
                        displayName = displayName,
                        mimeTypeHint = manifest.audioMimeType,
                        sourceLabel = manifest.audioSourceLabel ?: "Project bundle"
                    )
                }

                val cropConfig = CropConfig(
                    offsetXFraction = manifest.cropOffsetXFraction,
                    offsetYFraction = manifest.cropOffsetYFraction
                ).clamped()

                val parsedColor = parseSafeBackgroundColor(manifest.backgroundColorHex)
                val preset = runCatching {
                    DurationPreset.valueOf(manifest.durationPreset)
                }.getOrDefault(DurationPreset.TEN_SECONDS)

                val trimConfig = AudioTrimConfig(
                    startMs = manifest.startMs,
                    endMs = manifest.endMs,
                    preset = preset
                ).normalized(audioAsset?.durationMs ?: 0L)

                Result.success(
                    LoadedProjectBundle(
                        imageAsset = imageAsset,
                        audioAsset = audioAsset,
                        cropConfig = cropConfig,
                        backgroundColor = parsedColor,
                        trimConfig = trimConfig
                    )
                )
            } catch (e: Exception) {
                extractDir.deleteRecursively()
                Result.failure(e)
            }
        }

    private fun parseManifest(json: JSONObject): ProjectManifest {
        return ProjectManifest(
            version = json.optInt("version", 1),
            imageFileName = json.optStringOrNull("image_file"),
            imageMimeType = json.optStringOrNull("image_mime"),
            audioFileName = json.optStringOrNull("audio_file"),
            audioMimeType = json.optStringOrNull("audio_mime"),
            audioSourceLabel = json.optStringOrNull("audio_source_label"),
            cropOffsetXFraction = json.optDouble("crop_offset_x", 0.5).toFloat().coerceIn(0f, 1f),
            cropOffsetYFraction = json.optDouble("crop_offset_y", 0.5).toFloat().coerceIn(0f, 1f),
            backgroundColorHex = json.optString("background_color_hex", "#FFFFFF"),
            startMs = json.optLong("start_ms", 0L).coerceAtLeast(0L),
            endMs = json.optLong("end_ms", 0L).coerceAtLeast(0L),
            durationPreset = json.optString("duration_preset", DurationPreset.TEN_SECONDS.name)
        )
    }

    private fun parseSafeBackgroundColor(hex: String): BackgroundColorOption {
        val cleaned = hex.trim()
        val parsedArgb = try {
            if (cleaned.matches(Regex("^#[0-9A-Fa-f]{6}$"))) {
                AndroidColor.parseColor(cleaned)
            } else {
                AndroidColor.WHITE
            }
        } catch (_: Exception) {
            AndroidColor.WHITE
        }
        return BackgroundColorOption.Presets.firstOrNull { it.argb == parsedArgb }
            ?: BackgroundColorOption(argb = parsedArgb, label = cleaned.uppercase(Locale.ROOT))
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val value = optString(key, "")
        return value.ifBlank { null }
    }

    private fun writeFileToZip(zos: ZipOutputStream, entryName: String, file: File) {
        zos.putNextEntry(ZipEntry(entryName))
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = fis.read(buf)
                if (read <= 0) break
                zos.write(buf, 0, read)
            }
        }
        zos.closeEntry()
    }
}
