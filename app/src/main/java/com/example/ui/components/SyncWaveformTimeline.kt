package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.lyrics.LyricParsers
import com.example.model.LyricLine
import com.example.sync.WordCursor
import com.example.ui.theme.*
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

private data class TimelineWordMarker(
    val lineIndex: Int,
    val wordIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val isSelected: Boolean
)

@Composable
fun SyncWaveformTimeline(
    peaks: List<Float>,
    lines: List<LyricLine>,
    selectedCursor: WordCursor,
    positionMs: Long,
    durationMs: Long,
    onSeekMs: (Long) -> Unit,
    onSelectWord: (lineIndex: Int, wordIndex: Int) -> Unit,
    onDragWordMarker: (lineIndex: Int, wordIndex: Int, newStartMs: Long, pushHistory: Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    var zoomFactor by remember { mutableFloatStateOf(1f) }
    val scrollState = rememberScrollState()

    val maxLineEnd = remember(lines) {
        lines.maxOfOrNull { line ->
            max(line.endMs, line.words.maxOfOrNull { it.endMs } ?: 0L)
        } ?: 0L
    }
    val effectiveDurationMs = max(max(durationMs, maxLineEnd + 1500L), 10_000L)

    val syncedMarkers = remember(lines, selectedCursor) {
        buildList {
            lines.forEachIndexed { lIdx, line ->
                line.words.forEachIndexed { wIdx, word ->
                    if (word.isSynced) {
                        add(
                            TimelineWordMarker(
                                lineIndex = lIdx,
                                wordIndex = wIdx,
                                startMs = word.startMs,
                                endMs = max(word.startMs + 60L, word.endMs),
                                text = word.text,
                                isSelected = selectedCursor.lineIndex == lIdx && selectedCursor.wordIndex == wIdx
                            )
                        )
                    }
                }
            }
        }
    }

    val pendingCount = remember(lines) {
        lines.sumOf { line -> line.words.count { !it.isSynced } }
    }

    // Keep playhead roughly centered when zoomed in and playing
    LaunchedEffect(positionMs, zoomFactor, effectiveDurationMs) {
        if (zoomFactor > 1f && scrollState.maxValue > 0) {
            val frac = (positionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)
            val targetScroll = (frac * scrollState.maxValue).toInt()
            if (abs(scrollState.value - targetScroll) > 180) {
                scrollState.scrollTo(targetScroll)
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${LyricParsers.formatLrcTime(positionMs)} / ${LyricParsers.formatLrcTime(effectiveDurationMs)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = ElectricCyan,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Marcas: ${syncedMarkers.size} sincronizadas • $pendingCount pendientes",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { zoomFactor = (zoomFactor / 2f).coerceAtLeast(1f) },
                        enabled = zoomFactor > 1f,
                        modifier = Modifier.testTag("sync_waveform_zoom_out")
                    ) {
                        Icon(Icons.Default.ZoomOut, contentDescription = "Alejar zoom")
                    }
                    Text(
                        text = "${zoomFactor.toInt()}x",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    IconButton(
                        onClick = { zoomFactor = (zoomFactor * 2f).coerceAtMost(8f) },
                        enabled = zoomFactor < 8f,
                        modifier = Modifier.testTag("sync_waveform_zoom_in")
                    ) {
                        Icon(Icons.Default.ZoomIn, contentDescription = "Acercar zoom")
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(128.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(StudioBackground)
                    .border(1.dp, StudioOutline, RoundedCornerShape(10.dp))
            ) {
                val canvasWidth = maxWidth * zoomFactor
                val currentMarkers by rememberUpdatedState(syncedMarkers)
                val currentLines by rememberUpdatedState(lines)
                val currentSelected by rememberUpdatedState(selectedCursor)

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .horizontalScroll(scrollState, enabled = zoomFactor > 1f)
                ) {
                    Canvas(
                        modifier = Modifier
                            .width(canvasWidth)
                            .fillMaxHeight()
                            .testTag("sync_pro_waveform_canvas")
                            .pointerInput(effectiveDurationMs, zoomFactor) {
                                detectTapGestures { offset ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    val hitThresholdPx = 28f
                                    val hitMarker = currentMarkers.minByOrNull { m ->
                                        val mx = (m.startMs.toFloat() / effectiveDurationMs) * w
                                        abs(mx - offset.x)
                                    }?.takeIf { m ->
                                        val mx = (m.startMs.toFloat() / effectiveDurationMs) * w
                                        abs(mx - offset.x) <= hitThresholdPx
                                    }

                                    if (hitMarker != null) {
                                        onSelectWord(hitMarker.lineIndex, hitMarker.wordIndex)
                                    } else {
                                        val tappedMs = ((offset.x / w).coerceIn(0f, 1f) * effectiveDurationMs).roundToLong()
                                        onSeekMs(tappedMs)
                                    }
                                }
                            }
                            .pointerInput(effectiveDurationMs, zoomFactor) {
                                var draggedWord: TimelineWordMarker? = null
                                var pushedUndo = false
                                var activeStartMs = 0L

                                detectHorizontalDragGestures(
                                    onDragStart = { startOffset ->
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val hitThresholdPx = 32f
                                        draggedWord = currentMarkers
                                            .sortedByDescending { it.isSelected }
                                            .firstOrNull { m ->
                                                val mx = (m.startMs.toFloat() / effectiveDurationMs) * w
                                                abs(mx - startOffset.x) <= hitThresholdPx
                                            }
                                        pushedUndo = false
                                        activeStartMs = draggedWord?.startMs ?: 0L
                                    },
                                    onDragEnd = {
                                        draggedWord = null
                                        pushedUndo = false
                                    },
                                    onDragCancel = {
                                        draggedWord = null
                                        pushedUndo = false
                                    },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        val w = size.width.toFloat().coerceAtLeast(1f)
                                        val target = draggedWord
                                        if (target != null) {
                                            val deltaMs = ((dragAmount / w) * effectiveDurationMs).roundToLong()
                                            activeStartMs = max(0L, activeStartMs + deltaMs)
                                            onDragWordMarker(
                                                target.lineIndex,
                                                target.wordIndex,
                                                activeStartMs,
                                                !pushedUndo
                                            )
                                            pushedUndo = true
                                        } else {
                                            val frac = (change.position.x / w).coerceIn(0f, 1f)
                                            onSeekMs((frac * effectiveDurationMs).roundToLong())
                                        }
                                    }
                                )
                            }
                    ) {
                        val w = size.width
                        val h = size.height
                        val centerY = h * 0.56f
                        val waveHeight = h * 0.56f

                        // Time grid lines every 5s (or 2s when zoomed >= 4x)
                        val tickStepMs = if (zoomFactor >= 4f) 2_000L else 5_000L
                        var t = tickStepMs
                        while (t < effectiveDurationMs) {
                            val tx = (t.toFloat() / effectiveDurationMs) * w
                            drawLine(
                                color = StudioOutline.copy(alpha = 0.5f),
                                start = Offset(tx, 0f),
                                end = Offset(tx, h),
                                strokeWidth = 1.5f
                            )
                            t += tickStepMs
                        }

                        // Waveform bars (real audio peaks or discrete baseline guide if silent)
                        val barCount = if (peaks.isNotEmpty()) peaks.size else 96
                        val barStep = w / barCount.toFloat()
                        val barW = max(2f, barStep * 0.58f)
                        val playFrac = (positionMs.toFloat() / effectiveDurationMs.toFloat()).coerceIn(0f, 1f)

                        for (i in 0 until barCount) {
                            val rawPeak = if (peaks.isNotEmpty()) peaks[i] else 0.14f
                            val p = rawPeak.coerceIn(0.06f, 1f)
                            val bh = p * waveHeight
                            val x = i * barStep + (barStep - barW) / 2f
                            val top = centerY - bh / 2f
                            val passed = (i.toFloat() / barCount.toFloat()) <= playFrac
                            drawRoundRect(
                                color = if (passed) ElectricBlue.copy(alpha = 0.7f) else StudioSurfaceHigh,
                                topLeft = Offset(x, top),
                                size = Size(barW, bh),
                                cornerRadius = CornerRadius(2f, 2f)
                            )
                        }

                        // Line boundary markers
                        currentLines.forEachIndexed { idx, line ->
                            if (line.words.any { it.isSynced }) {
                                val lx = (line.startMs.toFloat() / effectiveDurationMs) * w
                                drawLine(
                                    color = VividViolet.copy(alpha = 0.55f),
                                    start = Offset(lx, 0f),
                                    end = Offset(lx, h * 0.35f),
                                    strokeWidth = 2.5f
                                )
                            } else if (idx == currentSelected.lineIndex) {
                                // subtle bottom band placeholder for active unsynced line
                                drawRect(
                                    color = TextMuted.copy(alpha = 0.18f),
                                    topLeft = Offset(0f, h - 10f),
                                    size = Size(w * 0.04f, 6f)
                                )
                            }
                        }

                        // Synced word spans + vertical drag handles
                        currentMarkers.forEach { m ->
                            val sx = (m.startMs.toFloat() / effectiveDurationMs) * w
                            val ex = (m.endMs.toFloat() / effectiveDurationMs) * w
                            val spanW = max(6f, ex - sx)
                            val spanColor = if (m.isSelected) {
                                ElectricCyan.copy(alpha = 0.36f)
                            } else {
                                StudioEmerald.copy(alpha = 0.25f)
                            }
                            drawRoundRect(
                                color = spanColor,
                                topLeft = Offset(sx, 18f),
                                size = Size(spanW, h - 28f),
                                cornerRadius = CornerRadius(4f, 4f)
                            )
                            val handleColor = if (m.isSelected) StudioAmber else StudioEmerald
                            drawLine(
                                color = handleColor,
                                start = Offset(sx, 10f),
                                end = Offset(sx, h - 6f),
                                strokeWidth = if (m.isSelected) 5f else 2.5f
                            )
                            drawCircle(
                                color = handleColor,
                                radius = if (m.isSelected) 8f else 5f,
                                center = Offset(sx, 12f)
                            )
                        }

                        // Playhead
                        val headX = playFrac * w
                        drawLine(
                            color = Color.White,
                            start = Offset(headX, 0f),
                            end = Offset(headX, h),
                            strokeWidth = 3.5f
                        )
                        drawCircle(
                            color = ElectricCyan,
                            radius = 6f,
                            center = Offset(headX, h - 8f)
                        )
                    }
                }
            }

            Text(
                text = "Toca la onda para buscar o seleccionar marca • Arrastra una marca vertical para mover solo esa palabra",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
    }
}
