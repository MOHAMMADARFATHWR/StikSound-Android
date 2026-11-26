package com.example.ui.editor.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.OpenWith
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.BackgroundColorOption
import com.example.domain.model.CropConfig
import com.example.domain.model.ImageAsset
import com.example.ui.editor.VisualPreviewData
import kotlinx.coroutines.delay
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive 1:1 square sticker cropper supporting both static images (PNG/JPG/WebP)
 * and live-playing animated GIFs, composited over the selected solid alpha fill color.
 */
@Composable
fun StickerCropCanvas(
    imageAsset: ImageAsset?,
    previewData: VisualPreviewData,
    cropConfig: CropConfig,
    backgroundColor: BackgroundColorOption,
    isLoading: Boolean,
    onPickImageClick: () -> Unit,
    onCropOffsetChanged: (Float, Float) -> Unit,
    onResetCrop: () -> Unit,
    modifier: Modifier = Modifier
) {
    var activeGifFrameIndex by remember(previewData.gifFrames) { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }

    LaunchedEffect(previewData.gifFrames) {
        if (previewData.gifFrames.size > 1) {
            var idx = 0
            while (true) {
                activeGifFrameIndex = idx
                val delayMs = previewData.gifFrames[idx].delayMs.toLong().coerceAtLeast(25L)
                delay(delayMs)
                idx = (idx + 1) % previewData.gifFrames.size
            }
        }
    }

    val activeBitmap: Bitmap? = remember(previewData, activeGifFrameIndex) {
        if (previewData.gifFrames.isNotEmpty()) {
            previewData.gifFrames[activeGifFrameIndex.coerceIn(0, previewData.gifFrames.lastIndex)].bitmap
        } else {
            previewData.staticBitmap
        }
    }

    val currentCrop by rememberUpdatedState(cropConfig)
    val onCropChangedLatest by rememberUpdatedState(onCropOffsetChanged)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(
                width = 1.5.dp,
                color = if (isDragging) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                },
                shape = RoundedCornerShape(20.dp)
            )
            .testTag("sticker_crop_stage")
    ) {
        val stagePx = with(LocalDensity.current) { maxWidth.toPx() }.coerceAtLeast(1f)

        if (imageAsset == null || activeBitmap == null) {
            // Empty state with bespoke studio artwork
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(onClick = onPickImageClick)
                    .testTag("empty_stage_pick_image"),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_sticker_stage_placeholder_1795709707022),
                    contentDescription = stringResource(R.string.cd_sticker_placeholder),
                    contentScale = ContentScale.Crop,
                    alpha = 0.55f,
                    modifier = Modifier.fillMaxSize()
                )
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .padding(24.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.84f))
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            RoundedCornerShape(18.dp)
                        )
                        .padding(horizontal = 22.dp, vertical = 18.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AddPhotoAlternate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(36.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = stringResource(R.string.stage_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.stage_empty_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            val canPanX = imageAsset.width > imageAsset.height
            val canPanY = imageAsset.height > imageAsset.width

            val imageBitmap = remember(activeBitmap) { activeBitmap.asImageBitmap() }
            val fillColor = Color(backgroundColor.argb)
            val gridLineColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(imageAsset.localFilePath, imageAsset.width, imageAsset.height) {
                        detectDragGestures(
                            onDragStart = { isDragging = true },
                            onDragEnd = { isDragging = false },
                            onDragCancel = { isDragging = false },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val shortest = min(imageAsset.width, imageAsset.height).toFloat().coerceAtLeast(1f)
                                val scale = stagePx / shortest
                                val overflowX = (imageAsset.width * scale - stagePx).coerceAtLeast(0f)
                                val overflowY = (imageAsset.height * scale - stagePx).coerceAtLeast(0f)

                                val nextX = if (overflowX > 1f) {
                                    // Dragging image right moves crop window left
                                    (currentCrop.offsetXFraction - dragAmount.x / overflowX).coerceIn(0f, 1f)
                                } else {
                                    0.5f
                                }
                                val nextY = if (overflowY > 1f) {
                                    (currentCrop.offsetYFraction - dragAmount.y / overflowY).coerceIn(0f, 1f)
                                } else {
                                    0.5f
                                }
                                onCropChangedLatest(nextX, nextY)
                            }
                        )
                    }
            ) {
                // Solid MP4 alpha-fill background
                drawRect(color = fillColor)

                val bmpW = imageBitmap.width
                val bmpH = imageBitmap.height
                val cropRect = currentCrop.toSourceSquareRect(bmpW, bmpH)
                drawImage(
                    image = imageBitmap,
                    srcOffset = IntOffset(cropRect.left, cropRect.top),
                    srcSize = IntSize(cropRect.size, cropRect.size),
                    dstOffset = IntOffset.Zero,
                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt())
                )

                // Rule-of-thirds crop guide while actively panning
                if (isDragging) {
                    val thirdW = size.width / 3f
                    val thirdH = size.height / 3f
                    for (i in 1..2) {
                        drawLine(
                            color = gridLineColor,
                            start = Offset(thirdW * i, 0f),
                            end = Offset(thirdW * i, size.height),
                            strokeWidth = 2f
                        )
                        drawLine(
                            color = gridLineColor,
                            start = Offset(0f, thirdH * i),
                            end = Offset(size.width, thirdH * i),
                            strokeWidth = 2f
                        )
                    }
                }
            }

            // Top-left resolution & format badge
            Surface(
                color = MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    val formatTag = if (imageAsset.isAnimatedGif) {
                        "GIF · ${imageAsset.frameCount}f"
                    } else {
                        imageAsset.mimeType.substringAfter('/').uppercase()
                    }
                    Text(
                        text = "${imageAsset.outputDimensionPx}×${imageAsset.outputDimensionPx} · $formatTag",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // Top-right recenter button when image is non-square
            if (canPanX || canPanY) {
                Surface(
                    onClick = onResetCrop,
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .testTag("reset_crop_button")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CenterFocusStrong,
                            contentDescription = stringResource(R.string.crop_reset),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.crop_reset),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // Bottom subtle drag hint when non-square
            AnimatedVisibility(
                visible = (canPanX || canPanY) && !isDragging,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(12.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.76f),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenWith,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.crop_drag_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
