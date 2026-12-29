package com.example.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.lyrics.KaraokeLineLayout
import com.example.lyrics.LyricParsers
import com.example.model.*
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.PlusJakartaSansFamily
import com.example.ui.theme.SpaceGroteskFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

@Composable
fun KaraokeStageCanvas(
    project: KaraokeProject,
    positionMs: Long,
    modifier: Modifier = Modifier,
    enforceAspectRatio: Boolean = false
) {
    val style = project.playerStyle
    val videoCfg = project.videoConfig
    val textMeasurer = rememberTextMeasurer()

    // Load photo or first frame of video asynchronously off main thread
    var bgImageBitmap by remember(videoCfg.imagePath, videoCfg.videoPath, videoCfg.backgroundMode) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(videoCfg.imagePath, videoCfg.videoPath, videoCfg.backgroundMode) {
        bgImageBitmap = withContext(Dispatchers.IO) {
            when (videoCfg.backgroundMode) {
                VideoBackgroundMode.IMAGE -> {
                    videoCfg.imagePath?.let { p ->
                        val f = File(p)
                        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath) else null
                    }
                }
                VideoBackgroundMode.VIDEO_LOOP -> {
                    videoCfg.videoPath?.let { p ->
                        val f = File(p)
                        if (f.exists()) {
                            val mmr = MediaMetadataRetriever()
                            try {
                                mmr.setDataSource(f.absolutePath)
                                mmr.getFrameAtTime(0L)
                            } catch (_: Exception) {
                                null
                            } finally {
                                runCatching { mmr.release() }
                            }
                        } else null
                    }
                }
                else -> null
            }
        }
    }

    val fontFamily = when (style.fontChoice) {
        LyricFontChoice.SPACE_GROTESK -> SpaceGroteskFamily
        LyricFontChoice.PLUS_JAKARTA -> PlusJakartaSansFamily
        LyricFontChoice.JETBRAINS_MONO -> JetBrainsMonoFamily
        LyricFontChoice.SERIF -> FontFamily.Serif
        LyricFontChoice.SANS -> FontFamily.SansSerif
    }

    val containerModifier = if (enforceAspectRatio) {
        val ratio = videoCfg.aspectRatio.ratioWidth.toFloat() / videoCfg.aspectRatio.ratioHeight.toFloat()
        modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(16.dp))
    } else {
        modifier.fillMaxSize()
    }

    Box(modifier = containerModifier.background(Color.Black)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // 1. Background fill
            when (videoCfg.backgroundMode) {
                VideoBackgroundMode.SOLID_COLOR -> {
                    drawRect(Color(videoCfg.primaryColorHex))
                }
                VideoBackgroundMode.GRADIENT -> {
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(videoCfg.primaryColorHex), Color(videoCfg.secondaryColorHex)),
                            start = Offset.Zero,
                            end = Offset(w, h)
                        )
                    )
                }
                VideoBackgroundMode.IMAGE, VideoBackgroundMode.VIDEO_LOOP -> {
                    val bmp = bgImageBitmap
                    if (bmp != null) {
                        val imgBmp = bmp.asImageBitmap()
                        val scale = max(w / bmp.width.toFloat(), h / bmp.height.toFloat())
                        val dw = (bmp.width * scale).toInt()
                        val dh = (bmp.height * scale).toInt()
                        val ox = ((w - dw) / 2f).toInt()
                        val oy = ((h - dh) / 2f).toInt()
                        drawImage(
                            image = imgBmp,
                            dstOffset = IntOffset(ox, oy),
                            dstSize = IntSize(dw, dh)
                        )
                    } else {
                        drawRect(
                            brush = Brush.linearGradient(
                                listOf(Color(videoCfg.primaryColorHex), Color(videoCfg.secondaryColorHex))
                            )
                        )
                    }
                }
            }

            // Dim overlay for readability
            drawRect(Color.Black.copy(alpha = style.backgroundDimAlpha.coerceIn(0f, 0.85f)))

            // 2. Cover card intro controlled by BEFORE_FIRST_LYRIC lead time or FIXED_DURATION
            val introWindow = LyricParsers.resolveIntroWindow(project, positionMs)
            if (introWindow.shouldShowCover) {
                val maxIntroW = (w * 0.88f).toInt().coerceAtLeast(80)
                val titleRes = textMeasurer.measure(
                    text = project.name,
                    constraints = Constraints(maxWidth = maxIntroW),
                    style = TextStyle(
                        fontFamily = fontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = (style.fontSizeSp * 1.1f).sp,
                        textAlign = TextAlign.Center,
                        color = Color(style.highlightColorHex)
                    )
                )
                val artistRes = if (project.artist.isNotBlank()) {
                    textMeasurer.measure(
                        text = project.artist,
                        constraints = Constraints(maxWidth = maxIntroW),
                        style = TextStyle(
                            fontFamily = fontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = (style.fontSizeSp * 0.72f).sp,
                            textAlign = TextAlign.Center,
                            color = Color(style.baseColorHex)
                        )
                    )
                } else null
                val blockH = titleRes.size.height + (artistRes?.let { it.size.height + 14f } ?: 0f)
                val startY = ((h - blockH) / 2f).coerceAtLeast(16f)
                drawText(
                    textLayoutResult = titleRes,
                    topLeft = Offset(((w - titleRes.size.width) / 2f).coerceAtLeast(8f), startY)
                )
                if (artistRes != null) {
                    drawText(
                        textLayoutResult = artistRes,
                        topLeft = Offset(((w - artistRes.size.width) / 2f).coerceAtLeast(8f), startY + titleRes.size.height + 14f)
                    )
                }
                return@Canvas
            }

            if (introWindow.preRollSecondsLeft > 0) {
                val cueRes = textMeasurer.measure(
                    text = "Prepárate • ${introWindow.preRollSecondsLeft}s",
                    style = TextStyle(
                        fontFamily = fontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = (style.fontSizeSp * 0.56f).coerceIn(11f, 18f).sp,
                        color = Color(style.highlightColorHex)
                    )
                )
                drawText(
                    textLayoutResult = cueRes,
                    topLeft = Offset((w - cueRes.size.width) / 2f, (h * 0.12f).coerceAtLeast(12f))
                )
            }

            // 3. Synchronized Lyrics
            val lines = project.lyrics
            if (lines.isEmpty()) {
                val emptyRes = textMeasurer.measure(
                    text = "Sin letras sincronizadas todavía",
                    style = TextStyle(
                        fontFamily = fontFamily,
                        fontSize = 16.sp,
                        color = Color.White.copy(alpha = 0.6f)
                    )
                )
                drawText(
                    emptyRes,
                    topLeft = Offset((w - emptyRes.size.width) / 2f, (h - emptyRes.size.height) / 2f)
                )
                return@Canvas
            }

            val activeIdx = LyricParsers.findActiveLineIndex(lines, positionMs, project.globalLyricOffsetMs)
            val centerIdx = if (activeIdx < 0) 0 else activeIdx
            val pageSize = 4
            val halfPairBase = (centerIdx / 2) * 2
            val indicesToDraw = when (style.displayMode) {
                LyricDisplayMode.OVERWRITE -> listOf(centerIdx)
                LyricDisplayMode.SCROLLING -> (-1..2).map { centerIdx + it }
                LyricDisplayMode.PAGE_BY_PAGE -> {
                    val pageStart = (centerIdx / pageSize) * pageSize
                    (pageStart until minOf(lines.size, pageStart + pageSize)).toList()
                }
                LyricDisplayMode.HALF_BY_HALF -> listOf(halfPairBase, halfPairBase + 1)
            }.filter { it in lines.indices }

            val anchorY = h * style.verticalPosition.coerceIn(0.2f, 0.85f)
            val scaleAdjust = if (enforceAspectRatio) (w / 420f).coerceIn(0.55f, 1.35f) else 1f
            val activeSizeSp = (style.fontSizeSp * scaleAdjust).coerceIn(13f, 44f)
            val stepY = activeSizeSp * 2.4f + style.lineSpacingDp * scaleAdjust
            val horizontalMargin = (w * 0.06f).coerceAtLeast(16f)
            val maxLineWidthPx = (w - horizontalMargin * 2f).coerceAtLeast(60f).toInt()
            val composeTextAlign = when (style.alignment) {
                LyricAlignment.LEFT -> TextAlign.Start
                LyricAlignment.CENTER -> TextAlign.Center
                LyricAlignment.RIGHT -> TextAlign.End
            }

            var minNextLineY = 16f

            for ((slotIdx, idx) in indicesToDraw.withIndex()) {
                val rel = idx - centerIdx
                val baseLineY = when (style.displayMode) {
                    LyricDisplayMode.OVERWRITE -> anchorY
                    LyricDisplayMode.SCROLLING -> anchorY + rel * stepY
                    LyricDisplayMode.PAGE_BY_PAGE -> {
                        val blockTop = (anchorY - (indicesToDraw.size - 1) * stepY * 0.42f).coerceAtLeast(24f)
                        blockTop + slotIdx * stepY
                    }
                    LyricDisplayMode.HALF_BY_HALF -> {
                        if (idx % 2 == 0) (h * 0.30f).coerceAtLeast(24f) else (h * 0.64f).coerceAtMost(h - 40f)
                    }
                }
                val lineY = if (style.displayMode == LyricDisplayMode.HALF_BY_HALF || style.displayMode == LyricDisplayMode.OVERWRITE) {
                    baseLineY
                } else {
                    max(baseLineY, minNextLineY)
                }
                if (lineY < 16f || lineY > h - 24f) continue

                val line = lines[idx]
                val isActive = idx == activeIdx
                val lineFontSp = if (isActive) activeSizeSp else activeSizeSp * 0.72f
                val alpha = if (isActive) 1f else if (style.displayMode == LyricDisplayMode.HALF_BY_HALF || kotlin.math.abs(rel) <= 1) 0.62f else 0.35f

                val words = if (line.words.isNotEmpty()) line.words else LyricParsers.splitLineIntoWords(line)
                val fullText = if (words.isNotEmpty()) words.joinToString(" ") { it.text } else line.text
                val baseShadow = if (style.shadowEnabled) {
                    Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(2f, 3f), blurRadius = 6f)
                } else null

                if (!isActive || words.isEmpty()) {
                    val baseRes = textMeasurer.measure(
                        text = fullText,
                        constraints = Constraints(maxWidth = maxLineWidthPx),
                        style = TextStyle(
                            fontFamily = fontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = lineFontSp.sp,
                            textAlign = composeTextAlign,
                            color = Color(style.baseColorHex).copy(alpha = alpha),
                            shadow = baseShadow
                        )
                    )
                    val lineStartX = when (style.alignment) {
                        LyricAlignment.LEFT -> horizontalMargin
                        LyricAlignment.CENTER -> ((w - baseRes.size.width) / 2f).coerceAtLeast(horizontalMargin)
                        LyricAlignment.RIGHT -> (w - horizontalMargin - baseRes.size.width).coerceAtLeast(horizontalMargin)
                    }
                    if (style.outlineEnabled) {
                        val outlineRes = textMeasurer.measure(
                            text = fullText,
                            constraints = Constraints(maxWidth = maxLineWidthPx),
                            style = TextStyle(
                                fontFamily = fontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = lineFontSp.sp,
                                textAlign = composeTextAlign,
                                color = Color.Black.copy(alpha = 0.85f * alpha),
                                drawStyle = Stroke(width = 4f, join = StrokeJoin.Round)
                            )
                        )
                        drawText(outlineRes, topLeft = Offset(lineStartX, lineY))
                    }
                    drawText(baseRes, topLeft = Offset(lineStartX, lineY))
                    minNextLineY = lineY + baseRes.size.height + (style.lineSpacingDp * scaleAdjust).coerceAtLeast(10f)
                } else {
                    // Word-by-word progressive sweep with clean multi-row wrapping
                    val spaceRes = textMeasurer.measure(
                        text = " ",
                        style = TextStyle(
                            fontFamily = fontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = lineFontSp.sp
                        )
                    )
                    val measuredBases = ArrayList<TextLayoutResult>(words.size)
                    val measuredOutlines = ArrayList<TextLayoutResult?>(words.size)
                    val measuredHighlights = ArrayList<TextLayoutResult>(words.size)
                    val wordWidths = ArrayList<Float>(words.size)
                    val wordHeights = ArrayList<Float>(words.size)

                    words.forEach { word ->
                        val wOutline = if (style.outlineEnabled) {
                            textMeasurer.measure(
                                text = word.text,
                                style = TextStyle(
                                    fontFamily = fontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = lineFontSp.sp,
                                    color = Color.Black.copy(alpha = 0.9f),
                                    drawStyle = Stroke(width = 4f, join = StrokeJoin.Round)
                                )
                            )
                        } else null
                        val wBase = textMeasurer.measure(
                            text = word.text,
                            style = TextStyle(
                                fontFamily = fontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = lineFontSp.sp,
                                color = Color(style.baseColorHex),
                                shadow = baseShadow
                            )
                        )
                        val wHighlight = textMeasurer.measure(
                            text = word.text,
                            style = TextStyle(
                                fontFamily = fontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = lineFontSp.sp,
                                color = Color(style.highlightColorHex)
                            )
                        )
                        measuredOutlines.add(wOutline)
                        measuredBases.add(wBase)
                        measuredHighlights.add(wHighlight)
                        wordWidths.add(wBase.size.width.toFloat())
                        wordHeights.add(wBase.size.height.toFloat())
                    }

                    val layout = KaraokeLineLayout.layoutWrappedWords(
                        wordWidths = wordWidths,
                        wordHeights = wordHeights,
                        spaceWidth = spaceRes.size.width.toFloat(),
                        canvasWidth = w,
                        horizontalMargin = horizontalMargin,
                        alignment = style.alignment
                    )

                    val adjustedLineY = if (style.displayMode == LyricDisplayMode.OVERWRITE && layout.rowCount > 1) {
                        (lineY - (layout.totalHeight - layout.rowHeight) * 0.5f).coerceAtLeast(16f)
                    } else lineY

                    layout.placements.forEach { placement ->
                        val wIdx = placement.wordIndex
                        val wordX = placement.x
                        val wordY = adjustedLineY + placement.yOffset
                        if (wordY > h - 12f || wordY + placement.height < 0f) return@forEach

                        val progress = LyricParsers.computeWordProgress(
                            line, wIdx, positionMs, project.globalLyricOffsetMs
                        )
                        measuredOutlines[wIdx]?.let { outlineRes ->
                            drawText(outlineRes, topLeft = Offset(wordX, wordY))
                        }
                        drawText(measuredBases[wIdx], topLeft = Offset(wordX, wordY))

                        if (progress > 0f) {
                            val clipRight = wordX + (placement.width * progress)
                            clipRect(
                                left = wordX,
                                top = wordY - 4f,
                                right = clipRight,
                                bottom = wordY + placement.height + 6f
                            ) {
                                drawText(measuredHighlights[wIdx], topLeft = Offset(wordX, wordY))
                            }
                        }
                    }

                    minNextLineY = adjustedLineY + layout.totalHeight + (style.lineSpacingDp * scaleAdjust).coerceAtLeast(10f)
                }
            }
        }
    }
}
