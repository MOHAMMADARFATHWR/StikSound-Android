package com.example.ui.editor

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.R
import com.example.data.share.WhatsAppDispatchOutcome
import com.example.data.share.WhatsAppShareHelper
import com.example.data.share.WhatsAppTarget
import com.example.domain.model.BackgroundColorOption
import com.example.domain.model.DurationPreset
import com.example.domain.model.ExportActionMode
import com.example.domain.model.ExportState
import com.example.domain.model.ProjectState
import com.example.ui.editor.components.ColorPickerDialog
import com.example.ui.editor.components.MyInstantsDialog
import com.example.ui.editor.components.StickerCropCanvas
import com.example.ui.editor.components.WaveformTrimmerCanvas
import com.example.ui.editor.components.WhatsAppAccountPickerDialog
import com.example.ui.editor.components.WhatsAppGuideSheet
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(
    viewModel: EditorViewModel = viewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val visualPreview by viewModel.visualPreview.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    var showColorPickerDialog by remember { mutableStateOf(false) }
    var showMyInstantsDialog by remember { mutableStateOf(false) }
    var showWhatsAppGuide by remember { mutableStateOf(false) }
    var showProjectMenu by remember { mutableStateOf(false) }
    var pendingPermissionExportMode by remember { mutableStateOf<ExportActionMode?>(null) }
    var pendingWhatsAppChoice by remember {
        mutableStateOf<WhatsAppDispatchOutcome.NeedsAccountChoice?>(null)
    }

    val fallbackNoticeText = stringResource(R.string.whatsapp_fallback_notice)
    val shareErrorText = stringResource(R.string.whatsapp_share_error)

    val dispatchDirectWhatsAppShare: (Uri) -> Unit = { uri ->
        when (val outcome = WhatsAppShareHelper.dispatchSmartWhatsAppShare(context, uri)) {
            is WhatsAppDispatchOutcome.LaunchedDirect -> Unit
            is WhatsAppDispatchOutcome.NeedsAccountChoice -> {
                pendingWhatsAppChoice = outcome
            }
            WhatsAppDispatchOutcome.LaunchedFallbackChooser -> {
                viewModel.onShowStatusMessage(fallbackNoticeText)
            }
            is WhatsAppDispatchOutcome.Failed -> {
                viewModel.onShowStatusMessage(shareErrorText)
            }
        }
    }

    // Collect one-shot direct WhatsApp share events after encoding + saving to Movies/StikSound
    LaunchedEffect(viewModel) {
        viewModel.directShareEvents.collect { success ->
            dispatchDirectWhatsAppShare(success.outputUri)
        }
    }

    // Zero-permission Android Photo Picker for PNG, JPG, WebP, and animated GIF
    val imagePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.onImagePicked(uri)
        }
    }

    // SAF OpenDocument picker for local audio (MP3, WAV, M4A, OGG, AAC)
    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.onAudioPicked(uri)
        }
    }

    // SAF CreateDocument for portable .stiksound.zip export
    val saveProjectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.onSaveProjectBundle(uri)
        }
    }

    // SAF OpenDocument for loading .stiksound.zip archive
    val loadProjectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.onLoadProjectBundle(uri)
        }
    }

    // Legacy API 24-28 storage permission launcher (API 29+ uses zero-permission MediaStore)
    val legacyWritePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val mode = pendingPermissionExportMode ?: ExportActionMode.SAVE_ONLY
        pendingPermissionExportMode = null
        if (granted) {
            viewModel.onExportStickerMp4(mode)
        } else {
            viewModel.onDismissExportState()
        }
    }

    // Show status and error snackbars
    LaunchedEffect(state.statusMessage) {
        val msg = state.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.onDismissStatus()
    }

    LaunchedEffect(state.errorMessage) {
        val msg = state.errorMessage ?: return@LaunchedEffect
        if (!showMyInstantsDialog) {
            snackbarHostState.showSnackbar(msg)
            viewModel.onDismissError()
        }
    }

    LaunchedEffect(state.exportState) {
        val exp = state.exportState
        if (exp is ExportState.Error) {
            snackbarHostState.showSnackbar(exp.message)
            viewModel.onDismissExportState()
        }
    }

    val triggerImagePick = {
        imagePickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    val triggerAudioPick = {
        audioPickerLauncher.launch(
            arrayOf("audio/*", "application/ogg")
        )
    }

    val triggerExport: (ExportActionMode) -> Unit = { mode ->
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingPermissionExportMode = mode
            legacyWritePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            viewModel.onExportStickerMp4(mode)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.statusBars,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.94f),
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                ),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.tertiary
                                        )
                                    )
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.GraphicEq,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1
                            )
                            Text(
                                text = stringResource(R.string.app_subtitle),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showWhatsAppGuide = true },
                        modifier = Modifier.testTag("whatsapp_guide_top_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.HelpOutline,
                            contentDescription = stringResource(R.string.cd_whatsapp_help),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    Box {
                        IconButton(
                            onClick = { showProjectMenu = true },
                            modifier = Modifier.testTag("project_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = stringResource(R.string.cd_project_menu)
                            )
                        }

                        DropdownMenu(
                            expanded = showProjectMenu,
                            onDismissRequest = { showProjectMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_save_project)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Save, contentDescription = null)
                                },
                                onClick = {
                                    showProjectMenu = false
                                    saveProjectLauncher.launch("project.stiksound.zip")
                                },
                                modifier = Modifier.testTag("menu_save_project")
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_load_project)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                                },
                                onClick = {
                                    showProjectMenu = false
                                    loadProjectLauncher.launch(
                                        arrayOf("application/zip", "application/octet-stream", "*/*")
                                    )
                                },
                                modifier = Modifier.testTag("menu_load_project")
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_reset_project)) },
                                leadingIcon = {
                                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                                },
                                onClick = {
                                    showProjectMenu = false
                                    viewModel.onResetWorkspace()
                                },
                                modifier = Modifier.testTag("menu_reset_workspace")
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            ExportBottomDock(
                state = state,
                onSaveMp4Click = { triggerExport(ExportActionMode.SAVE_ONLY) },
                onShareWhatsAppClick = { triggerExport(ExportActionMode.SAVE_AND_SHARE_WHATSAPP) }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            val isExpandedLayout = maxWidth >= 720.dp

            if (isExpandedLayout) {
                // Adaptive 2-pane studio layout for tablets and foldables
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 12.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        VisualStageCard(
                            state = state,
                            visualPreview = visualPreview,
                            onPickImage = triggerImagePick,
                            onCropChanged = viewModel::onCropOffsetChanged,
                            onResetCrop = viewModel::onResetCrop,
                            onSelectBackgroundColor = viewModel::onBackgroundColorSelected,
                            onOpenCustomColorPicker = { showColorPickerDialog = true }
                        )
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        AudioStudioCard(
                            state = state,
                            onPickLocalAudio = triggerAudioPick,
                            onOpenMyInstants = { showMyInstantsDialog = true },
                            onDurationPresetSelected = viewModel::onDurationPresetSelected,
                            onTrimRangeChanged = viewModel::onTrimRangeChanged,
                            onTogglePreview = viewModel::onToggleAudioPreview
                        )
                    }
                }
            } else {
                // Mobile-first vertical studio rack
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 560.dp)
                    ) {
                        VisualStageCard(
                            state = state,
                            visualPreview = visualPreview,
                            onPickImage = triggerImagePick,
                            onCropChanged = viewModel::onCropOffsetChanged,
                            onResetCrop = viewModel::onResetCrop,
                            onSelectBackgroundColor = viewModel::onBackgroundColorSelected,
                            onOpenCustomColorPicker = { showColorPickerDialog = true }
                        )

                        AudioStudioCard(
                            state = state,
                            onPickLocalAudio = triggerAudioPick,
                            onOpenMyInstants = { showMyInstantsDialog = true },
                            onDurationPresetSelected = viewModel::onDurationPresetSelected,
                            onTrimRangeChanged = viewModel::onTrimRangeChanged,
                            onTogglePreview = viewModel::onToggleAudioPreview
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        }
    }

    if (showColorPickerDialog) {
        ColorPickerDialog(
            initialColor = state.backgroundColor,
            onDismiss = { showColorPickerDialog = false },
            onColorConfirmed = { chosen ->
                viewModel.onBackgroundColorSelected(chosen)
                showColorPickerDialog = false
            }
        )
    }

    if (showMyInstantsDialog) {
        MyInstantsDialog(
            isFetching = state.isFetchingMyInstants,
            errorMessage = state.errorMessage,
            onDismiss = {
                viewModel.onDismissError()
                showMyInstantsDialog = false
            },
            onFetchUrl = { url ->
                viewModel.onFetchMyInstantsUrl(url) {
                    showMyInstantsDialog = false
                }
            }
        )
    }

    val exportSuccess = (state.exportState as? ExportState.Success)?.takeIf { it.showGuideSheet }
    if (showWhatsAppGuide || exportSuccess != null) {
        WhatsAppGuideSheet(
            exportSuccess = exportSuccess,
            onDismiss = {
                showWhatsAppGuide = false
                if (exportSuccess != null) viewModel.onDismissExportState()
            },
            onShareDirectToWhatsApp = if (exportSuccess != null) {
                { result -> dispatchDirectWhatsAppShare(result.outputUri) }
            } else {
                null
            },
            onOpenWhatsApp = {
                launchWhatsApp(context)
            },
            onShareMoreApps = if (exportSuccess != null) {
                { result ->
                    val outcome = WhatsAppShareHelper.launchSystemChooser(context, result.outputUri)
                    if (outcome is WhatsAppDispatchOutcome.Failed) {
                        viewModel.onShowStatusMessage(shareErrorText)
                    }
                }
            } else {
                null
            }
        )
    }

    pendingWhatsAppChoice?.let { choice ->
        WhatsAppAccountPickerDialog(
            targets = choice.targets,
            onSelectTarget = { target ->
                pendingWhatsAppChoice = null
                val outcome = WhatsAppShareHelper.launchForTarget(context, choice.videoUri, target)
                if (outcome is WhatsAppDispatchOutcome.Failed) {
                    viewModel.onShowStatusMessage(shareErrorText)
                }
            },
            onSelectMoreApps = {
                pendingWhatsAppChoice = null
                val outcome = WhatsAppShareHelper.launchSystemChooser(context, choice.videoUri)
                if (outcome is WhatsAppDispatchOutcome.Failed) {
                    viewModel.onShowStatusMessage(shareErrorText)
                }
            },
            onDismiss = { pendingWhatsAppChoice = null }
        )
    }
}

