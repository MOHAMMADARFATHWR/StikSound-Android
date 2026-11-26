package com.example.data.storage

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class GalleryExportResult(
    val uri: Uri,
    val displayName: String
)

/**
 * Exports rendered MP4 sound stickers directly into Movies/StikSound via MediaStore
 * so they appear immediately in Android's Gallery and WhatsApp's sticker picker.
 */
class GalleryExporter(private val context: Context) {

    suspend fun saveMp4ToGallery(sourceMp4File: File): GalleryExportResult =
        withContext(Dispatchers.IO) {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val displayName = "StikSound_$timestamp.mp4"

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveWithMediaStoreApi29Plus(sourceMp4File, displayName)
            } else {
                saveLegacyExternalMovies(sourceMp4File, displayName)
            }
        }

    private fun saveWithMediaStoreApi29Plus(
        sourceMp4File: File,
        displayName: String
    ): GalleryExportResult {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(
                MediaStore.Video.Media.RELATIVE_PATH,
                "${Environment.DIRECTORY_MOVIES}/StikSound"
            )
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }

        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val itemUri = resolver.insert(collection, values)
            ?: throw IOException("Failed to create MediaStore video entry.")

        try {
            resolver.openOutputStream(itemUri)?.use { out ->
                FileInputStream(sourceMp4File).use { input ->
                    input.copyTo(out, bufferSize = 32 * 1024)
                }
            } ?: throw IOException("Unable to open MediaStore output stream.")

            val publishValues = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
            }
            resolver.update(itemUri, publishValues, null, null)
            return GalleryExportResult(uri = itemUri, displayName = displayName)
        } catch (e: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun saveLegacyExternalMovies(
        sourceMp4File: File,
        displayName: String
    ): GalleryExportResult {
        val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
        val targetDir = File(moviesDir, "StikSound")
        if (!targetDir.exists()) targetDir.mkdirs()

        val destFile = File(targetDir, displayName)
        FileInputStream(sourceMp4File).use { input ->
            FileOutputStream(destFile).use { output ->
                input.copyTo(output, bufferSize = 32 * 1024)
            }
        }

        MediaScannerConnection.scanFile(
            context,
            arrayOf(destFile.absolutePath),
            arrayOf("video/mp4"),
            null
        )

        val shareableUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            destFile
        )
        return GalleryExportResult(uri = shareableUri, displayName = displayName)
    }
}
