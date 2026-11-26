package com.example.ui.editor.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.domain.model.AudioTrimConfig
import com.example.domain.model.MediaValidationConstants
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToLong

private enum class TrimDragMode {
    NONE,
    LEFT_HANDLE,
    RIGHT_HANDLE,
    WINDOW
}

/**
 * Interactive 1024-peak PCM waveform trimmer built with Jetpack Compose Canvas.
 * Supports:
 * - Tap anywhere to slide the selection window smoothly to that timestamp
 * - Drag inside the selected window to slide `[startMs, endMs]` across the audio
 * - Drag left or right edge handles to resize duration between 0.1s and 5s / 10s
 * - Real-time moving amber playhead during loop preview
 */
@Composable
fun WaveformTrimmerCanvas(
    peaks: List<Float>,
    totalDurationMs: Long,
    trimConfig: AudioTrimConfig,
    isPlaying: Boolean,
    playheadMs: Long,
    accessibilityLabel: String,
    onTrimRangeChanged: (Long, Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val activePeaks = remember(peaks) {
        if (peaks.isNotEmpty()) peaks else List(128) { 0.12f }
    }
    val safeDurationMs = totalDurationMs.coerceAtLeast(100L)

    val currentTrim by rememberUpdatedState(trimConfig)
    val latestOnTrimChanged by rememberUpdatedState(onTrimRangeChanged)
    var dragMode by remember { mutableStateOf(TrimDragMode.NONE) }

    val primaryColor = MaterialTheme.colorScheme.primary
    val secondaryColor = MaterialTheme.colorScheme.secondary
    val mutedBarColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val dimScrimColor = MaterialTheme.colorScheme.background.copy(alpha = 0.52f)
    val selectionTint = primaryColor.copy(alpha = 0.16f)
    val handleBg = primaryColor
    val handleGrip = MaterialTheme.colorScheme.onPrimary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(16.dp)
            )
            .semantics { contentDescription = accessibilityLabel }
            .testTag("waveform_trimmer_canvas")
            .pointerInput(safeDurationMs) {
                detectTapGestures { offset ->
                    val widthPx = size.width.toFloat().coerceAtLeast(1f)
                    val tappedFraction = (offset.x / widthPx).coerceIn(0f, 1f)
                    val tappedMs = (tappedFraction * safeDurationMs).roundToLong()
                    val windowLen = currentTrim.durationMs.coerceAtLeast(
                        min(MediaValidationConstants.MIN_TRIM_DURATION_MS, safeDurationMs)
                    )
                    val half = windowLen / 2L
                    val newStart = (tappedMs - half)
                        .coerceIn(0L, (safeDurationMs - windowLen).coerceAtLeast(0L))
                    latestOnTrimChanged(newStart, newStart + windowLen)
                }
            }
            .pointerInput(safeDurationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { startOffset ->
                        val widthPx = size.width.toFloat().coerceAtLeast(1f)
                        val startX = (currentTrim.startMs.toFloat() / safeDurationMs) * widthPx
                        val endX = (currentTrim.endMs.toFloat() / safeDurationMs) * widthPx
                        val handleHitSlop = 32.dp.toPx()

                        dragMode = when {
                            abs(startOffset.x - startX) <= handleHitSlop -> TrimDragMode.LEFT_HANDLE
                            abs(startOffset.x - endX) <= handleHitSlop -> TrimDragMode.RIGHT_HANDLE
                            else -> TrimDragMode.WINDOW
                        }
                    },
                    onDragEnd = { dragMode = TrimDragMode.NONE },
                    onDragCancel = { dragMode = TrimDragMode.NONE },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val widthPx = size.width.toFloat().coerceAtLeast(1f)
                        val deltaMs = ((dragAmount / widthPx) * safeDurationMs).roundToLong()
                        val minLen = min(MediaValidationConstants.MIN_TRIM_DURATION_MS, safeDurationMs)
                        val maxLen = min(currentTrim.preset.maxDurationMs, safeDurationMs)

                        when (dragMode) {
                            TrimDragMode.WINDOW -> {
                                val currentLen = currentTrim.durationMs.coerceIn(minLen, maxLen)
                                val nextStart = (currentTrim.startMs + deltaMs)
                                    .coerceIn(0L, (safeDurationMs - currentLen).coerceAtLeast(0L))
                                latestOnTrimChanged(nextStart, nextStart + currentLen)
                            }
                            TrimDragMode.LEFT_HANDLE -> {
                                val minStart = (currentTrim.endMs - maxLen).coerceAtLeast(0L)
                                val maxStart = (currentTrim.endMs - minLen).coerceAtLeast(0L)
                                val nextStart = (currentTrim.startMs + deltaMs).coerceIn(minStart, maxStart)
                                latestOnTrimChanged(nextStart, currentTrim.endMs)
                            }
                            TrimDragMode.RIGHT_HANDLE -> {
                                val minEnd = (currentTrim.startMs + minLen).coerceAtMost(safeDurationMs)
                                val maxEnd = (currentTrim.startMs + maxLen).coerceAtMost(safeDurationMs)
                                val nextEnd = (currentTrim.endMs + deltaMs).coerceIn(minEnd, maxEnd)
                                latestOnTrimChanged(currentTrim.startMs, nextEnd)
                            }
                            TrimDragMode.NONE -> Unit
                        }
                    }
                )
            }
            .padding(vertical = 8.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val canvasW = size.width
            val canvasH = size.height
            val centerY = canvasH / 2f

            val startFrac = (currentTrim.startMs.toFloat() / safeDurationMs).coerceIn(0f, 1f)
            val endFrac = (currentTrim.endMs.toFloat() / safeDurationMs).coerceIn(startFrac, 1f)
            val selLeftX = startFrac * canvasW
            val selRightX = endFrac * canvasW
            val selWidth = (selRightX - selLeftX).coerceAtLeast(4f)

            // Draw visual bars downsampled cleanly to fit pixel width while utilizing all 1024 peaks
            val barCount = (canvasW / 4.dp.toPx()).toInt().coerceIn(64, 160)
            val barStep = canvasW / barCount.toFloat()
            val barWidth = (barStep * 0.62f).coerceAtLeast(2f)

            for (i in 0 until barCount) {
                val peakStartIdx = (i * activePeaks.size) / barCount
                val peakEndIdx = (((i + 1) * activePeaks.size) / barCount).coerceAtLeast(peakStartIdx + 1)
                var maxAmp = 0.05f
                for (p in peakStartIdx until min(peakEndIdx, activePeaks.size)) {
                    if (activePeaks[p] > maxAmp) maxAmp = activePeaks[p]
                }

                val barX = i * barStep + (barStep - barWidth) / 2f
                val barCenterX = barX + barWidth / 2f
                val inSelection = barCenterX in selLeftX..selRightX

                val barHeight = (maxAmp * (canvasH * 0.84f)).coerceAtLeast(4f)
                val barTop = centerY - barHeight / 2f

                drawRoundRect(
                    color = if (inSelection) primaryColor else mutedBarColor,
                    topLeft = Offset(barX, barTop),
                    size = Size(barWidth, barHeight),
                    cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                )
            }

            // Dim outside unselected regions
            if (selLeftX > 0f) {
                drawRect(
                    color = dimScrimColor,
                    topLeft = Offset.Zero,
                    size = Size(selLeftX, canvasH)
                )
            }
            if (selRightX < canvasW) {
                drawRect(
                    color = dimScrimColor,
                    topLeft = Offset(selRightX, 0f),
                    size = Size(canvasW - selRightX, canvasH)
                )
            }

            // Highlight selected trim window
            drawRoundRect(
                color = selectionTint,
                topLeft = Offset(selLeftX, 0f),
                size = Size(selWidth, canvasH),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx())
            )
            drawRoundRect(
                color = primaryColor,
                topLeft = Offset(selLeftX, 1f),
                size = Size(selWidth, canvasH - 2f),
                cornerRadius = CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                style = Stroke(width = 2.dp.toPx())
            )

            // Left & Right trim handles
            val handleWidth = 10.dp.toPx()
            val handleHeight = canvasH * 0.62f
            val handleTop = (canvasH - handleHeight) / 2f

            // Left handle pill
            val leftHandleX = (selLeftX - handleWidth / 2f).coerceIn(0f, canvasW - handleWidth)
            drawRoundRect(
                color = handleBg,
                topLeft = Offset(leftHandleX, handleTop),
                size = Size(handleWidth, handleHeight),
                cornerRadius = CornerRadius(handleWidth / 2f, handleWidth / 2f)
            )
            drawLine(
                color = handleGrip,
                start = Offset(leftHandleX + handleWidth / 2f, handleTop + 10.dp.toPx()),
                end = Offset(leftHandleX + handleWidth / 2f, handleTop + handleHeight - 10.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )

            // Right handle pill
            val rightHandleX = (selRightX - handleWidth / 2f).coerceIn(0f, canvasW - handleWidth)
            drawRoundRect(
                color = handleBg,
                topLeft = Offset(rightHandleX, handleTop),
                size = Size(handleWidth, handleHeight),
                cornerRadius = CornerRadius(handleWidth / 2f, handleWidth / 2f)
            )
            drawLine(
                color = handleGrip,
                start = Offset(rightHandleX + handleWidth / 2f, handleTop + 10.dp.toPx()),
                end = Offset(rightHandleX + handleWidth / 2f, handleTop + handleHeight - 10.dp.toPx()),
                strokeWidth = 2.dp.toPx()
            )

            // Live amber playhead needle
            if (isPlaying || playheadMs in currentTrim.startMs..currentTrim.endMs) {
                val headFrac = (playheadMs.toFloat() / safeDurationMs).coerceIn(startFrac, endFrac)
                val headX = headFrac * canvasW
                drawLine(
                    color = secondaryColor,
                    start = Offset(headX, 0f),
                    end = Offset(headX, canvasH),
                    strokeWidth = 2.5.dp.toPx()
                )
                drawCircle(
                    color = secondaryColor,
                    radius = 4.dp.toPx(),
                    center = Offset(headX, 4.dp.toPx())
                )
            }
        }
    }
}
