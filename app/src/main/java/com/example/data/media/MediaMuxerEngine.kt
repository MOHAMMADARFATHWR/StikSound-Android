package com.example.data.media

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.example.domain.model.AudioAsset
import com.example.domain.model.AudioTrimConfig
import com.example.domain.model.CropConfig
import com.example.domain.model.ImageAsset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class RenderProgress(
    val fraction: Float,
    val stageLabel: String
)

private data class EncodedSample(
    val data: ByteArray,
    val presentationTimeUs: Long,
    val flags: Int
)

private data class EncodedTrackOutput(
    val format: MediaFormat,
    val samples: List<EncodedSample>
)

/**
 * 100% on-device MediaCodec + MediaMuxer rendering engine.
 * Combines a square-cropped static image or looping animated GIF (encoded as H.264 video/avc)
 * with a trimmed 48 kHz AAC audio segment into a WhatsApp-ready MP4 container.
 */
class MediaMuxerEngine(
    private val imageInspector: ImageInspector,
    private val audioWaveformExtractor: AudioWaveformExtractor
) {

    companion object {
        private const val VIDEO_MIME = MediaFormat.MIMETYPE_VIDEO_AVC // video/avc
        private const val AUDIO_MIME = MediaFormat.MIMETYPE_AUDIO_AAC // audio/mp4a-latm
        private const val VIDEO_FPS = 30
        private const val VIDEO_IFRAME_INTERVAL_SEC = 1
        private const val TARGET_AUDIO_SAMPLE_RATE = 48_000
        private const val TARGET_AUDIO_CHANNELS = 2
        private const val TARGET_AUDIO_BITRATE = 128_000
        private const val DEQUEUE_TIMEOUT_US = 10_000L
    }

    suspend fun renderSoundStickerMp4(
        imageAsset: ImageAsset,
        cropConfig: CropConfig,
        backgroundColorArgb: Int,
        audioAsset: AudioAsset,
        trimConfig: AudioTrimConfig,
        outputMp4File: File,
        onProgress: (RenderProgress) -> Unit
    ): File = withContext(Dispatchers.Default) {
        val durationMs = trimConfig.durationMs.coerceAtLeast(100L)
        val outputSizePx = imageAsset.outputDimensionPx // Even, <= 512px
        val imageFile = File(imageAsset.localFilePath)
        val audioFile = File(audioAsset.localFilePath)

        if (!imageFile.exists()) throw IOException("Source image file is missing.")
        if (!audioFile.exists()) throw IOException("Source audio file is missing.")

        onProgress(RenderProgress(0.05f, "Preparing visual frames…"))

        val videoTrack = encodeVideoTrack(
            imageAsset = imageAsset,
            imageFile = imageFile,
            cropConfig = cropConfig,
            outputSizePx = outputSizePx,
            backgroundColorArgb = backgroundColorArgb,
            durationMs = durationMs
        ) { frac ->
            onProgress(RenderProgress(0.08f + frac * 0.48f, "Encoding H.264 video ($outputSizePx×$outputSizePx)…"))
        }

        coroutineContext.ensureActive()
        onProgress(RenderProgress(0.58f, "Resampling audio to 48 kHz…"))

        val resampledPcm = audioWaveformExtractor.decodeTrimmedSegmentTo48kStereoPcm(
            audioFile = audioFile,
            startMs = trimConfig.startMs,
            endMs = trimConfig.endMs,
            targetSampleRate = TARGET_AUDIO_SAMPLE_RATE
        )

        coroutineContext.ensureActive()
        val audioTrack = encodeAudioTrackToAac(
            pcm = resampledPcm
        ) { frac ->
            onProgress(RenderProgress(0.66f + frac * 0.24f, "Encoding 48 kHz AAC audio…"))
        }

        coroutineContext.ensureActive()
        onProgress(RenderProgress(0.92f, "Muxing MP4 container…"))

        muxTracksToMp4(
            videoTrack = videoTrack,
            audioTrack = audioTrack,
            outputMp4File = outputMp4File
        )

        onProgress(RenderProgress(0.98f, "Finalizing sticker MP4…"))
        outputMp4File
    }

    private suspend fun encodeVideoTrack(
        imageAsset: ImageAsset,
        imageFile: File,
        cropConfig: CropConfig,
        outputSizePx: Int,
        backgroundColorArgb: Int,
        durationMs: Long,
        onVideoProgress: (Float) -> Unit
    ): EncodedTrackOutput {
        val gifFrames: List<DecodedGifFrame> = if (imageAsset.isAnimatedGif) {
            GifFrameDecoder.decodeCroppedFrames(
                file = imageFile,
                cropConfig = cropConfig,
                outputDimensionPx = outputSizePx,
                backgroundColorArgb = backgroundColorArgb
            )
        } else {
            emptyList()
        }

        val staticBitmap: Bitmap? = if (gifFrames.isEmpty()) {
            imageInspector.renderCroppedStaticBitmap(
                file = imageFile,
                cropConfig = cropConfig,
                outputDimensionPx = outputSizePx,
                backgroundColorArgb = backgroundColorArgb
            )
        } else {
            null
        }

        val totalVideoFrames = max(2, ceil((durationMs / 1000.0) * VIDEO_FPS).toInt())
        val frameDurationUs = 1_000_000L / VIDEO_FPS
        val bitrate = computeVideoBitrate(outputSizePx)

        val videoFormat = MediaFormat.createVideoFormat(VIDEO_MIME, outputSizePx, outputSizePx).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, VIDEO_FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, VIDEO_IFRAME_INTERVAL_SEC)
        }

        val encoder = MediaCodec.createEncoderByType(VIDEO_MIME)
        var eglRenderer: EglVideoSurfaceRenderer? = null
        val encodedSamples = ArrayList<EncodedSample>(totalVideoFrames)
        var outputFormat: MediaFormat? = null

        try {
            encoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val surface = encoder.createInputSurface()
            encoder.start()

            eglRenderer = EglVideoSurfaceRenderer(surface, outputSizePx, outputSizePx)
            val bufferInfo = MediaCodec.BufferInfo()

            if (gifFrames.isEmpty() && staticBitmap != null) {
                // Upload static sticker texture once and present across all frame timestamps
                eglRenderer.uploadBitmap(staticBitmap)
                for (frameIdx in 0 until totalVideoFrames) {
                    coroutineContext.ensureActive()
                    val ptsUs = frameIdx * frameDurationUs
                    eglRenderer.drawCurrentTextureAtTimestampUs(ptsUs)
                    outputFormat = drainEncoder(encoder, bufferInfo, encodedSamples, outputFormat, endOfStream = false)
                    onVideoProgress((frameIdx + 1).toFloat() / totalVideoFrames.toFloat())
                }
            } else {
                // Loop animated GIF frames seamlessly matching their real frame delays
                val totalGifCycleMs = gifFrames.sumOf { it.delayMs.toLong() }.coerceAtLeast(100L)
                var lastUploadedIndex = -1
                for (frameIdx in 0 until totalVideoFrames) {
                    coroutineContext.ensureActive()
                    val ptsUs = frameIdx * frameDurationUs
                    val elapsedMs = (ptsUs / 1000L) % totalGifCycleMs
                    val gifIdx = resolveGifFrameIndex(gifFrames, elapsedMs)
                    if (gifIdx != lastUploadedIndex) {
                        eglRenderer.uploadBitmap(gifFrames[gifIdx].bitmap)
                        lastUploadedIndex = gifIdx
                    }
                    eglRenderer.drawCurrentTextureAtTimestampUs(ptsUs)
                    outputFormat = drainEncoder(encoder, bufferInfo, encodedSamples, outputFormat, endOfStream = false)
                    onVideoProgress((frameIdx + 1).toFloat() / totalVideoFrames.toFloat())
                }
            }

            encoder.signalEndOfInputStream()
            outputFormat = drainEncoder(encoder, bufferInfo, encodedSamples, outputFormat, endOfStream = true)

            val finalFormat = outputFormat
                ?: throw IOException("H.264 encoder failed to emit output MediaFormat.")
            return EncodedTrackOutput(format = finalFormat, samples = encodedSamples)
        } finally {
            runCatching { eglRenderer?.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            staticBitmap?.recycle()
            gifFrames.forEach { it.bitmap.recycle() }
        }
    }

    private suspend fun encodeAudioTrackToAac(
        pcm: ResampledPcmAudio,
        onAudioProgress: (Float) -> Unit
    ): EncodedTrackOutput {
        val format = MediaFormat.createAudioFormat(
            AUDIO_MIME,
            pcm.sampleRate,
            pcm.channelCount
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, TARGET_AUDIO_BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }

        val encoder = MediaCodec.createEncoderByType(AUDIO_MIME)
        val encodedSamples = ArrayList<EncodedSample>()
        var outputFormat: MediaFormat? = null

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            val bufferInfo = MediaCodec.BufferInfo()
            val pcmBytes = ByteBuffer.allocate(pcm.samples.size * 2)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    asShortBuffer().put(pcm.samples)
                }
                .array()

            val bytesPerFrame = pcm.channelCount * 2 // 16-bit PCM = 2 bytes per sample
            var inputOffset = 0
            var totalFramesFed = 0L
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                coroutineContext.ensureActive()

                if (!inputDone) {
                    val inIndex = encoder.dequeueInputBuffer(DEQUEUE_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuffer = encoder.getInputBuffer(inIndex) ?: continue
                        inBuffer.clear()
                        if (inputOffset >= pcmBytes.size) {
                            val eosPtsUs = (totalFramesFed * 1_000_000L) / pcm.sampleRate
                            encoder.queueInputBuffer(
                                inIndex, 0, 0, eosPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val chunkSize = min(inBuffer.remaining(), pcmBytes.size - inputOffset)
                            // Align chunk to full stereo PCM frames
                            val alignedSize = chunkSize - (chunkSize % bytesPerFrame)
                            if (alignedSize <= 0) {
                                val eosPtsUs = (totalFramesFed * 1_000_000L) / pcm.sampleRate
                                encoder.queueInputBuffer(
                                    inIndex, 0, 0, eosPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                inBuffer.put(pcmBytes, inputOffset, alignedSize)
                                val ptsUs = (totalFramesFed * 1_000_000L) / pcm.sampleRate
                                encoder.queueInputBuffer(inIndex, 0, alignedSize, ptsUs, 0)
                                inputOffset += alignedSize
                                totalFramesFed += alignedSize / bytesPerFrame
                                if (pcmBytes.isNotEmpty()) {
                                    onAudioProgress(inputOffset.toFloat() / pcmBytes.size.toFloat())
                                }
                            }
                        }
                    }
                }

                val outIndex = encoder.dequeueOutputBuffer(bufferInfo, DEQUEUE_TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        outputFormat = encoder.outputFormat
                    }
                    outIndex >= 0 -> {
                        val outBuf = encoder.getOutputBuffer(outIndex)
                        val isCodecConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                        if (outBuf != null && bufferInfo.size > 0 && !isCodecConfig) {
                            val bytes = ByteArray(bufferInfo.size)
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            outBuf.get(bytes)
                            encodedSamples.add(
                                EncodedSample(
                                    data = bytes,
                                    presentationTimeUs = bufferInfo.presentationTimeUs,
                                    flags = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                                )
                            )
                        }
                        encoder.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            val finalFormat = outputFormat
                ?: throw IOException("AAC audio encoder failed to emit output MediaFormat.")
            return EncodedTrackOutput(format = finalFormat, samples = encodedSamples)
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
        }
    }

    private fun drainEncoder(
        encoder: MediaCodec,
        bufferInfo: MediaCodec.BufferInfo,
        outSamples: MutableList<EncodedSample>,
        currentFormat: MediaFormat?,
        endOfStream: Boolean
    ): MediaFormat? {
        var resolvedFormat = currentFormat
        while (true) {
            val outIndex = encoder.dequeueOutputBuffer(
                bufferInfo,
                if (endOfStream) DEQUEUE_TIMEOUT_US else 0L
            )
            when {
                outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!endOfStream) break
                }
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    resolvedFormat = encoder.outputFormat
                }
                outIndex >= 0 -> {
                    val outBuf = encoder.getOutputBuffer(outIndex)
                    val isCodecConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (outBuf != null && bufferInfo.size > 0 && !isCodecConfig) {
                        val bytes = ByteArray(bufferInfo.size)
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        outBuf.get(bytes)
                        outSamples.add(
                            EncodedSample(
                                data = bytes,
                                presentationTimeUs = bufferInfo.presentationTimeUs,
                                flags = bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM.inv()
                            )
                        )
                    }
                    encoder.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        break
                    }
                }
            }
        }
        return resolvedFormat
    }

    private fun muxTracksToMp4(
        videoTrack: EncodedTrackOutput,
        audioTrack: EncodedTrackOutput,
        outputMp4File: File
    ) {
        outputMp4File.parentFile?.mkdirs()
        if (outputMp4File.exists()) outputMp4File.delete()

        val muxer = MediaMuxer(outputMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        try {
            val videoTrackIdx = muxer.addTrack(videoTrack.format)
            val audioTrackIdx = muxer.addTrack(audioTrack.format)
            muxer.start()
            muxerStarted = true

            val writeInfo = MediaCodec.BufferInfo()
            var lastVideoPts = -1L
            for (sample in videoTrack.samples) {
                val safePts = if (sample.presentationTimeUs <= lastVideoPts) {
                    lastVideoPts + 1L
                } else {
                    sample.presentationTimeUs
                }
                lastVideoPts = safePts
                writeInfo.offset = 0
                writeInfo.size = sample.data.size
                writeInfo.presentationTimeUs = safePts
                writeInfo.flags = sample.flags
                muxer.writeSampleData(videoTrackIdx, ByteBuffer.wrap(sample.data), writeInfo)
            }

            var lastAudioPts = -1L
            for (sample in audioTrack.samples) {
                val safePts = if (sample.presentationTimeUs <= lastAudioPts) {
                    lastAudioPts + 1L
                } else {
                    sample.presentationTimeUs
                }
                lastAudioPts = safePts
                writeInfo.offset = 0
                writeInfo.size = sample.data.size
                writeInfo.presentationTimeUs = safePts
                writeInfo.flags = sample.flags
                muxer.writeSampleData(audioTrackIdx, ByteBuffer.wrap(sample.data), writeInfo)
            }
        } finally {
            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            runCatching { muxer.release() }
        }
    }

    private fun resolveGifFrameIndex(frames: List<DecodedGifFrame>, elapsedMs: Long): Int {
        var acc = 0L
        for (i in frames.indices) {
            acc += frames[i].delayMs.toLong()
            if (elapsedMs < acc) return i
        }
        return frames.lastIndex
    }

    private fun computeVideoBitrate(dimensionPx: Int): Int {
        // Scale bitrate sensibly with resolution while keeping sticker MP4 crisp & compact
        return when {
            dimensionPx >= 480 -> 1_600_000
            dimensionPx >= 320 -> 1_100_000
            else -> 700_000
        }
    }
}
