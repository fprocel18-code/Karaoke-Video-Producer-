package com.example.export

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.StatFs
import com.example.audio.AudioDecoder
import com.example.audio.VocalDspProcessor
import com.example.model.KaraokeProject
import com.example.model.RecordingTake
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tanh

object AudioExporter {

    fun isAacEncoderAvailable(): Boolean {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        return list.codecInfos.any { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_AUDIO_AAC, true) }
        }
    }

    fun ensureDiskSpace(targetDir: File, requiredBytes: Long) {
        targetDir.mkdirs()
        val stat = StatFs(targetDir.absolutePath)
        val avail = stat.availableBytes
        if (avail < requiredBytes) {
            val needMb = (requiredBytes / (1024 * 1024)).coerceAtLeast(1)
            throw IllegalStateException("Espacio insuficiente en almacenamiento (se requieren aprox. ${needMb} MB libres)")
        }
    }

    fun verifyPlayableMediaFile(file: File, requireVideoTrack: Boolean = false) {
        if (!file.exists() || file.length() <= 44L) {
            throw IllegalStateException("El archivo exportado está vacío o incompleto")
        }
        if (file.extension.equals("wav", ignoreCase = true)) {
            RandomAccessFile(file, "r").use { raf ->
                val sig = ByteArray(12)
                raf.readFully(sig)
                if (String(sig, 0, 4) != "RIFF" || String(sig, 8, 4) != "WAVE") {
                    throw IllegalStateException("Cabecera WAV inválida")
                }
            }
            return
        }
        val ext = MediaExtractor()
        try {
            ext.setDataSource(file.absolutePath)
            if (ext.trackCount <= 0) {
                throw IllegalStateException("El contenedor multimedia no contiene pistas válidas")
            }
            if (requireVideoTrack) {
                var hasVideo = false
                for (i in 0 until ext.trackCount) {
                    val mime = ext.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                    if (mime.startsWith("video/")) {
                        hasVideo = true
                        break
                    }
                }
                if (!hasVideo) throw IllegalStateException("El archivo MP4 no contiene pista de vídeo válida")
            }
        } finally {
            runCatching { ext.release() }
        }
    }

    suspend fun exportMixedWav(
        project: KaraokeProject,
        musicPcm: File?,
        recording: RecordingTake?,
        vocalOnly: Boolean,
        outputFile: File,
        onProgress: (Float, String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val sampleRate = AudioDecoder.TARGET_SAMPLE_RATE
        val voiceFile = recording?.filePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 44 }
        val musicFile = if (vocalOnly) null else musicPcm?.takeIf { it.exists() && it.length() > 0 }

        if (musicFile == null && voiceFile == null) {
            throw IllegalStateException("No hay pistas de audio o voz para exportar")
        }

        val musicFrames = musicFile?.let { it.length() / AudioDecoder.BYTES_PER_FRAME } ?: 0L
        val voiceFrames = voiceFile?.let { (it.length() - 44L) / 2L } ?: 0L
        val startFrame = (project.trimStartMs * sampleRate) / 1000L
        val rawEndFrame = if (project.trimEndMs > project.trimStartMs) {
            (project.trimEndMs * sampleRate) / 1000L
        } else {
            max(musicFrames, voiceFrames)
        }
        val totalOutFrames = max(1L, rawEndFrame - startFrame)
        val totalDataBytes = (totalOutFrames * AudioDecoder.BYTES_PER_FRAME).toInt()

        val parentDir = outputFile.parentFile ?: throw IllegalStateException("Carpeta de salida inválida")
        ensureDiskSpace(parentDir, totalDataBytes.toLong() + 4 * 1024 * 1024L)

        val dsp = VocalDspProcessor(sampleRate)
        val mix = project.mixer
        val voiceOffsetFrames = (mix.voiceOffsetMs * sampleRate) / 1000L
        val balMusic = ((1f - mix.mixBalance) * 2f).coerceIn(0f, 1.35f)
        val balVoice = (mix.mixBalance * 2f).coerceIn(0f, 1.35f)
        val mGain = if (vocalOnly || mix.musicMuted) 0f else mix.musicVolume * balMusic
        val vGain = if (mix.voiceMuted && !vocalOnly) 0f else mix.voiceVolume * balVoice

        var musicRaf: RandomAccessFile? = null
        var voiceRaf: RandomAccessFile? = null
        try {
            musicRaf = musicFile?.let { RandomAccessFile(it, "r") }
            voiceRaf = voiceFile?.let { RandomAccessFile(it, "r") }

            BufferedOutputStream(FileOutputStream(outputFile), 64 * 1024).use { out ->
                AudioDecoder.writeWavHeader(out, totalDataBytes, sampleRate, 2, 16)

                val chunkFrames = 2048
                val mBytes = ByteArray(chunkFrames * 4)
                val vBytes = ByteArray(chunkFrames * 2)
                val vFloat = FloatArray(chunkFrames)
                val outBytes = ByteArray(chunkFrames * 4)

                var cursor = 0L
                while (cursor < totalOutFrames) {
                    coroutineContext.ensureActive()
                    val framesThis = min(chunkFrames.toLong(), totalOutFrames - cursor).toInt()
                    val absFrame = startFrame + cursor

                    val mRead = if (musicRaf != null && absFrame < musicFrames) {
                        musicRaf.seek(absFrame * 4L)
                        musicRaf.read(mBytes, 0, framesThis * 4).coerceAtLeast(0)
                    } else 0

                    vFloat.fill(0f)
                    val vStart = absFrame - voiceOffsetFrames
                    if (voiceRaf != null && vStart + framesThis > 0 && vStart < voiceFrames) {
                        val firstValid = max(0L, vStart)
                        val offsetInChunk = (firstValid - vStart).toInt()
                        val readable = min(framesThis - offsetInChunk, (voiceFrames - firstValid).toInt())
                        if (readable > 0) {
                            voiceRaf.seek(44L + firstValid * 2L)
                            val got = voiceRaf.read(vBytes, 0, readable * 2).coerceAtLeast(0)
                            val count = got / 2
                            for (k in 0 until count) {
                                val lo = vBytes[k * 2].toInt() and 0xFF
                                val hi = vBytes[k * 2 + 1].toInt() shl 8
                                vFloat[offsetInChunk + k] = (lo or hi).toShort() / 32768f
                            }
                        }
                    }

                    if (voiceRaf != null) {
                        dsp.processMonoBuffer(
                            samples = vFloat,
                            count = framesThis,
                            config = project.vocalEffects,
                            effectsBusLevel = mix.effectsBusLevel,
                            effectsMuted = mix.effectsMuted
                        )
                    }

                    val mFramesRead = mRead / 4
                    for (f in 0 until framesThis) {
                        val ml: Float
                        val mr: Float
                        if (f < mFramesRead) {
                            val bIdx = f * 4
                            val sL = ((mBytes[bIdx].toInt() and 0xFF) or (mBytes[bIdx + 1].toInt() shl 8)).toShort() / 32768f
                            val sR = ((mBytes[bIdx + 2].toInt() and 0xFF) or (mBytes[bIdx + 3].toInt() shl 8)).toShort() / 32768f
                            ml = sL * mGain
                            mr = sR * mGain
                        } else {
                            ml = 0f
                            mr = 0f
                        }
                        val v = vFloat[f] * vGain
                        val outL = (tanh((ml + v).toDouble()).toFloat() * 32767f).toInt().coerceIn(-32768, 32767)
                        val outR = (tanh((mr + v).toDouble()).toFloat() * 32767f).toInt().coerceIn(-32768, 32767)
                        outBytes[f * 4] = (outL and 0xFF).toByte()
                        outBytes[f * 4 + 1] = ((outL shr 8) and 0xFF).toByte()
                        outBytes[f * 4 + 2] = (outR and 0xFF).toByte()
                        outBytes[f * 4 + 3] = ((outR shr 8) and 0xFF).toByte()
                    }
                    out.write(outBytes, 0, framesThis * 4)
                    cursor += framesThis
                    onProgress((cursor.toFloat() / totalOutFrames.toFloat()).coerceIn(0f, 1f), "Mezclando audio WAV...")
                }
            }
            verifyPlayableMediaFile(outputFile, requireVideoTrack = false)
        } catch (e: Throwable) {
            outputFile.delete()
            throw e
        } finally {
            runCatching { musicRaf?.close() }
            runCatching { voiceRaf?.close() }
        }
        outputFile
    }

    suspend fun exportMixedM4a(
        project: KaraokeProject,
        musicPcm: File?,
        recording: RecordingTake?,
        vocalOnly: Boolean,
        outputFile: File,
        onProgress: (Float, String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val tempWav = File(outputFile.parentFile, "tmp_mix_${System.currentTimeMillis()}.wav")
        try {
            exportMixedWav(project, musicPcm, recording, vocalOnly, tempWav) { p, _ ->
                onProgress(p * 0.45f, "Procesando mezcla y efectos...")
            }
            encodeWavToM4a(tempWav, outputFile) { p ->
                onProgress(0.45f + p * 0.55f, "Codificando audio AAC/M4A...")
            }
            verifyPlayableMediaFile(outputFile, requireVideoTrack = false)
            outputFile
        } catch (e: Throwable) {
            outputFile.delete()
            throw e
        } finally {
            tempWav.delete()
        }
    }

    suspend fun encodeWavToM4a(
        wavFile: File,
        outputM4a: File,
        onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val sampleRate = AudioDecoder.TARGET_SAMPLE_RATE
        val channels = 2
        val totalPcmBytes = max(1L, wavFile.length() - 44L)

        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(outputM4a.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var trackIndex = -1

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            RandomAccessFile(wavFile, "r").use { raf ->
                raf.seek(44L)
                val info = MediaCodec.BufferInfo()
                val chunk = ByteArray(4096)
                var bytesReadTotal = 0L
                var sawInputEOS = false
                var sawOutputEOS = false

                while (!sawOutputEOS) {
                    coroutineContext.ensureActive()
                    if (!sawInputEOS) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            inBuf.clear()
                            val toRead = min(chunk.size, inBuf.capacity())
                            val read = raf.read(chunk, 0, toRead)
                            if (read <= 0) {
                                val ptsUs = ((bytesReadTotal / 4L) * 1_000_000L) / sampleRate
                                codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEOS = true
                            } else {
                                inBuf.put(chunk, 0, read)
                                val ptsUs = ((bytesReadTotal / 4L) * 1_000_000L) / sampleRate
                                codec.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                                bytesReadTotal += read
                                onProgress((bytesReadTotal.toFloat() / totalPcmBytes.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(info, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val outBuf: ByteBuffer? = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && muxerStarted) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                muxer.writeSampleData(trackIndex, outBuf, info)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEOS = true
                            }
                        }
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }
}
