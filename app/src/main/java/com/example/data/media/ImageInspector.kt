package com.example.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import com.example.domain.model.CropConfig
import com.example.domain.model.ImageAsset
import com.example.domain.model.MediaValidationConstants
import com.example.domain.model.ValidationResult
import com.example.domain.validation.MediaValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

class ImageInspector(private val context: Context) {

    private val workspaceDir: File
        get() = File(context.cacheDir, "workspace_media").apply { mkdirs() }

    suspend fun importAndValidateImage(uri: Uri): Result<ImageAsset> = withContext(Dispatchers.IO) {
        try {
            val mimeType = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT)
            val displayName = resolveDisplayName(uri) ?: "sticker_image"
            val extension = inferImageExtension(mimeType, displayName)
            val targetFile = File(workspaceDir, "image_${System.currentTimeMillis()}.$extension")

            val copiedBytes = copyUriWithLimit(
                uri = uri,
                destFile = targetFile,
                maxBytes = MediaValidationConstants.MAX_IMAGE_SIZE_BYTES
            )

            val asset = inspectLocalImageFile(
                file = targetFile,
                displayName = displayName,
                mimeTypeHint = mimeType,
                sizeBytes = copiedBytes
            )
            Result.success(asset)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun inspectLocalImageFile(
        file: File,
        displayName: String = file.name,
        mimeTypeHint: String? = null,
        sizeBytes: Long = file.length()
    ): ImageAsset {
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
        }
        BitmapFactory.decodeFile(file.absolutePath, options)

        val resolvedMime = (options.outMimeType ?: mimeTypeHint)?.lowercase(Locale.ROOT)
        val validation = MediaValidator.validateImageMetadata(
            sizeBytes = sizeBytes,
            width = options.outWidth,
            height = options.outHeight,
            mimeType = resolvedMime
        )
        if (validation is ValidationResult.Invalid) {
            file.delete()
            throw IllegalArgumentException(validation.reason)
        }

        val isGif = resolvedMime == "image/gif" || GifFrameDecoder.isGifFile(file)
        val frameCount = if (isGif) GifFrameDecoder.countFrames(file) else 1
        val isAnimatedGif = isGif && frameCount > 1

        return ImageAsset(
            localFilePath = file.absolutePath,
            displayName = displayName,
            mimeType = resolvedMime ?: if (isGif) "image/gif" else "image/png",
            width = options.outWidth,
            height = options.outHeight,
            sizeBytes = sizeBytes,
            isAnimatedGif = isAnimatedGif,
            frameCount = frameCount
        )
    }

    /**
     * Renders a static image into an exact square [outputDimensionPx] x [outputDimensionPx]
     * bitmap with [backgroundColorArgb] behind any transparent areas.
     */
    fun renderCroppedStaticBitmap(
        file: File,
        cropConfig: CropConfig,
        outputDimensionPx: Int,
        backgroundColorArgb: Int
    ): Bitmap {
        val sourceBitmap = decodeFullBitmapSafely(file)
            ?: throw IOException("Failed to decode image bitmap.")
        try {
            val cropRect = cropConfig.toSourceSquareRect(sourceBitmap.width, sourceBitmap.height)
            val src = Rect(
                cropRect.left,
                cropRect.top,
                cropRect.left + cropRect.size,
                cropRect.top + cropRect.size
            )
            val dst = Rect(0, 0, outputDimensionPx, outputDimensionPx)
            val outBitmap = Bitmap.createBitmap(
                outputDimensionPx,
                outputDimensionPx,
                Bitmap.Config.ARGB_8888
            )
            val canvas = Canvas(outBitmap)
            canvas.drawColor(backgroundColorArgb)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(sourceBitmap, src, dst, paint)
            return outBitmap
        } finally {
            sourceBitmap.recycle()
        }
    }

    /**
     * Decodes a preview-sized bitmap (capped around 1024px) for smooth interactive Compose UI display.
     */
    suspend fun loadPreviewBitmap(file: File): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            var sampleSize = 1
            while (maxDim / sampleSize > 1024) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        } catch (_: Exception) {
            null
        }
    }

    private fun decodeFullBitmapSafely(file: File): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return try {
                val source = ImageDecoder.createSource(file)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val maxSide = maxOf(info.size.width, info.size.height)
                    if (maxSide > 2048) {
                        val scale = 2048f / maxSide.toFloat()
                        decoder.setTargetSize(
                            (info.size.width * scale).toInt().coerceAtLeast(2),
                            (info.size.height * scale).toInt().coerceAtLeast(2)
                        )
                    }
                }
            } catch (_: Exception) {
                decodeWithBitmapFactory(file)
            }
        }
        return decodeWithBitmapFactory(file)
    }

    private fun decodeWithBitmapFactory(file: File): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val maxSide = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        var sample = 1
        while (maxSide / sample > 2048) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun copyUriWithLimit(uri: Uri, destFile: File, maxBytes: Long): Long {
        var total = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > maxBytes) {
                        destFile.delete()
                        throw IllegalArgumentException(
                            "Image exceeds the ${maxBytes / (1024 * 1024)} MB maximum size limit."
                        )
                    }
                    output.write(buffer, 0, read)
                }
            }
        } ?: throw IOException("Unable to open selected image.")
        return total
    }

    private fun resolveDisplayName(uri: Uri): String? {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return cursor.getString(idx)
                }
            }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun inferImageExtension(mimeType: String?, displayName: String): String {
        return when (mimeType) {
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> {
                val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (ext in setOf("png", "jpg", "jpeg", "webp", "gif")) ext else "png"
            }
        }
    }
}
