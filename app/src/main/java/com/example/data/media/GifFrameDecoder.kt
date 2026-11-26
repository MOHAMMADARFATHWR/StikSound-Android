package com.example.data.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.example.domain.model.CropConfig
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import kotlin.math.min

data class DecodedGifFrame(
    val bitmap: Bitmap,
    val delayMs: Int
)

/**
 * Pure-Kotlin GIF87a/GIF89a frame & delay decoder.
 * Decodes each frame with full LZW decompression, transparency, and disposal handling,
 * then immediately crops & scales to the target output square so memory stays bounded.
 */
object GifFrameDecoder {

    private const val MAX_DECODED_FRAMES = 300
    private const val DEFAULT_DELAY_MS = 100
    private const val MIN_DELAY_MS = 20

    fun isGifFile(file: File): Boolean {
        if (!file.exists() || file.length() < 6) return false
        val header = ByteArray(6)
        FileInputStream(file).use { fis ->
            if (fis.read(header) < 6) return false
        }
        val sig = String(header, Charsets.US_ASCII)
        return sig == "GIF87a" || sig == "GIF89a"
    }

    /**
     * Quickly scans GIF blocks to count image descriptors without allocating pixel buffers.
     */
    fun countFrames(file: File): Int {
        if (!isGifFile(file)) return 1
        return try {
            val bytes = file.readBytes()
            val reader = ByteReader(bytes)
            reader.skip(6) // header
            if (!reader.hasRemaining(7)) return 1
            reader.skip(4) // width, height
            val packed = reader.readU8()
            reader.skip(2) // bgColor, aspect
            if ((packed and 0x80) != 0) {
                val gctSize = 3 * (1 shl ((packed and 0x07) + 1))
                reader.skip(gctSize)
            }
            var frames = 0
            while (reader.hasRemaining(1) && frames < MAX_DECODED_FRAMES) {
                when (reader.readU8()) {
                    0x2C -> { // Image Descriptor
                        if (!reader.hasRemaining(9)) break
                        reader.skip(8)
                        val imgPacked = reader.readU8()
                        if ((imgPacked and 0x80) != 0) {
                            val lctSize = 3 * (1 shl ((imgPacked and 0x07) + 1))
                            reader.skip(lctSize)
                        }
                        if (!reader.hasRemaining(1)) break
                        reader.readU8() // LZW min code size
                        skipSubBlocks(reader)
                        frames++
                    }
                    0x21 -> { // Extension
                        if (!reader.hasRemaining(1)) break
                        reader.readU8() // label
                        skipSubBlocks(reader)
                    }
                    0x3B -> break // Trailer
                    else -> break
                }
            }
            frames.coerceAtLeast(1)
        } catch (_: Exception) {
            1
        }
    }

