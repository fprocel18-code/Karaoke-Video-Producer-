package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurfaceHigh
import com.example.ui.theme.StudioSurfaceVariant
import com.example.ui.theme.VividViolet
import kotlin.math.max

@Composable
fun InteractiveWaveformView(
    peaks: List<Float>,
    positionMs: Long,
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    onSeekMs: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(StudioSurfaceVariant)
            .border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
    ) {
        if (peaks.isEmpty() || durationMs <= 0L) {
            Text(
                text = "Importa una canción o genera una pista guía para visualizar la onda",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.Center)
            )
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(durationMs) {
                        detectTapGestures { offset ->
                            val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                            onSeekMs((frac * durationMs).toLong())
                        }
                    }
                    .pointerInput(durationMs) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                            onSeekMs((frac * durationMs).toLong())
                        }
                    }
            ) {
                val w = size.width
                val h = size.height
                val centerY = h / 2f
                val progressFrac = (positionMs.toFloat() / max(1L, durationMs).toFloat()).coerceIn(0f, 1f)
                val trimStartFrac = (trimStartMs.toFloat() / max(1L, durationMs).toFloat()).coerceIn(0f, 1f)
                val trimEndFrac = if (trimEndMs > trimStartMs) {
                    (trimEndMs.toFloat() / max(1L, durationMs).toFloat()).coerceIn(0f, 1f)
                } else 1f

                // Shaded excluded trim regions
                if (trimStartFrac > 0.005f) {
                    drawRect(
                        color = Color.Black.copy(alpha = 0.45f),
                        topLeft = Offset.Zero,
                        size = Size(w * trimStartFrac, h)
                    )
                }
                if (trimEndFrac < 0.995f) {
                    drawRect(
                        color = Color.Black.copy(alpha = 0.45f),
                        topLeft = Offset(w * trimEndFrac, 0f),
                        size = Size(w * (1f - trimEndFrac), h)
                    )
                }

                // Waveform bars
                val barCount = peaks.size
                val step = w / barCount.toFloat()
                val barWidth = max(2f, step * 0.62f)
                val activeBrush = Brush.verticalGradient(listOf(ElectricCyan, ElectricBlue, VividViolet))
                val inactiveColor = StudioSurfaceHigh.copy(alpha = 0.9f)

                for (i in 0 until barCount) {
                    val barFrac = i.toFloat() / barCount.toFloat()
                    val peak = peaks[i].coerceIn(0.06f, 1f)
                    val barH = peak * (h * 0.78f)
                    val x = i * step + (step - barWidth) / 2f
                    val top = centerY - barH / 2f

                    if (barFrac <= progressFrac) {
                        drawRoundRect(
                            brush = activeBrush,
                            topLeft = Offset(x, top),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(3f, 3f)
                        )
                    } else {
                        drawRoundRect(
                            color = inactiveColor,
                            topLeft = Offset(x, top),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(3f, 3f)
                        )
                    }
                }

                // Trim A & B markers
                drawLine(
                    color = StudioAmber,
                    start = Offset(w * trimStartFrac, 0f),
                    end = Offset(w * trimStartFrac, h),
                    strokeWidth = 3f
                )
                drawLine(
                    color = StudioAmber,
                    start = Offset(w * trimEndFrac, 0f),
                    end = Offset(w * trimEndFrac, h),
                    strokeWidth = 3f
                )

                // Playhead line
                val headX = w * progressFrac
                drawLine(
                    color = Color.White,
                    start = Offset(headX, 0f),
                    end = Offset(headX, h),
                    strokeWidth = 4f
                )
                drawCircle(
                    color = ElectricCyan,
                    radius = 7f,
                    center = Offset(headX, 10f)
                )
            }
        }
    }
}
