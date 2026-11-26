package com.example.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.media.AudioWaveformExtractor
import com.example.data.media.DecodedGifFrame
import com.example.data.media.GifFrameDecoder
import com.example.data.media.ImageInspector
import com.example.data.media.MediaMuxerEngine
import com.example.data.network.MyInstantsRepository
import com.example.data.storage.GalleryExporter
import com.example.data.storage.ProjectBundleManager
import com.example.domain.model.AudioAsset
import com.example.domain.model.AudioTrimConfig
import com.example.domain.model.BackgroundColorOption
import com.example.domain.model.CropConfig
import com.example.domain.model.DurationPreset
import com.example.domain.model.ExportActionMode
import com.example.domain.model.ExportSignature
import com.example.domain.model.ExportState
import com.example.domain.model.ImageAsset
import com.example.domain.model.ProjectState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.min

data class VisualPreviewData(
    val staticBitmap: Bitmap? = null,
    val gifFrames: List<DecodedGifFrame> = emptyList()
)

class EditorViewModel(application: Application) : AndroidViewModel(application) {

    private val imageInspector = ImageInspector(application)
    private val audioWaveformExtractor = AudioWaveformExtractor(application)
    private val mediaMuxerEngine = MediaMuxerEngine(imageInspector, audioWaveformExtractor)
    private val myInstantsRepository = MyInstantsRepository(application, audioWaveformExtractor)
    private val galleryExporter = GalleryExporter(application)
    private val projectBundleManager = ProjectBundleManager(
        context = application,
        imageInspector = imageInspector,
        audioWaveformExtractor = audioWaveformExtractor
    )

    private val _uiState = MutableStateFlow(ProjectState())
    val uiState: StateFlow<ProjectState> = _uiState.asStateFlow()

    private val _visualPreview = MutableStateFlow(VisualPreviewData())
    val visualPreview: StateFlow<VisualPreviewData> = _visualPreview.asStateFlow()

    private val _directShareEvents = MutableSharedFlow<ExportState.Success>(extraBufferCapacity = 1)
    val directShareEvents: SharedFlow<ExportState.Success> = _directShareEvents.asSharedFlow()

    private var lastExportSignature: ExportSignature? = null
    private var lastExportResult: ExportState.Success? = null

    private var mediaPlayer: MediaPlayer? = null
    private var previewPollJob: Job? = null
    private var waveformJob: Job? = null
    private var exportJob: Job? = null