    /**
     * Decodes all frames of an animated GIF, already square-cropped, composited onto [backgroundColorArgb],
     * and scaled to [outputDimensionPx] x [outputDimensionPx].
     */
    fun decodeCroppedFrames(
        file: File,
        cropConfig: CropConfig,
        outputDimensionPx: Int,
        backgroundColorArgb: Int
    ): List<DecodedGifFrame> {
        val bytes = file.readBytes()
        val reader = ByteReader(bytes)
        if (!reader.hasRemaining(13)) return emptyList()

        val sig = String(bytes, 0, 6, Charsets.US_ASCII)
        if (sig != "GIF87a" && sig != "GIF89a") return emptyList()
        reader.skip(6)

        val logicalWidth = reader.readU16LE()
        val logicalHeight = reader.readU16LE()
        if (logicalWidth <= 0 || logicalHeight <= 0) return emptyList()

        val lsdPacked = reader.readU8()
        reader.readU8() // bgColorIndex
        reader.readU8() // pixelAspect

        val globalColorTable = if ((lsdPacked and 0x80) != 0) {
            readColorTable(reader, 1 shl ((lsdPacked and 0x07) + 1))
        } else {
            IntArray(256)
        }

        val canvasPixels = IntArray(logicalWidth * logicalHeight)
        var previousCanvasPixels: IntArray? = null

        val cropRect = cropConfig.toSourceSquareRect(logicalWidth, logicalHeight)
        val srcRect = Rect(
            cropRect.left,
            cropRect.top,
            cropRect.left + cropRect.size,
            cropRect.top + cropRect.size
        )
        val dstRect = Rect(0, 0, outputDimensionPx, outputDimensionPx)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        val fullFrameBitmap = Bitmap.createBitmap(logicalWidth, logicalHeight, Bitmap.Config.ARGB_8888)
        val results = ArrayList<DecodedGifFrame>()

        var disposalMethod = 0
        var hasTransparency = false
        var transparentIndex = -1
        var delayMs = DEFAULT_DELAY_MS

        try {
            while (reader.hasRemaining(1) && results.size < MAX_DECODED_FRAMES) {
                when (reader.readU8()) {
                    0x21 -> { // Extension
                        if (!reader.hasRemaining(1)) break
                        val label = reader.readU8()
                        if (label == 0xF9 && reader.hasRemaining(6)) { // Graphics Control Extension
                            val blockSize = reader.readU8()
                            if (blockSize == 4) {
                                val gcePacked = reader.readU8()
                                disposalMethod = (gcePacked shr 2) and 0x07
                                hasTransparency = (gcePacked and 0x01) != 0
                                val rawDelayCs = reader.readU16LE()
                                delayMs = if (rawDelayCs <= 1) DEFAULT_DELAY_MS else (rawDelayCs * 10).coerceAtLeast(MIN_DELAY_MS)
                                transparentIndex = reader.readU8()
                                // Block terminator
                                if (reader.hasRemaining(1)) reader.readU8()
                            } else {
                                reader.skip(blockSize)
                                skipSubBlocks(reader)
                            }
                        } else {
                            skipSubBlocks(reader)
                        }
                    }

                    0x2C -> { // Image Descriptor
                        if (!reader.hasRemaining(9)) break
                        val ix = reader.readU16LE()
                        val iy = reader.readU16LE()
                        val iw = reader.readU16LE()
                        val ih = reader.readU16LE()
                        val imgPacked = reader.readU8()

                        val hasLct = (imgPacked and 0x80) != 0
                        val interlaced = (imgPacked and 0x40) != 0
                        val activeColorTable = if (hasLct) {
                            readColorTable(reader, 1 shl ((imgPacked and 0x07) + 1))
                        } else {
                            globalColorTable
                        }

                        if (!reader.hasRemaining(1)) break
                        val minCodeSize = reader.readU8()
                        val compressed = readSubBlocks(reader)

                        if (disposalMethod == 3) {
                            previousCanvasPixels = canvasPixels.copyOf()
                        }

                        val decodedIndices = decodeLzw(compressed, minCodeSize, iw * ih)
                        applyFrameToCanvas(
                            canvas = canvasPixels,
                            canvasWidth = logicalWidth,
                            canvasHeight = logicalHeight,
                            indices = decodedIndices,
                            ix = ix,
                            iy = iy,
                            iw = iw,
                            ih = ih,
                            interlaced = interlaced,
                            colorTable = activeColorTable,
                            hasTransparency = hasTransparency,
                            transparentIndex = transparentIndex
                        )

                        fullFrameBitmap.setPixels(
                            canvasPixels,
                            0,
                            logicalWidth,
                            0,
                            0,
                            logicalWidth,
                            logicalHeight
                        )

                        val outBitmap = Bitmap.createBitmap(
                            outputDimensionPx,
                            outputDimensionPx,
                            Bitmap.Config.ARGB_8888
                        )
                        val outCanvas = Canvas(outBitmap)
                        outCanvas.drawColor(backgroundColorArgb)
                        outCanvas.drawBitmap(fullFrameBitmap, srcRect, dstRect, paint)

                        results.add(DecodedGifFrame(bitmap = outBitmap, delayMs = delayMs))

                        // Handle disposal for next frame
                        when (disposalMethod) {
                            2 -> { // Restore to background (transparent)
                                for (row in iy until min(iy + ih, logicalHeight)) {
                                    val rowStart = row * logicalWidth
                                    for (col in ix until min(ix + iw, logicalWidth)) {
                                        canvasPixels[rowStart + col] = Color.TRANSPARENT
                                    }
                                }
                            }
                            3 -> { // Restore to previous
                                previousCanvasPixels?.let { prev ->
                                    prev.copyInto(canvasPixels)
                                }
                            }
                        }

                        // Reset GCE state for next frame
                        disposalMethod = 0
                        hasTransparency = false
                        transparentIndex = -1
                        delayMs = DEFAULT_DELAY_MS
                    }

                    0x3B -> break // Trailer
                    else -> break
                }
            }
        } finally {
            fullFrameBitmap.recycle()
        }

        return results
    }