@Composable
private fun VisualStageCard(
    state: ProjectState,
    visualPreview: VisualPreviewData,
    onPickImage: () -> Unit,
    onCropChanged: (Float, Float) -> Unit,
    onResetCrop: () -> Unit,
    onSelectBackgroundColor: (BackgroundColorOption) -> Unit,
    onOpenCustomColorPicker: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.section_sticker_stage),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                FilledTonalButton(
                    onClick = onPickImage,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("pick_image_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddPhotoAlternate,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.imageAsset == null) {
                            stringResource(R.string.action_pick_image)
                        } else {
                            stringResource(R.string.action_change_image)
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            StickerCropCanvas(
                imageAsset = state.imageAsset,
                previewData = visualPreview,
                cropConfig = state.cropConfig,
                backgroundColor = state.backgroundColor,
                isLoading = state.isLoadingImage,
                onPickImageClick = onPickImage,
                onCropOffsetChanged = onCropChanged,
                onResetCrop = onResetCrop
            )

            // Alpha background fill selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.background_fill_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = state.backgroundColor.hexString,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    BackgroundColorOption.Presets.forEach { preset ->
                        val isSelected = state.backgroundColor.argb == preset.argb
                        ColorSwatchChip(
                            color = Color(preset.argb),
                            label = preset.label,
                            isSelected = isSelected,
                            onClick = { onSelectBackgroundColor(preset) },
                            tag = "bg_color_${preset.label.lowercase(Locale.ROOT)}"
                        )
                    }

                    // Custom HSV/Hex Color Picker button
                    val isCustomSelected = BackgroundColorOption.Presets.none {
                        it.argb == state.backgroundColor.argb
                    }
                    Surface(
                        onClick = onOpenCustomColorPicker,
                        shape = RoundedCornerShape(12.dp),
                        color = if (isCustomSelected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        border = BorderStroke(
                            width = if (isCustomSelected) 2.dp else 1.dp,
                            color = if (isCustomSelected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                        ),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("bg_color_custom_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ColorLens,
                                contentDescription = stringResource(R.string.cd_custom_color),
                                tint = if (isCustomSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.background_custom),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isCustomSelected) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.background_mp4_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun ColorSwatchChip(
    color: Color,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        border = BorderStroke(
            width = if (isSelected) 2.dp else 1.dp,
            color = if (isSelected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        ),
        modifier = Modifier
            .height(48.dp)
            .testTag(tag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(color)
                    .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AudioStudioCard(
    state: ProjectState,
    onPickLocalAudio: () -> Unit,
    onOpenMyInstants: () -> Unit,
    onDurationPresetSelected: (DurationPreset) -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    onTogglePreview: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            // Header + 5s | 10s duration toggle
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = stringResource(R.string.section_audio_studio),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                SingleChoiceSegmentedButtonRow(
                    modifier = Modifier.testTag("duration_preset_toggle")
                ) {
                    val presets = listOf(DurationPreset.FIVE_SECONDS, DurationPreset.TEN_SECONDS)
                    presets.forEachIndexed { index, preset ->
                        SegmentedButton(
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = presets.size),
                            selected = state.trimConfig.preset == preset,
                            onClick = { onDurationPresetSelected(preset) },
                            modifier = Modifier.testTag("preset_${preset.label}")
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Dual source buttons: Local Audio + MyInstants URL
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalButton(
                    onClick = onPickLocalAudio,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("pick_local_audio_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AudioFile,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_pick_audio),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onOpenMyInstants,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("open_myinstants_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Link,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_myinstants),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            val audio = state.audioAsset
            if (audio == null) {
                // Empty audio drop zone
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(16.dp)
                        )
                        .clickable(onClick = onPickLocalAudio)
                        .padding(vertical = 24.dp, horizontal = 16.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(30.dp)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.audio_empty_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.audio_empty_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                // Loaded track metadata strip
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = audio.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${audio.sourceLabel} · Total ${formatTimestamp(audio.durationMs)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.width(10.dp))

                    // Real-time loop preview play/stop toggle
                    Button(
                        onClick = onTogglePreview,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.isPlayingPreview) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            contentColor = if (state.isPlayingPreview) {
                                MaterialTheme.colorScheme.onSecondary
                            } else {
                                MaterialTheme.colorScheme.onPrimary
                            }
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("audio_preview_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (state.isPlayingPreview) {
                                Icons.Rounded.Stop
                            } else {
                                Icons.Rounded.PlayArrow
                            },
                            contentDescription = stringResource(R.string.cd_play_preview),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (state.isPlayingPreview) {
                                stringResource(R.string.action_stop_preview)
                            } else {
                                stringResource(R.string.action_play_loop)
                            },
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                if (state.isExtractingWaveform) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.waveform_analyzing),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                        )
                    }
                }

                WaveformTrimmerCanvas(
                    peaks = audio.waveformPeaks,
                    totalDurationMs = audio.durationMs,
                    trimConfig = state.trimConfig,
                    isPlaying = state.isPlayingPreview,
                    playheadMs = state.previewPlayheadMs,
                    accessibilityLabel = stringResource(R.string.cd_waveform_canvas),
                    onTrimRangeChanged = onTrimRangeChanged
                )

                // Monospace telemetry readouts: START / CLIP DURATION / END
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TimeReadoutPill(
                        label = stringResource(R.string.label_start),
                        value = formatTimestamp(state.trimConfig.startMs),
                        accent = false,
                        modifier = Modifier.weight(1f)
                    )
                    TimeReadoutPill(
                        label = stringResource(R.string.label_duration),
                        value = formatTimestamp(state.trimConfig.durationMs),
                        accent = true,
                        modifier = Modifier.weight(1f)
                    )
                    TimeReadoutPill(
                        label = stringResource(R.string.label_end),
                        value = formatTimestamp(state.trimConfig.endMs),
                        accent = false,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = stringResource(R.string.waveform_drag_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun TimeReadoutPill(
    label: String,
    value: String,
    accent: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(
                if (accent) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLowest
                }
            )
            .border(
                1.dp,
                if (accent) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                RoundedCornerShape(12.dp)
            )
            .padding(vertical = 8.dp, horizontal = 6.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (accent) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = if (accent) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            }
        )
    }
}

@Composable
private fun ExportBottomDock(
    state: ProjectState,
    onSaveMp4Click: () -> Unit,
    onShareWhatsAppClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            val exporting = state.exportState as? ExportState.Exporting
            AnimatedVisibility(visible = exporting != null) {
                if (exporting != null) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = exporting.stageLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "${(exporting.progress * 100).toInt()}%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        LinearProgressIndicator(
                            progress = { exporting.progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FilledTonalButton(
                    onClick = onSaveMp4Click,
                    enabled = state.canExport,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(0.95f)
                        .height(54.dp)
                        .testTag("export_mp4_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Download,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_save_mp4_short),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Button(
                    onClick = onShareWhatsAppClick,
                    enabled = state.canExport,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .height(54.dp)
                        .testTag("share_whatsapp_dock_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_share_whatsapp_short),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Text(
                text = if (state.canExport) {
                    stringResource(R.string.export_ready_hint)
                } else {
                    stringResource(R.string.export_need_both_hint)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally)
            )
        }
    }
}

private fun formatTimestamp(ms: Long): String {
    val safeMs = ms.coerceAtLeast(0L)
    val totalSeconds = safeMs / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    val tenths = (safeMs % 1000L) / 100L
    return String.format(Locale.US, "%02d:%02d.%d", minutes, seconds, tenths)
}

private fun launchWhatsApp(context: Context) {
    val launchIntent = context.packageManager.getLaunchIntentForPackage(WhatsAppTarget.WHATSAPP.packageName)
        ?: context.packageManager.getLaunchIntentForPackage(WhatsAppTarget.WHATSAPP_BUSINESS.packageName)
    if (launchIntent != null) {
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launchIntent) }
    } else {
        val playIntent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=com.whatsapp")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(playIntent) }
    }
}
