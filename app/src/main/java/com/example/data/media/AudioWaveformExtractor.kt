package com.example.data.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.domain.model.AudioAsset
import com.example.domain.model.MediaValidationConstants
import com.example.domain.model.ValidationResult
import com.example.domain.validation.MediaValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteOrder
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class ResampledPcmAudio(
    val samples: ShortArray, // Interleaved stereo (L, R, L, R...) at 48 kHz
    val sampleRate: Int = 48_000,
    val channelCount: Int = 2
)

class AudioWaveformExtractor(private val context: Context) {

    private val workspaceDir: File
        get() = File(context.cacheDir, "workspace_media").apply { mkdirs() }

    suspend fun importLocalAudio(uri: Uri): Result<AudioAsset> = withContext(Dispatchers.IO) {
        try {
            val mimeType = context.contentResolver.getType(uri)?.lowercase(Locale.ROOT)
            val displayName = resolveDisplayName(uri) ?: "sound_clip.mp3"
            val ext = inferAudioExtension(mimeType, displayName)
            val targetFile = File(workspaceDir, "audio_${System.currentTimeMillis()}.$ext")

            val copiedBytes = copyUriWithLimit(
                uri = uri,
                destFile = targetFile,
                maxBytes = MediaValidationConstants.MAX_AUDIO_SIZE_BYTES
            )

            val asset = inspectLocalAudioFile(
                file = targetFile,
                displayName = displayName,
                mimeTypeHint = mimeType,
                sizeBytes = copiedBytes,
                sourceLabel = "Local file"
            )
            Result.success(asset)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun inspectLocalAudioFile(
        file: File,
        displayName: String = file.name,
        mimeTypeHint: String? = null,
        sizeBytes: Long = file.length(),
        sourceLabel: String = "Local file"
    ): AudioAsset {
        val durationMs = extractDurationMs(file)
        val mime = mimeTypeHint ?: inferMimeFromExtension(file.extension)
        val validation = MediaValidator.validateAudioMetadata(
            sizeBytes = sizeBytes,
            durationMs = durationMs,
            fileName = displayName,
            mimeType = mime
        )
        if (validation is ValidationResult.Invalid) {
            file.delete()
            throw IllegalArgumentException(validation.reason)
        }

        return AudioAsset(
            localFilePath = file.absolutePath,
            displayName = displayName,
            mimeType = mime,
            durationMs = durationMs,
            sizeBytes = sizeBytes,
            sourceLabel = sourceLabel
        )
    }

    /**
     * Decodes the audio track to 16-bit PCM using MediaExtractor + MediaCodec and downsamples
     * into [peakCount] (default 1024) normalized [0f..1f] amplitude peaks.
     */
    suspend fun extractWaveformPeaks(
        audioFile: File,
        peakCount: Int = MediaValidationConstants.WAVEFORM_PEAK_COUNT
    ): List<Float> = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(audioFile.absolutePath)
            val trackIndex = selectAudioTrack(extractor)
                ?: throw IOException("No audio track found in file.")
            extractor.selectTrack(trackIndex)

            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("Audio track missing MIME type.")
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                extractDurationMs(audioFile) * 1000L
            }.coerceAtLeast(1_000L)

            var sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channelCount = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            val estimatedTotalFrames = max(1L, (durationUs * sampleRate) / 1_000_000L)
            val buckets = FloatArray(peakCount)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var processedFrames = 0L

            while (!outputDone) {
                coroutineContext.ensureActive()

                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000L)
                    if (inIndex >= 0) {
                        val inBuffer = codec.getInputBuffer(inIndex) ?: continue
                        val sampleSize = extractor.readSampleData(inBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(
                                inIndex, 0, sampleSize, extractor.sampleTime, 0
                            )
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuffer.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val sampleCount = shortBuf.remaining()
                            val frameCount = sampleCount / channelCount

                            val ptsUs = bufferInfo.presentationTimeUs
                            val baseFrame = if (ptsUs > 0L) {
                                (ptsUs * sampleRate) / 1_000_000L
                            } else {
                                processedFrames
                            }
                            val totalDenom = max(estimatedTotalFrames, baseFrame + frameCount).toDouble()

                            // Stride slightly if needed for very dense chunks while preserving peaks
                            for (f in 0 until frameCount) {
                                var framePeak = 0
                                val offset = f * channelCount
                                for (c in 0 until channelCount) {
                                    val v = abs(shortBuf.get(offset + c).toInt())
                                    if (v > framePeak) framePeak = v
                                }
                                val bucketIdx = (((baseFrame + f).toDouble() / totalDenom) * peakCount)
                                    .toInt()
                                    .coerceIn(0, peakCount - 1)
                                val norm = (framePeak / 32768f).coerceIn(0f, 1f)
                                if (norm > buckets[bucketIdx]) {
                                    buckets[bucketIdx] = norm
                                }
                            }
                            processedFrames += frameCount
                        }

                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            // Normalize peaks gently so quiet tracks still remain clearly visible
            val maxPeak = buckets.maxOrNull() ?: 0f
            if (maxPeak > 0.01f) {
                val gain = (1f / maxPeak).coerceAtMost(4f)
                for (i in buckets.indices) {
                    buckets[i] = (buckets[i] * gain).coerceIn(0.03f, 1f)
                }
            } else {
                buckets.fill(0.08f)
            }

            buckets.toList()
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Decodes only the trimmed `[startMs, endMs]` audio segment to 16-bit PCM and linearly resamples
     * it to 48 kHz stereo (2 channels) for universal WhatsApp/Android AAC-LC encoding compatibility.
     */
    suspend fun decodeTrimmedSegmentTo48kStereoPcm(
        audioFile: File,
        startMs: Long,
        endMs: Long,
        targetSampleRate: Int = 48_000
    ): ResampledPcmAudio = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(audioFile.absolutePath)
            val trackIndex = selectAudioTrack(extractor)
                ?: throw IOException("No audio track found in file.")
            extractor.selectTrack(trackIndex)

            val inputFormat = extractor.getTrackFormat(trackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IOException("Audio track missing MIME type.")
            var srcSampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)

            val startUs = (startMs * 1000L).coerceAtLeast(0L)
            val endUs = (endMs * 1000L).coerceAtLeast(startUs + 100_000L)

            // Seek slightly before startUs to ensure decoder warms up cleanly
            val seekUs = (startUs - 200_000L).coerceAtLeast(0L)
            extractor.seekTo(seekUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false

            val leftChannel = FloatArrayBuilder()
            val rightChannel = FloatArrayBuilder()

            while (!outputDone) {
                coroutineContext.ensureActive()

                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(10_000L)
                    if (inIndex >= 0) {
                        val inBuffer = codec.getInputBuffer(inIndex) ?: continue
                        val sampleSize = extractor.readSampleData(inBuffer, 0)
                        val sampleTimeUs = extractor.sampleTime
                        if (sampleSize < 0 || sampleTimeUs > endUs + 250_000L) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIndex, 0, sampleSize, sampleTimeUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        if (outBuffer != null && bufferInfo.size > 0) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            val shortBuf = outBuffer.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val frameCount = totalShorts / srcChannels

                            val chunkStartUs = bufferInfo.presentationTimeUs
                            val usPerFrame = 1_000_000.0 / srcSampleRate.toDouble()

                            for (f in 0 until frameCount) {
                                val frameUs = chunkStartUs + (f * usPerFrame).toLong()
                                if (frameUs < startUs) continue
                                if (frameUs >= endUs) break

                                val base = f * srcChannels
                                val l = shortBuf.get(base).toFloat()
                                val r = if (srcChannels >= 2) shortBuf.get(base + 1).toFloat() else l
                                leftChannel.add(l)
                                rightChannel.add(r)
                            }
                        }

                        val pastEnd = bufferInfo.presentationTimeUs >= endUs
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0 || pastEnd) {
                            outputDone = true
                        }
                    }
                }
            }