    /**
     * Decodes full uncropped animated GIF frames scaled down to fit within [maxSidePx]
     * for smooth real-time animation while panning the 1:1 square crop in the UI.
     */
    fun decodePreviewFrames(
        file: File,
        maxSidePx: Int = 512
    ): List<DecodedGifFrame> {
        val bytes = file.readBytes()
        val reader = ByteReader(bytes)
        if (!reader.hasRemaining(13)) return emptyList()

        val sig = String(bytes, 0, 6, Charsets.US_ASCII)
        if (sig != "GIF87a" && sig != "GIF89a") return emptyList()
        reader.skip(6)

        val logicalWidth = reader.readU16LE()
        val logicalHeight = reader.readU16LE()
        if (logicalWidth <= 0 || logicalHeight <= 0) return emptyList()

        val lsdPacked = reader.readU8()
        reader.readU8()
        reader.readU8()

        val globalColorTable = if ((lsdPacked and 0x80) != 0) {
            readColorTable(reader, 1 shl ((lsdPacked and 0x07) + 1))
        } else {
            IntArray(256)
        }

        val scale = if (maxOf(logicalWidth, logicalHeight) > maxSidePx) {
            maxSidePx.toFloat() / maxOf(logicalWidth, logicalHeight).toFloat()
        } else {
            1f
        }
        val outW = (logicalWidth * scale).toInt().coerceAtLeast(1)
        val outH = (logicalHeight * scale).toInt().coerceAtLeast(1)

        val canvasPixels = IntArray(logicalWidth * logicalHeight)
        var previousCanvasPixels: IntArray? = null
        val fullFrameBitmap = Bitmap.createBitmap(logicalWidth, logicalHeight, Bitmap.Config.ARGB_8888)
        val srcRect = Rect(0, 0, logicalWidth, logicalHeight)
        val dstRect = Rect(0, 0, outW, outH)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val results = ArrayList<DecodedGifFrame>()

        var disposalMethod = 0
        var hasTransparency = false
        var transparentIndex = -1
        var delayMs = DEFAULT_DELAY_MS

        try {
            while (reader.hasRemaining(1) && results.size < 120) {
                when (reader.readU8()) {
                    0x21 -> {
                        if (!reader.hasRemaining(1)) break
                        val label = reader.readU8()
                        if (label == 0xF9 && reader.hasRemaining(6)) {
                            val blockSize = reader.readU8()
                            if (blockSize == 4) {
                                val gcePacked = reader.readU8()
                                disposalMethod = (gcePacked shr 2) and 0x07
                                hasTransparency = (gcePacked and 0x01) != 0
                                val rawDelayCs = reader.readU16LE()
                                delayMs = if (rawDelayCs <= 1) DEFAULT_DELAY_MS else (rawDelayCs * 10).coerceAtLeast(MIN_DELAY_MS)
                                transparentIndex = reader.readU8()
                                if (reader.hasRemaining(1)) reader.readU8()
                            } else {
                                reader.skip(blockSize)
                                skipSubBlocks(reader)
                            }
                        } else {
                            skipSubBlocks(reader)
                        }
                    }

                    0x2C -> {
                        if (!reader.hasRemaining(9)) break
                        val ix = reader.readU16LE()
                        val iy = reader.readU16LE()
                        val iw = reader.readU16LE()
                        val ih = reader.readU16LE()
                        val imgPacked = reader.readU8()

                        val hasLct = (imgPacked and 0x80) != 0
                        val interlaced = (imgPacked and 0x40) != 0
                        val activeColorTable = if (hasLct) {
                            readColorTable(reader, 1 shl ((imgPacked and 0x07) + 1))
                        } else {
                            globalColorTable
                        }

                        if (!reader.hasRemaining(1)) break
                        val minCodeSize = reader.readU8()
                        val compressed = readSubBlocks(reader)

                        if (disposalMethod == 3) {
                            previousCanvasPixels = canvasPixels.copyOf()
                        }

                        val decodedIndices = decodeLzw(compressed, minCodeSize, iw * ih)
                        applyFrameToCanvas(
                            canvas = canvasPixels,
                            canvasWidth = logicalWidth,
                            canvasHeight = logicalHeight,
                            indices = decodedIndices,
                            ix = ix,
                            iy = iy,
                            iw = iw,
                            ih = ih,
                            interlaced = interlaced,
                            colorTable = activeColorTable,
                            hasTransparency = hasTransparency,
                            transparentIndex = transparentIndex
                        )

                        fullFrameBitmap.setPixels(
                            canvasPixels, 0, logicalWidth, 0, 0, logicalWidth, logicalHeight
                        )

                        val frameBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                        val c = Canvas(frameBmp)
                        c.drawBitmap(fullFrameBitmap, srcRect, dstRect, paint)
                        results.add(DecodedGifFrame(bitmap = frameBmp, delayMs = delayMs))

                        when (disposalMethod) {
                            2 -> {
                                for (row in iy until min(iy + ih, logicalHeight)) {
                                    val rowStart = row * logicalWidth
                                    for (col in ix until min(ix + iw, logicalWidth)) {
                                        canvasPixels[rowStart + col] = Color.TRANSPARENT
                                    }
                                }
                            }
                            3 -> previousCanvasPixels?.copyInto(canvasPixels)
                        }

                        disposalMethod = 0
                        hasTransparency = false
                        transparentIndex = -1
                        delayMs = DEFAULT_DELAY_MS
                    }

                    0x3B -> break
                    else -> break
                }
            }
        } finally {
            fullFrameBitmap.recycle()
        }

        return results
    }