    fun onImagePicked(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingImage = true, errorMessage = null) }
            val result = imageInspector.importAndValidateImage(uri)
            result.fold(
                onSuccess = { asset ->
                    loadPreviewForImageAsset(asset)
                    _uiState.update {
                        it.copy(
                            imageAsset = asset,
                            cropConfig = CropConfig.Centered,
                            isLoadingImage = false,
                            statusMessage = if (asset.isAnimatedGif) {
                                "Loaded animated GIF (${asset.frameCount} frames · ${asset.outputDimensionPx}×${asset.outputDimensionPx}px)"
                            } else {
                                "Loaded image (${asset.outputDimensionPx}×${asset.outputDimensionPx}px output)"
                            }
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoadingImage = false,
                            errorMessage = error.message ?: "Failed to load selected image."
                        )
                    }
                }
            )
        }
    }

    fun onCropOffsetChanged(offsetXFraction: Float, offsetYFraction: Float) {
        _uiState.update { state ->
            state.copy(
                cropConfig = CropConfig(
                    offsetXFraction = offsetXFraction,
                    offsetYFraction = offsetYFraction
                ).clamped()
            )
        }
    }

    fun onResetCrop() {
        _uiState.update { it.copy(cropConfig = CropConfig.Centered) }
    }

    fun onBackgroundColorSelected(option: BackgroundColorOption) {
        _uiState.update { it.copy(backgroundColor = option) }
    }

    fun onAudioPicked(uri: Uri) {
        stopAudioPreview()
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingAudio = true, errorMessage = null) }
            val result = audioWaveformExtractor.importLocalAudio(uri)
            result.fold(
                onSuccess = { asset ->
                    applyLoadedAudioAsset(asset)
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isLoadingAudio = false,
                            errorMessage = error.message ?: "Failed to load selected audio file."
                        )
                    }
                }
            )
        }
    }

    fun onFetchMyInstantsUrl(rawUrl: String, onSuccessCloseDialog: () -> Unit) {
        stopAudioPreview()
        viewModelScope.launch {
            _uiState.update { it.copy(isFetchingMyInstants = true, errorMessage = null) }
            val result = myInstantsRepository.fetchSoundFromUrl(rawUrl)
            result.fold(
                onSuccess = { asset ->
                    _uiState.update { it.copy(isFetchingMyInstants = false) }
                    onSuccessCloseDialog()
                    applyLoadedAudioAsset(asset)
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isFetchingMyInstants = false,
                            errorMessage = error.message ?: "Failed to fetch MyInstants sound."
                        )
                    }
                }
            )
        }
    }

    fun onDurationPresetSelected(preset: DurationPreset) {
        _uiState.update { state ->
            val audio = state.audioAsset
            if (audio == null) {
                state.copy(trimConfig = state.trimConfig.copy(preset = preset))
            } else {
                val start = state.trimConfig.startMs.coerceIn(0L, audio.durationMs)
                val targetEnd = min(audio.durationMs, start + preset.maxDurationMs)
                val adjustedStart = if (targetEnd - start < min(preset.maxDurationMs, audio.durationMs)) {
                    (targetEnd - min(preset.maxDurationMs, audio.durationMs)).coerceAtLeast(0L)
                } else {
                    start
                }
                val newTrim = AudioTrimConfig(
                    startMs = adjustedStart,
                    endMs = targetEnd,
                    preset = preset
                ).normalized(audio.durationMs)
                state.copy(
                    trimConfig = newTrim,
                    previewPlayheadMs = newTrim.startMs
                )
            }
        }
        if (_uiState.value.isPlayingPreview) {
            seekPlayerToTrimStart()
        }
    }

    fun onTrimRangeChanged(newStartMs: Long, newEndMs: Long) {
        _uiState.update { state ->
            val totalMs = state.audioAsset?.durationMs ?: return@update state
            val updated = state.trimConfig.copy(
                startMs = newStartMs,
                endMs = newEndMs
            ).normalized(totalMs)
            val clampedPlayhead = state.previewPlayheadMs.coerceIn(updated.startMs, updated.endMs)
            state.copy(
                trimConfig = updated,
                previewPlayheadMs = clampedPlayhead
            )
        }
        if (_uiState.value.isPlayingPreview) {
            val player = mediaPlayer
            val trim = _uiState.value.trimConfig
            if (player != null) {
                val pos = runCatching { player.currentPosition.toLong() }.getOrDefault(0L)
                if (pos < trim.startMs || pos >= trim.endMs) {
                    runCatching { player.seekTo(trim.startMs.toInt()) }
                }
            }
        }
    }

    fun onToggleAudioPreview() {
        if (_uiState.value.isPlayingPreview) {
            stopAudioPreview()
        } else {
            startAudioPreview()
        }
    }

    private fun startAudioPreview() {
        val state = _uiState.value
        val audio = state.audioAsset ?: return
        val file = File(audio.localFilePath)
        if (!file.exists()) {
            _uiState.update { it.copy(errorMessage = "Audio file is no longer available.") }
            return
        }

        stopAudioPreview()
        try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(file.absolutePath)
                prepare()
                seekTo(state.trimConfig.startMs.toInt())
                start()
            }
            mediaPlayer = player
            _uiState.update {
                it.copy(
                    isPlayingPreview = true,
                    previewPlayheadMs = it.trimConfig.startMs
                )
            }

            previewPollJob = viewModelScope.launch {
                while (isActive) {
                    val activePlayer = mediaPlayer ?: break
                    val currentTrim = _uiState.value.trimConfig
                    val currentPosMs = runCatching { activePlayer.currentPosition.toLong() }
                        .getOrDefault(currentTrim.startMs)
                    val isPlaying = runCatching { activePlayer.isPlaying }.getOrDefault(false)

                    if (!isPlaying || currentPosMs >= currentTrim.endMs) {
                        runCatching {
                            activePlayer.seekTo(currentTrim.startMs.toInt())
                            if (!activePlayer.isPlaying) activePlayer.start()
                        }
                        _uiState.update { it.copy(previewPlayheadMs = currentTrim.startMs) }
                    } else {
                        _uiState.update {
                            it.copy(
                                previewPlayheadMs = currentPosMs.coerceIn(
                                    currentTrim.startMs,
                                    currentTrim.endMs
                                )
                            )
                        }
                    }
                    delay(25L)
                }
            }
        } catch (e: Exception) {
            stopAudioPreview()
            _uiState.update {
                it.copy(errorMessage = "Unable to preview audio: ${e.message}")
            }
        }
    }

    fun stopAudioPreview() {
        previewPollJob?.cancel()
        previewPollJob = null
        mediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
            }
            runCatching { mp.release() }
        }
        mediaPlayer = null
        _uiState.update {
            it.copy(
                isPlayingPreview = false,
                previewPlayheadMs = it.trimConfig.startMs
            )
        }
    }

    private fun seekPlayerToTrimStart() {
        val trim = _uiState.value.trimConfig
        runCatching { mediaPlayer?.seekTo(trim.startMs.toInt()) }
    }

    fun onExportStickerMp4(mode: ExportActionMode = ExportActionMode.SAVE_ONLY) {
        val state = _uiState.value
        val image = state.imageAsset ?: return
        val audio = state.audioAsset ?: return
        if (!state.canExport) return

        val currentSignature = ExportSignature.fromProjectState(state)
        val cached = lastExportResult
        if (mode == ExportActionMode.SAVE_AND_SHARE_WHATSAPP &&
            currentSignature != null &&
            currentSignature == lastExportSignature &&
            cached != null
        ) {
            stopAudioPreview()
            _directShareEvents.tryEmit(cached)
            return
        }

        stopAudioPreview()
        exportJob?.cancel()
        exportJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    exportState = ExportState.Exporting(
                        progress = 0.02f,
                        stageLabel = "Preparing media pipeline…",
                        mode = mode
                    ),
                    errorMessage = null
                )
            }

            val exportsDir = File(getApplication<Application>().cacheDir, "exports").apply { mkdirs() }
            val tempOutput = File(exportsDir, "stiksound_render_${System.currentTimeMillis()}.mp4")

            try {
                mediaMuxerEngine.renderSoundStickerMp4(
                    imageAsset = image,
                    cropConfig = state.cropConfig,
                    backgroundColorArgb = state.backgroundColor.argb,
                    audioAsset = audio,
                    trimConfig = state.trimConfig,
                    outputMp4File = tempOutput
                ) { progress ->
                    _uiState.update {
                        it.copy(
                            exportState = ExportState.Exporting(
                                progress = progress.fraction,
                                stageLabel = progress.stageLabel,
                                mode = mode
                            )
                        )
                    }
                }

                _uiState.update {
                    it.copy(
                        exportState = ExportState.Exporting(
                            progress = 0.96f,
                            stageLabel = if (mode == ExportActionMode.SAVE_AND_SHARE_WHATSAPP) {
                                "Saving to Movies/StikSound & opening WhatsApp…"
                            } else {
                                "Saving to Movies/StikSound…"
                            },
                            mode = mode
                        )
                    )
                }
                val galleryResult = galleryExporter.saveMp4ToGallery(tempOutput)
                tempOutput.delete()

                val success = ExportState.Success(
                    outputUri = galleryResult.uri,
                    fileName = galleryResult.displayName,
                    resolutionPx = image.outputDimensionPx,
                    durationMs = state.trimConfig.durationMs,
                    showGuideSheet = mode == ExportActionMode.SAVE_ONLY
                )
                lastExportSignature = currentSignature
                lastExportResult = success

                _uiState.update {
                    it.copy(
                        exportState = if (mode == ExportActionMode.SAVE_ONLY) {
                            success
                        } else {
                            ExportState.Idle
                        },
                        statusMessage = if (mode == ExportActionMode.SAVE_AND_SHARE_WHATSAPP) {
                            "Saved to Movies/StikSound · Opening share…"
                        } else {
                            it.statusMessage
                        }
                    )
                }

                if (mode == ExportActionMode.SAVE_AND_SHARE_WHATSAPP) {
                    _directShareEvents.tryEmit(success)
                }
            } catch (e: Exception) {
                tempOutput.delete()
                _uiState.update {
                    it.copy(
                        exportState = ExportState.Error(
                            e.message ?: "Failed to encode sound sticker MP4."
                        )
                    )
                }
            }
        }
    }

    fun onShowStatusMessage(message: String) {
        _uiState.update { it.copy(statusMessage = message) }
    }

    fun onSaveProjectBundle(targetUri: Uri) {
        val currentState = _uiState.value
        if (currentState.imageAsset == null && currentState.audioAsset == null) {
            _uiState.update { it.copy(errorMessage = "Add an image or audio clip before saving a project.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingOrLoadingProject = true, errorMessage = null) }
            val result = projectBundleManager.saveProjectBundle(targetUri, currentState)
            result.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isSavingOrLoadingProject = false,
                            statusMessage = "Saved portable .stiksound.zip project bundle."
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isSavingOrLoadingProject = false,
                            errorMessage = error.message ?: "Failed to save project bundle."
                        )
                    }
                }
            )
        }
    }

    fun onLoadProjectBundle(sourceUri: Uri) {
        stopAudioPreview()
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingOrLoadingProject = true, errorMessage = null) }
            val result = projectBundleManager.loadProjectBundle(sourceUri)
            result.fold(
                onSuccess = { bundle ->
                    if (bundle.imageAsset != null) {
                        loadPreviewForImageAsset(bundle.imageAsset)
                    } else {
                        clearVisualPreview()
                    }
                    _uiState.update {
                        it.copy(
                            imageAsset = bundle.imageAsset,
                            cropConfig = bundle.cropConfig,
                            backgroundColor = bundle.backgroundColor,
                            audioAsset = bundle.audioAsset,
                            trimConfig = bundle.trimConfig,
                            previewPlayheadMs = bundle.trimConfig.startMs,
                            isSavingOrLoadingProject = false,
                            statusMessage = "Loaded .stiksound.zip project bundle."
                        )
                    }
                    bundle.audioAsset?.let { extractWaveformAsync(it) }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isSavingOrLoadingProject = false,
                            errorMessage = error.message ?: "Failed to load project archive."
                        )
                    }
                }
            )
        }
    }

    fun onDismissExportState() {
        _uiState.update { it.copy(exportState = ExportState.Idle) }
    }

    fun onDismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun onDismissStatus() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun onResetWorkspace() {
        stopAudioPreview()
        waveformJob?.cancel()
        clearVisualPreview()
        lastExportSignature = null
        lastExportResult = null
        _uiState.value = ProjectState(statusMessage = "Workspace reset.")
    }

    private fun applyLoadedAudioAsset(asset: AudioAsset) {
        val currentPreset = _uiState.value.trimConfig.preset
        val initialTrim = AudioTrimConfig.initialForDuration(
            totalAudioDurationMs = asset.durationMs,
            preset = currentPreset
        )
        _uiState.update {
            it.copy(
                audioAsset = asset,
                trimConfig = initialTrim,
                previewPlayheadMs = initialTrim.startMs,
                isLoadingAudio = false,
                isExtractingWaveform = true,
                statusMessage = "Loaded audio: ${asset.displayName}"
            )
        }
        extractWaveformAsync(asset)
    }

    private fun extractWaveformAsync(asset: AudioAsset) {
        waveformJob?.cancel()
        waveformJob = viewModelScope.launch {
            _uiState.update { it.copy(isExtractingWaveform = true) }
            try {
                val peaks = audioWaveformExtractor.extractWaveformPeaks(File(asset.localFilePath))
                _uiState.update { state ->
                    if (state.audioAsset?.localFilePath == asset.localFilePath) {
                        state.copy(
                            audioAsset = state.audioAsset.copy(waveformPeaks = peaks),
                            isExtractingWaveform = false
                        )
                    } else {
                        state.copy(isExtractingWaveform = false)
                    }
                }
            } catch (_: Exception) {
                _uiState.update { it.copy(isExtractingWaveform = false) }
            }
        }
    }

    private suspend fun loadPreviewForImageAsset(asset: ImageAsset) {
        val file = File(asset.localFilePath)
        val newPreview = withContext(Dispatchers.IO) {
            if (asset.isAnimatedGif) {
                val frames = GifFrameDecoder.decodePreviewFrames(file, maxSidePx = 512)
                if (frames.isNotEmpty()) {
                    VisualPreviewData(staticBitmap = null, gifFrames = frames)
                } else {
                    VisualPreviewData(staticBitmap = imageInspector.loadPreviewBitmap(file))
                }
            } else {
                VisualPreviewData(staticBitmap = imageInspector.loadPreviewBitmap(file))
            }
        }
        val old = _visualPreview.value
        _visualPreview.value = newPreview
        recyclePreviewData(old)
    }

    private fun clearVisualPreview() {
        val old = _visualPreview.value
        _visualPreview.value = VisualPreviewData()
        recyclePreviewData(old)
    }

    private fun recyclePreviewData(data: VisualPreviewData) {
        runCatching { data.staticBitmap?.recycle() }
        data.gifFrames.forEach { runCatching { it.bitmap.recycle() } }
    }

    override fun onCleared() {
        stopAudioPreview()
        waveformJob?.cancel()
        exportJob?.cancel()
        clearVisualPreview()
        super.onCleared()
    }
}