            val srcFrames = leftChannel.size
            val expectedDurationSec = (endMs - startMs).coerceAtLeast(100L) / 1000.0
            val targetFrames = max(1, ceil(expectedDurationSec * targetSampleRate).toInt())
            val outputInterleaved = ShortArray(targetFrames * 2)

            if (srcFrames > 0) {
                val leftArr = leftChannel.toArray()
                val rightArr = rightChannel.toArray()
                val ratio = srcSampleRate.toDouble() / targetSampleRate.toDouble()

                for (i in 0 until targetFrames) {
                    val srcPos = i * ratio
                    val idx0 = floor(srcPos).toInt()
                    if (idx0 >= srcFrames) break
                    val idx1 = min(idx0 + 1, srcFrames - 1)
                    val frac = (srcPos - idx0).toFloat()

                    val sampleL = leftArr[idx0] + (leftArr[idx1] - leftArr[idx0]) * frac
                    val sampleR = rightArr[idx0] + (rightArr[idx1] - rightArr[idx0]) * frac

                    outputInterleaved[i * 2] = sampleL.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                    outputInterleaved[i * 2 + 1] = sampleR.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                }
            }

            ResampledPcmAudio(
                samples = outputInterleaved,
                sampleRate = targetSampleRate,
                channelCount = 2
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun selectAudioTrack(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun extractDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val raw = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val parsed = raw?.toLongOrNull()
            if (parsed != null && parsed > 0L) return parsed
        } catch (_: Exception) {
            // Fall through to MediaExtractor
        } finally {
            runCatching { retriever.release() }
        }

        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val idx = selectAudioTrack(extractor) ?: return 0L
            val format = extractor.getTrackFormat(idx)
            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION) / 1000L
            } else {
                0L
            }
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { extractor.release() }
        }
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
                            "Audio exceeds the ${maxBytes / (1024 * 1024)} MB maximum size limit."
                        )
                    }
                    output.write(buffer, 0, read)
                }
            }
        } ?: throw IOException("Unable to open selected audio file.")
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

    private fun inferAudioExtension(mimeType: String?, displayName: String): String {
        val ext = displayName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (ext in MediaValidationConstants.SUPPORTED_AUDIO_EXTENSIONS) return ext
        return when (mimeType) {
            "audio/mpeg", "audio/mp3" -> "mp3"
            "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
            "audio/mp4", "audio/x-m4a", "audio/m4a" -> "m4a"
            "audio/ogg", "application/ogg" -> "ogg"
            "audio/aac", "audio/aacp" -> "aac"
            else -> "mp3"
        }
    }

    private fun inferMimeFromExtension(ext: String): String {
        return when (ext.lowercase(Locale.ROOT)) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a" -> "audio/mp4"
            "ogg" -> "audio/ogg"
            "aac" -> "audio/aac"
            else -> "audio/mpeg"
        }
    }

    private class FloatArrayBuilder(initialCapacity: Int = 65536) {
        private var data = FloatArray(initialCapacity)
        var size: Int = 0
            private set

        fun add(value: Float) {
            if (size >= data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }
}
