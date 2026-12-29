package com.example.export

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.example.lyrics.KaraokeLineLayout
import com.example.lyrics.LyricParsers
import com.example.model.KaraokeProject
import com.example.model.LyricAlignment
import com.example.model.LyricDisplayMode
import com.example.model.LyricFontChoice
import com.example.model.RecordingTake
import com.example.model.VideoBackgroundMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

object VideoKaraokeExporter {

    fun isH264EncoderAvailable(): Boolean {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        return list.codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
        }
    }

    suspend fun exportMp4(
        context: Context,
        project: KaraokeProject,
        musicPcm: File?,
        recording: RecordingTake?,
        outputMp4: File,
        onProgress: (Float, String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val videoCfg = project.videoConfig
        val (width, height) = videoCfg.resolution.dimensionsFor(videoCfg.aspectRatio)
        val fps = videoCfg.fps.coerceIn(24, 30)

        val totalDurationMs = when {
            project.trimEndMs > project.trimStartMs -> project.trimEndMs - project.trimStartMs
            project.durationMs > 0L -> project.durationMs
            project.lyrics.isNotEmpty() -> (project.lyrics.maxOf { it.endMs } + 2000L)
            else -> 15_000L
        }.coerceAtLeast(2000L)

        val parentDir = outputMp4.parentFile ?: throw IllegalStateException("Carpeta de salida inválida")
        AudioExporter.ensureDiskSpace(parentDir, 25L * 1024L * 1024L)

        // Step 1: Prepare audio M4A if any audio or vocal exists
        val hasAudio = (musicPcm != null && musicPcm.exists() && musicPcm.length() > 0) ||
            (recording != null && File(recording.filePath).exists())
        val tempAudioM4a = File(outputMp4.parentFile, "tmp_vid_audio_${System.currentTimeMillis()}.m4a")
        if (hasAudio) {
            AudioExporter.exportMixedM4a(
                project = project,
                musicPcm = musicPcm,
                recording = recording,
                vocalOnly = false,
                outputFile = tempAudioM4a
            ) { p, msg ->
                onProgress(p * 0.25f, msg)
            }
        }

        val tempVideoRaw = File(outputMp4.parentFile, "tmp_vid_raw_${System.currentTimeMillis()}.mp4")
        val bgBitmap: Bitmap? = loadBackgroundBitmap(videoCfg.imagePath, width, height)
        var videoRetriever: MediaMetadataRetriever? = null
        var bgVideoDurationMs = 0L
        if (videoCfg.backgroundMode == VideoBackgroundMode.VIDEO_LOOP && !videoCfg.videoPath.isNullOrBlank()) {
            val vf = File(videoCfg.videoPath)
            if (vf.exists()) {
                videoRetriever = MediaMetadataRetriever().apply { setDataSource(vf.absolutePath) }
                bgVideoDurationMs = videoRetriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    ?.toLongOrNull() ?: 5000L
            }
        }

        try {
            encodeKaraokeVideoFrames(
                project = project,
                width = width,
                height = height,
                fps = fps,
                durationMs = totalDurationMs,
                bgBitmap = bgBitmap,
                videoRetriever = videoRetriever,
                bgVideoDurationMs = bgVideoDurationMs,
                outRawMp4 = tempVideoRaw
            ) { p ->
                val base = if (hasAudio) 0.25f else 0f
                val span = if (hasAudio) 0.65f else 0.92f
                onProgress(base + p * span, "Renderizando vídeo karaoke (${width}x${height})...")
            }

            onProgress(0.92f, "Combinando pistas de vídeo y audio...")
            if (hasAudio && tempAudioM4a.exists() && tempAudioM4a.length() > 0) {
                muxVideoAndAudio(tempVideoRaw, tempAudioM4a, outputMp4, fps)
            } else {
                muxVideoAndAudio(tempVideoRaw, null, outputMp4, fps)
            }
            AudioExporter.verifyPlayableMediaFile(outputMp4, requireVideoTrack = true)
            onProgress(1f, "Vídeo MP4 completado")
            outputMp4
        } catch (e: Throwable) {
            outputMp4.delete()
            throw e
        } finally {
            bgBitmap?.recycle()
            runCatching { videoRetriever?.release() }
            tempAudioM4a.delete()
            tempVideoRaw.delete()
        }
    }

    private suspend fun encodeKaraokeVideoFrames(
        project: KaraokeProject,
        width: Int,
        height: Int,
        fps: Int,
        durationMs: Long,
        bgBitmap: Bitmap?,
        videoRetriever: MediaMetadataRetriever?,
        bgVideoDurationMs: Long,
        outRawMp4: File,
        onProgress: (Float) -> Unit
    ) {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, if (width >= 1080) 4_500_000 else 2_500_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(outRawMp4.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var videoTrackIdx = -1

        encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val inputSurface = encoder.createInputSurface()
        encoder.start()

        val totalFrames = max(1, ((durationMs * fps) / 1000L).toInt())
        val info = MediaCodec.BufferInfo()

        val paintBg = Paint(Paint.ANTI_ALIAS_FLAG)
        val paintText = Paint(Paint.ANTI_ALIAS_FLAG)
        val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG)
        val paintHighlight = Paint(Paint.ANTI_ALIAS_FLAG)
        val paintBox = Paint(Paint.ANTI_ALIAS_FLAG)
        val paintSub = Paint(Paint.ANTI_ALIAS_FLAG)

        val style = project.playerStyle
        val videoCfg = project.videoConfig
        val typeface = when (style.fontChoice) {
            LyricFontChoice.JETBRAINS_MONO -> Typeface.MONOSPACE
            LyricFontChoice.SERIF -> Typeface.SERIF
            else -> Typeface.SANS_SERIF
        }

        val scaleFactor = width / 720f
        val baseFontPx = (style.fontSizeSp * 1.45f * scaleFactor).coerceIn(22f, 92f)

        var lastVideoFramePosMs = -1000L
        var cachedVideoFrame: Bitmap? = null

        try {
            for (frameIdx in 0 until totalFrames) {
                coroutineContext.ensureActive()
                val frameLocalMs = (frameIdx * 1000L) / fps
                val songPosMs = project.trimStartMs + frameLocalMs
                val ptsUs = frameLocalMs * 1000L

                val canvas: Canvas = inputSurface.lockCanvas(null)
                try {
                    drawVideoFrame(
                        canvas = canvas,
                        width = width,
                        height = height,
                        project = project,
                        frameLocalMs = frameLocalMs,
                        songPosMs = songPosMs,
                        bgBitmap = bgBitmap,
                        videoFrameProvider = {
                            if (videoRetriever != null && bgVideoDurationMs > 0L) {
                                val targetMs = if (videoCfg.loopVideo) frameLocalMs % bgVideoDurationMs else min(frameLocalMs, bgVideoDurationMs - 33L)
                                if (kotlin.math.abs(targetMs - lastVideoFramePosMs) >= 100L || cachedVideoFrame == null) {
                                    cachedVideoFrame?.recycle()
                                    cachedVideoFrame = videoRetriever.getFrameAtTime(targetMs * 1000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                    lastVideoFramePosMs = targetMs
                                }
                                cachedVideoFrame
                            } else null
                        },
                        typeface = typeface,
                        baseFontPx = baseFontPx,
                        paintBg = paintBg,
                        paintText = paintText,
                        paintStroke = paintStroke,
                        paintHighlight = paintHighlight,
                        paintBox = paintBox,
                        paintSub = paintSub
                    )
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }

                drainEncoder(encoder, muxer, info, endOfStream = false, getTrackIdx = { videoTrackIdx }, setStarted = { idx ->
                    videoTrackIdx = idx
                    muxerStarted = true
                }, isStarted = { muxerStarted })

                if (frameIdx % 4 == 0) {
                    onProgress((frameIdx.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f))
                }
            }

            encoder.signalEndOfInputStream()
            drainEncoder(encoder, muxer, info, endOfStream = true, getTrackIdx = { videoTrackIdx }, setStarted = { idx ->
                videoTrackIdx = idx
                muxerStarted = true
            }, isStarted = { muxerStarted })
        } finally {
            cachedVideoFrame?.recycle()
            runCatching { inputSurface.release() }
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun drawVideoFrame(
        canvas: Canvas,
        width: Int,
        height: Int,
        project: KaraokeProject,
        frameLocalMs: Long,
        songPosMs: Long,
        bgBitmap: Bitmap?,
        videoFrameProvider: () -> Bitmap?,
        typeface: Typeface,
        baseFontPx: Float,
        paintBg: Paint,
        paintText: Paint,
        paintStroke: Paint,
        paintHighlight: Paint,
        paintBox: Paint,
        paintSub: Paint
    ) {
        val cfg = project.videoConfig
        val style = project.playerStyle

        // 1. Background
        when (cfg.backgroundMode) {
            VideoBackgroundMode.SOLID_COLOR -> {
                canvas.drawColor(cfg.primaryColorHex.toInt())
            }
            VideoBackgroundMode.GRADIENT -> {
                paintBg.shader = LinearGradient(
                    0f, 0f, width.toFloat(), height.toFloat(),
                    cfg.primaryColorHex.toInt(),
                    cfg.secondaryColorHex.toInt(),
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paintBg)
                paintBg.shader = null
            }
            VideoBackgroundMode.IMAGE -> {
                if (bgBitmap != null) {
                    drawCenterCropBitmap(canvas, bgBitmap, width, height, paintBg)
                } else {
                    canvas.drawColor(cfg.primaryColorHex.toInt())
                }
            }
            VideoBackgroundMode.VIDEO_LOOP -> {
                val frame = videoFrameProvider()
                if (frame != null) {
                    drawCenterCropBitmap(canvas, frame, width, height, paintBg)
                } else {
                    canvas.drawColor(cfg.primaryColorHex.toInt())
                }
            }
        }

        // Dim overlay
        paintBox.color = Color.argb((style.backgroundDimAlpha.coerceIn(0f, 0.9f) * 255).toInt(), 8, 10, 18)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paintBox)

        // 2. Cover Intro Card controlled by BEFORE_FIRST_LYRIC lead time or FIXED_DURATION
        val introWindow = LyricParsers.resolveIntroWindow(project, songPosMs)
        if (introWindow.shouldShowCover) {
            paintSub.typeface = Typeface.create(typeface, Typeface.BOLD)
            paintSub.textAlign = Paint.Align.CENTER
            var titleSize = baseFontPx * 1.25f
            paintSub.textSize = titleSize
            val maxIntroWidth = width * 0.86f
            while (paintSub.measureText(project.name) > maxIntroWidth && titleSize > baseFontPx * 0.65f) {
                titleSize *= 0.9f
                paintSub.textSize = titleSize
            }
            paintSub.color = style.highlightColorHex.toInt()
            canvas.drawText(project.name, width / 2f, height * 0.45f, paintSub)

            if (project.artist.isNotBlank()) {
                paintSub.typeface = Typeface.create(typeface, Typeface.NORMAL)
                var artistSize = baseFontPx * 0.72f
                paintSub.textSize = artistSize
                while (paintSub.measureText(project.artist) > maxIntroWidth && artistSize > baseFontPx * 0.45f) {
                    artistSize *= 0.9f
                    paintSub.textSize = artistSize
                }
                paintSub.color = style.baseColorHex.toInt()
                canvas.drawText(project.artist, width / 2f, height * 0.56f, paintSub)
            }
            return
        }

        if (introWindow.preRollSecondsLeft > 0) {
            paintSub.typeface = Typeface.create(typeface, Typeface.BOLD)
            paintSub.textAlign = Paint.Align.CENTER
            paintSub.textSize = (baseFontPx * 0.58f).coerceAtLeast(18f)
            paintSub.color = style.highlightColorHex.toInt()
            canvas.drawText("Prepárate • ${introWindow.preRollSecondsLeft}s", width / 2f, height * 0.14f, paintSub)
        }

        // 3. Synchronized Lyrics + Word-by-Word Interpolation
        val lines = project.lyrics
        if (lines.isEmpty()) return
        val activeIdx = LyricParsers.findActiveLineIndex(lines, songPosMs, project.globalLyricOffsetMs)
        val safeCenter = if (activeIdx < 0) 0 else activeIdx
        val centerY = height * style.verticalPosition.coerceIn(0.2f, 0.85f)
        val spacingPx = baseFontPx * 1.35f + style.lineSpacingDp * (width / 720f)

        val pageSize = 4
        val halfBase = (safeCenter / 2) * 2
        val visibleIndices = when (style.displayMode) {
            LyricDisplayMode.OVERWRITE -> listOf(safeCenter)
            LyricDisplayMode.SCROLLING -> listOf(safeCenter - 1, safeCenter, safeCenter + 1)
            LyricDisplayMode.PAGE_BY_PAGE -> {
                val pStart = (safeCenter / pageSize) * pageSize
                (pStart until min(lines.size, pStart + pageSize)).toList()
            }
            LyricDisplayMode.HALF_BY_HALF -> listOf(halfBase, halfBase + 1)
        }.filter { it in lines.indices }

        paintText.typeface = Typeface.create(typeface, Typeface.BOLD)
        paintHighlight.typeface = paintText.typeface
        paintStroke.typeface = paintText.typeface
        paintStroke.style = Paint.Style.STROKE
        paintStroke.strokeWidth = max(2f, baseFontPx * 0.08f)
        paintStroke.color = Color.argb(210, 0, 0, 0)

        val horizontalMargin = width * 0.08f
        var minNextY = baseFontPx

        for ((slotIdx, idx) in visibleIndices.withIndex()) {
            val rel = idx - safeCenter
            val rawY = when (style.displayMode) {
                LyricDisplayMode.OVERWRITE -> centerY
                LyricDisplayMode.SCROLLING -> centerY + rel * spacingPx
                LyricDisplayMode.PAGE_BY_PAGE -> {
                    val top = (centerY - (visibleIndices.size - 1) * spacingPx * 0.42f).coerceAtLeast(baseFontPx)
                    top + slotIdx * spacingPx
                }
                LyricDisplayMode.HALF_BY_HALF -> if (idx % 2 == 0) height * 0.34f else height * 0.68f
            }
            val y = if (style.displayMode == LyricDisplayMode.HALF_BY_HALF || style.displayMode == LyricDisplayMode.OVERWRITE) {
                rawY
            } else {
                max(rawY, minNextY)
            }
            val line = lines[idx]
            val isActive = idx == activeIdx
            val size = if (isActive) baseFontPx else baseFontPx * 0.74f
            val alpha = if (isActive) 255 else 155

            paintText.textSize = size
            paintHighlight.textSize = size
            paintStroke.textSize = size

            val words = if (line.words.isNotEmpty()) line.words else LyricParsers.splitLineIntoWords(line)
            val spaceW = paintText.measureText(" ")
            val wordTexts = if (words.isNotEmpty()) words.map { it.text } else line.text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            val wordWidths = wordTexts.map { paintText.measureText(it) }
            val wordHeights = List(wordTexts.size) { size }
            val layout = KaraokeLineLayout.layoutWrappedWords(
                wordWidths = wordWidths,
                wordHeights = wordHeights,
                spaceWidth = spaceW,
                canvasWidth = width.toFloat(),
                horizontalMargin = horizontalMargin,
                alignment = style.alignment
            )

            if (!isActive || words.isEmpty()) {
                paintText.color = withAlpha(style.baseColorHex.toInt(), alpha)
                layout.placements.forEach { placement ->
                    val wText = wordTexts.getOrNull(placement.wordIndex) ?: return@forEach
                    val wordY = y + placement.yOffset
                    if (style.outlineEnabled) canvas.drawText(wText, placement.x, wordY, paintStroke)
                    canvas.drawText(wText, placement.x, wordY, paintText)
                }
            } else {
                layout.placements.forEach { placement ->
                    val wIdx = placement.wordIndex
                    val wText = wordTexts.getOrNull(wIdx) ?: return@forEach
                    val wordX = placement.x
                    val wordY = y + placement.yOffset
                    val wWidth = placement.width
                    val progress = LyricParsers.computeWordProgress(line, wIdx, songPosMs, project.globalLyricOffsetMs)

                    paintText.color = withAlpha(style.baseColorHex.toInt(), 220)
                    if (style.outlineEnabled) canvas.drawText(wText, wordX, wordY, paintStroke)
                    canvas.drawText(wText, wordX, wordY, paintText)

                    if (progress > 0f) {
                        canvas.save()
                        canvas.clipRect(
                            wordX,
                            wordY - size * 1.2f,
                            wordX + wWidth * progress,
                            wordY + size * 0.4f
                        )
                        paintHighlight.color = withAlpha(style.highlightColorHex.toInt(), 255)
                        canvas.drawText(wText, wordX, wordY, paintHighlight)
                        canvas.restore()
                    }
                }
            }
            minNextY = y + layout.totalHeight + size * 0.35f
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun drawCenterCropBitmap(canvas: Canvas, bmp: Bitmap, dstW: Int, dstH: Int, paint: Paint) {
        val scale = max(dstW.toFloat() / bmp.width, dstH.toFloat() / bmp.height)
        val sw = bmp.width * scale
        val sh = bmp.height * scale
        val left = (dstW - sw) / 2f
        val top = (dstH - sh) / 2f
        canvas.drawBitmap(bmp, null, RectF(left, top, left + sw, top + sh), paint)
    }

    private fun loadBackgroundBitmap(path: String?, reqW: Int, reqH: Int): Bitmap? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        var sample = 1
        while (opts.outWidth / sample > reqW * 2 && opts.outHeight / sample > reqH * 2) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
    }

    private inline fun drainEncoder(
        encoder: MediaCodec,
        muxer: MediaMuxer,
        info: MediaCodec.BufferInfo,
        endOfStream: Boolean,
        getTrackIdx: () -> Int,
        setStarted: (Int) -> Unit,
        isStarted: () -> Boolean
    ) {
        while (true) {
            val outIdx = encoder.dequeueOutputBuffer(info, if (endOfStream) 10_000L else 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!endOfStream) break
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!isStarted()) {
                        val idx = muxer.addTrack(encoder.outputFormat)
                        muxer.start()
                        setStarted(idx)
                    }
                }
                outIdx >= 0 -> {
                    val buf = encoder.getOutputBuffer(outIdx)
                    if (buf != null && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && isStarted()) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(getTrackIdx(), buf, info)
                    }
                    encoder.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                }
            }
        }
    }

    private fun muxVideoAndAudio(videoFile: File, audioFile: File?, outFile: File, fps: Int) {
        val vExt = MediaExtractor()
        val aExt = MediaExtractor()
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        try {
            vExt.setDataSource(videoFile.absolutePath)
            if (audioFile != null && audioFile.exists()) {
                aExt.setDataSource(audioFile.absolutePath)
            }

            var vSrcIdx = -1
            var vMuxIdx = -1
            for (i in 0 until vExt.trackCount) {
                val fmt = vExt.getTrackFormat(i)
                if ((fmt.getString(MediaFormat.KEY_MIME) ?: "").startsWith("video/")) {
                    vSrcIdx = i
                    vMuxIdx = muxer.addTrack(fmt)
                    vExt.selectTrack(i)
                    break
                }
            }

            var aSrcIdx = -1
            var aMuxIdx = -1
            if (audioFile != null && audioFile.exists()) {
                for (i in 0 until aExt.trackCount) {
                    val fmt = aExt.getTrackFormat(i)
                    if ((fmt.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) {
                        aSrcIdx = i
                        aMuxIdx = muxer.addTrack(fmt)
                        aExt.selectTrack(i)
                        break
                    }
                }
            }

            muxer.start()
            val buf = java.nio.ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            val frameStepUs = 1_000_000L / fps.coerceAtLeast(1)

            if (vSrcIdx >= 0) {
                var vFrameIdx = 0L
                while (true) {
                    val size = vExt.readSampleData(buf, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = vFrameIdx * frameStepUs
                    info.flags = if ((vExt.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                        MediaCodec.BUFFER_FLAG_KEY_FRAME
                    } else 0
                    muxer.writeSampleData(vMuxIdx, buf, info)
                    vFrameIdx++
                    vExt.advance()
                }
            }

            if (aSrcIdx >= 0) {
                while (true) {
                    val size = aExt.readSampleData(buf, 0)
                    if (size < 0) break
                    info.offset = 0
                    info.size = size
                    info.presentationTimeUs = aExt.sampleTime.coerceAtLeast(0L)
                    info.flags = 0
                    muxer.writeSampleData(aMuxIdx, buf, info)
                    aExt.advance()
                }
            }
        } finally {
            runCatching { muxer.stop() }
            runCatching { muxer.release() }
            runCatching { vExt.release() }
            runCatching { aExt.release() }
        }
    }
}