    private fun readColorTable(reader: ByteReader, colorCount: Int): IntArray {
        val table = IntArray(colorCount)
        for (i in 0 until colorCount) {
            if (!reader.hasRemaining(3)) break
            val r = reader.readU8()
            val g = reader.readU8()
            val b = reader.readU8()
            table[i] = Color.rgb(r, g, b)
        }
        return table
    }

    private fun skipSubBlocks(reader: ByteReader) {
        while (reader.hasRemaining(1)) {
            val len = reader.readU8()
            if (len == 0) break
            reader.skip(len)
        }
    }

    private fun readSubBlocks(reader: ByteReader): ByteArray {
        val chunks = ArrayList<ByteArray>()
        var total = 0
        while (reader.hasRemaining(1)) {
            val len = reader.readU8()
            if (len == 0) break
            val chunk = reader.readBytes(len)
            chunks.add(chunk)
            total += chunk.size
        }
        val combined = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(combined, offset)
            offset += chunk.size
        }
        return combined
    }

    private fun decodeLzw(data: ByteArray, minCodeSize: Int, pixelCount: Int): ByteArray {
        val output = ByteArray(pixelCount)
        if (minCodeSize < 2 || minCodeSize > 11 || pixelCount <= 0) return output

        val maxStack = 4096
        val prefix = IntArray(maxStack)
        val suffix = ByteArray(maxStack)
        val pixelStack = ByteArray(maxStack + 1)

        val clearCode = 1 shl minCodeSize
        val endOfInfo = clearCode + 1
        var available = clearCode + 2
        var oldCode = -1
        var codeSize = minCodeSize + 1
        var codeMask = (1 shl codeSize) - 1

        for (code in 0 until clearCode) {
            prefix[code] = 0
            suffix[code] = code.toByte()
        }

        var bitBuffer = 0
        var bitCount = 0
        var bytePos = 0
        var first = 0
        var top = 0
        var outIndex = 0

        while (outIndex < pixelCount) {
            if (top == 0) {
                while (bitCount < codeSize) {
                    if (bytePos >= data.size) return output
                    bitBuffer = bitBuffer or ((data[bytePos++].toInt() and 0xFF) shl bitCount)
                    bitCount += 8
                }
                var code = bitBuffer and codeMask
                bitBuffer = bitBuffer ushr codeSize
                bitCount -= codeSize

                if (code == clearCode) {
                    codeSize = minCodeSize + 1
                    codeMask = (1 shl codeSize) - 1
                    available = clearCode + 2
                    oldCode = -1
                    continue
                }
                if (code == endOfInfo) break
                if (oldCode == -1) {
                    if (code < maxStack) {
                        pixelStack[top++] = suffix[code]
                        oldCode = code
                        first = code
                    }
                    continue
                }

                val inCode = code
                if (code >= available) {
                    pixelStack[top++] = first.toByte()
                    code = oldCode
                }
                while (code >= clearCode && code < maxStack && top < maxStack) {
                    pixelStack[top++] = suffix[code]
                    code = prefix[code]
                }
                if (code >= maxStack) break
                first = suffix[code].toInt() and 0xFF
                if (top < maxStack) {
                    pixelStack[top++] = first.toByte()
                }

                if (available < maxStack) {
                    prefix[available] = oldCode
                    suffix[available] = first.toByte()
                    available++
                    if ((available and codeMask) == 0 && available < maxStack) {
                        codeSize++
                        codeMask += available
                    }
                }
                oldCode = inCode
            }

            if (top > 0) {
                top--
                output[outIndex++] = pixelStack[top]
            } else {
                break
            }
        }

        return output
    }

    private fun applyFrameToCanvas(
        canvas: IntArray,
        canvasWidth: Int,
        canvasHeight: Int,
        indices: ByteArray,
        ix: Int,
        iy: Int,
        iw: Int,
        ih: Int,
        interlaced: Boolean,
        colorTable: IntArray,
        hasTransparency: Boolean,
        transparentIndex: Int
    ) {
        var pass = 1
        var inc = 8
        var iline = 0

        for (y in 0 until ih) {
            var targetRow = y
            if (interlaced) {
                if (iline >= ih) {
                    pass++
                    when (pass) {
                        2 -> { iline = 4; inc = 8 }
                        3 -> { iline = 2; inc = 4 }
                        4 -> { iline = 1; inc = 2 }
                    }
                }
                targetRow = iline
                iline += inc
            }
            val destY = iy + targetRow
            if (destY !in 0 until canvasHeight) continue
            val canvasRowOffset = destY * canvasWidth
            val srcRowOffset = y * iw

            for (x in 0 until iw) {
                val destX = ix + x
                if (destX !in 0 until canvasWidth) continue
                val srcIdx = srcRowOffset + x
                if (srcIdx >= indices.size) continue
                val colorIdx = indices[srcIdx].toInt() and 0xFF
                if (hasTransparency && colorIdx == transparentIndex) continue
                if (colorIdx < colorTable.size) {
                    canvas[canvasRowOffset + destX] = colorTable[colorIdx]
                }
            }
        }
    }

    private class ByteReader(private val data: ByteArray) {
        private var pos = 0

        fun hasRemaining(count: Int): Boolean = pos + count <= data.size

        fun skip(count: Int) {
            pos = (pos + count).coerceAtMost(data.size)
        }

        fun readU8(): Int {
            if (pos >= data.size) return 0
            return data[pos++].toInt() and 0xFF
        }

        fun readU16LE(): Int {
            val lo = readU8()
            val hi = readU8()
            return lo or (hi shl 8)
        }

        fun readBytes(count: Int): ByteArray {
            val actual = count.coerceAtMost(data.size - pos).coerceAtLeast(0)
            val result = data.copyOfRange(pos, pos + actual)
            pos += actual
            return result
        }
    }
}
