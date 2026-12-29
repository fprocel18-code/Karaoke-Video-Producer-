package com.example.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class DecodedAudioInfo(
    val pcmFile: File,
    val durationMs: Long,
    val sampleRate: Int,
    val channels: Int,
    val waveformPeaks: List<Float>
)

object AudioDecoder {
    const val TARGET_SAMPLE_RATE = 44100
    const val TARGET_CHANNELS = 2
    const val BYTES_PER_SAMPLE = 2
    const val BYTES_PER_FRAME = TARGET_CHANNELS * BYTES_PER_SAMPLE // 4 bytes

    fun readAudioDurationMs(path: String): Long {
        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(path)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { mmr.release() }
        }
    }

    /**
     * Decodes any Android-supported audio file (MP3, WAV, M4A, AAC, FLAC, OGG) into a standardized
     * 44.1kHz Stereo 16-bit PCM cache file on disk, and returns compact waveform peaks.
     * Supports 16-bit PCM, 32-bit float PCM, 8-bit PCM, arbitrary channel layouts, and RIFF-chunked WAVs.
     */
    suspend fun decodeToPcmCache(
        sourceFile: File,
        pcmCacheFile: File,
        waveformBars: Int = 180
    ): DecodedAudioInfo = withContext(Dispatchers.IO) {
        pcmCacheFile.parentFile?.mkdirs()

        if (pcmCacheFile.exists() && pcmCacheFile.length() >= 4096L) {
            val totalFrames = pcmCacheFile.length() / BYTES_PER_FRAME
            val durMs = (totalFrames * 1000L) / TARGET_SAMPLE_RATE
            val peaks = computeWaveformFromPcmFile(pcmCacheFile, waveformBars)
            return@withContext DecodedAudioInfo(
                pcmFile = pcmCacheFile,
                durationMs = durMs,
                sampleRate = TARGET_SAMPLE_RATE,
                channels = TARGET_CHANNELS,
                waveformPeaks = peaks
            )
        }

        // Fast path if already standard 16-bit PCM WAV (with real RIFF chunk scanner)
        if (sourceFile.extension.equals("wav", ignoreCase = true) && tryCopyWavToPcm(sourceFile, pcmCacheFile)) {
            val totalFrames = pcmCacheFile.length() / BYTES_PER_FRAME
            val durMs = (totalFrames * 1000L) / TARGET_SAMPLE_RATE
            val peaks = computeWaveformFromPcmFile(pcmCacheFile, waveformBars)
            return@withContext DecodedAudioInfo(
                pcmFile = pcmCacheFile,
                durationMs = durMs,
                sampleRate = TARGET_SAMPLE_RATE,
                channels = TARGET_CHANNELS,
                waveformPeaks = peaks
            )
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        val tempFile = File(pcmCacheFile.parentFile, "${pcmCacheFile.name}.${System.nanoTime()}.tmp")
        val scratch = PcmResampleScratch()

        try {
            extractor.setDataSource(sourceFile.absolutePath)
            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = format
                    break
                }
            }
            if (audioTrackIndex < 0 || inputFormat == null) {
                throw IllegalArgumentException("El archivo no contiene una pista de audio compatible")
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)!!
            var srcSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else TARGET_SAMPLE_RATE
            var srcChannels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else TARGET_CHANNELS
            var pcmEncoding = if (inputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                inputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else AudioFormat.ENCODING_PCM_16BIT

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEOS = false
            var sawOutputEOS = false

            BufferedOutputStream(FileOutputStream(tempFile), 256 * 1024).use { out ->
                while (!sawOutputEOS) {
                    coroutineContext.ensureActive()
                    var didWork = false

                    if (!sawInputEOS) {
                        for (feedAttempt in 0 until 4) {
                            val timeoutUs = if (feedAttempt == 0) 1_000L else 0L
                            val inIdx = codec.dequeueInputBuffer(timeoutUs)
                            if (inIdx < 0) break
                            didWork = true
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEOS = true
                                break
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    var drainTimeoutUs = if (didWork) 0L else 1_500L
                    while (!sawOutputEOS) {
                        val outIdx = codec.dequeueOutputBuffer(bufferInfo, drainTimeoutUs)
                        drainTimeoutUs = 0L
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val newFmt = codec.outputFormat
                                if (newFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    srcSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                }
                                if (newFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                }
                                if (newFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                                    pcmEncoding = newFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                }
                            }
                            outIdx >= 0 -> {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null && bufferInfo.size > 0) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    writeNormalizedPcmChunk(
                                        buffer = outBuf,
                                        srcSampleRate = srcSampleRate,
                                        srcChannels = srcChannels,
                                        pcmEncoding = pcmEncoding,
                                        out = out,
                                        scratch = scratch
                                    )
                                }
                                codec.releaseOutputBuffer(outIdx, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    sawOutputEOS = true
                                }
                            }
                            else -> break
                        }
                    }
                }
                out.flush()
            }

            if (!tempFile.exists() || tempFile.length() < BYTES_PER_FRAME) {
                throw IllegalStateException("El decodificador no generó muestras PCM válidas para este archivo")
            }

            if (pcmCacheFile.exists()) pcmCacheFile.delete()
            if (!tempFile.renameTo(pcmCacheFile)) {
                tempFile.inputStream().use { input ->
                    FileOutputStream(pcmCacheFile).use { output ->
                        input.copyTo(output, bufferSize = 64 * 1024)
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            if (tempFile.exists()) tempFile.delete()
        }

        if (!pcmCacheFile.exists() || pcmCacheFile.length() < BYTES_PER_FRAME) {
            throw IllegalStateException("No se pudo guardar la caché PCM del audio")
        }

        val totalFrames = pcmCacheFile.length() / BYTES_PER_FRAME
        val durMs = (totalFrames * 1000L) / TARGET_SAMPLE_RATE
        val peaks = computeWaveformFromPcmFile(pcmCacheFile, waveformBars)
        DecodedAudioInfo(
            pcmFile = pcmCacheFile,
            durationMs = durMs,
            sampleRate = TARGET_SAMPLE_RATE,
            channels = TARGET_CHANNELS,
            waveformPeaks = peaks
        )
    }

    private fun tryCopyWavToPcm(wavFile: File, pcmOut: File): Boolean {
        val tempOut = File(pcmOut.parentFile, "${pcmOut.name}.${System.nanoTime()}.wavtmp")
        val ok = runCatching {
            RandomAccessFile(wavFile, "r").use { raf ->
                val fileLen = raf.length()
                if (fileLen < 44) return@runCatching false
                val riffHeader = ByteArray(12)
                raf.readFully(riffHeader)
                if (String(riffHeader, 0, 4) != "RIFF" || String(riffHeader, 8, 4) != "WAVE") {
                    return@runCatching false
                }

                var audioFormat = 0
                var channels = 0
                var sampleRate = 0
                var bitsPerSample = 0
                var dataOffset = -1L
                var dataSize = 0L

                val chunkHdr = ByteArray(8)
                while (raf.filePointer + 8 <= fileLen) {
                    raf.readFully(chunkHdr)
                    val id = String(chunkHdr, 0, 4)
                    val size = ByteBuffer.wrap(chunkHdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                    val payloadPos = raf.filePointer

                    when (id) {
                        "fmt " -> {
                            if (size < 16 || payloadPos + size > fileLen) return@runCatching false
                            val fmtBytes = ByteArray(min(size, 40L).toInt())
                            raf.readFully(fmtBytes)
                            val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                            audioFormat = bb.getShort(0).toInt() and 0xFFFF
                            channels = bb.getShort(2).toInt() and 0xFFFF
                            sampleRate = bb.getInt(4)
                            bitsPerSample = bb.getShort(14).toInt() and 0xFFFF
                        }
                        "data" -> {
                            dataOffset = payloadPos
                            dataSize = min(size, fileLen - payloadPos)
                            break
                        }
                    }

                    val nextPos = payloadPos + size + (size and 1L)
                    if (nextPos <= payloadPos || nextPos > fileLen) break
                    raf.seek(nextPos)
                }

                // Support standard PCM WAV (format 1, 16-bit) or IEEE float WAV (format 3, 32-bit)
                val encoding = when {
                    audioFormat == 1 && bitsPerSample == 16 -> AudioFormat.ENCODING_PCM_16BIT
                    audioFormat == 3 && bitsPerSample == 32 -> AudioFormat.ENCODING_PCM_FLOAT
                    else -> return@runCatching false
                }
                if (dataOffset < 0 || dataSize < 4L || channels <= 0 || sampleRate <= 0) {
                    return@runCatching false
                }

                raf.seek(dataOffset)
                val scratch = PcmResampleScratch()
                BufferedOutputStream(FileOutputStream(tempOut), 128 * 1024).use { out ->
                    val chunk = ByteArray(64 * 1024)
                    var remaining = dataSize
                    while (remaining > 0) {
                        val toRead = min(remaining, chunk.size.toLong()).toInt()
                        val read = raf.read(chunk, 0, toRead)
                        if (read <= 0) break
                        remaining -= read
                        val buf = ByteBuffer.wrap(chunk, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                        writeNormalizedPcmChunk(buf, sampleRate, channels, encoding, out, scratch)
                    }
                    out.flush()
                }
                tempOut.exists() && tempOut.length() >= BYTES_PER_FRAME
            }
        }.getOrDefault(false)

        if (ok) {
            if (pcmOut.exists()) pcmOut.delete()
            if (!tempOut.renameTo(pcmOut)) {
                runCatching {
                    tempOut.inputStream().use { input ->
                        FileOutputStream(pcmOut).use { output ->
                            input.copyTo(output, bufferSize = 64 * 1024)
                        }
                    }
                }
            }
        }
        if (tempOut.exists()) tempOut.delete()
        return ok && pcmOut.exists() && pcmOut.length() >= BYTES_PER_FRAME
    }

    private class PcmResampleScratch {
        var rawBytes = ByteArray(32 * 1024)
        var outBytes = ByteArray(64 * 1024)
        var shorts = ShortArray(16 * 1024)
        var floats = FloatArray(16 * 1024)

        fun ensureRawBytes(size: Int): ByteArray {
            if (rawBytes.size < size) rawBytes = ByteArray(max(size, rawBytes.size * 2))
            return rawBytes
        }

        fun ensureOutBytes(size: Int): ByteArray {
            if (outBytes.size < size) outBytes = ByteArray(max(size, outBytes.size * 2))
            return outBytes
        }

        fun ensureShorts(size: Int): ShortArray {
            if (shorts.size < size) shorts = ShortArray(max(size, shorts.size * 2))
            return shorts
        }

        fun ensureFloats(size: Int): FloatArray {
            if (floats.size < size) floats = FloatArray(max(size, floats.size * 2))
            return floats
        }
    }

    private fun writeNormalizedPcmChunk(
        buffer: ByteBuffer,
        srcSampleRate: Int,
        srcChannels: Int,
        pcmEncoding: Int,
        out: BufferedOutputStream,
        scratch: PcmResampleScratch
    ) {
        if (srcChannels <= 0 || srcSampleRate <= 0) return
        val order = buffer.order(ByteOrder.LITTLE_ENDIAN)
        val remainingBytes = order.remaining()
        if (remainingBytes <= 0) return

        // Ultra-fast direct copy path when already 44.1kHz Stereo 16-bit PCM
        if (pcmEncoding == AudioFormat.ENCODING_PCM_16BIT &&
            srcSampleRate == TARGET_SAMPLE_RATE &&
            srcChannels == TARGET_CHANNELS
        ) {
            val raw = scratch.ensureRawBytes(remainingBytes)
            order.get(raw, 0, remainingBytes)
            out.write(raw, 0, remainingBytes)
            return
        }

        val totalSamples: Int
        val shortsBuf: ShortArray

        when (pcmEncoding) {
            AudioFormat.ENCODING_PCM_FLOAT -> {
                val floatCount = remainingBytes / 4
                if (floatCount <= 0) return
                val fArr = scratch.ensureFloats(floatCount)
                order.asFloatBuffer().get(fArr, 0, floatCount)
                shortsBuf = scratch.ensureShorts(floatCount)
                for (i in 0 until floatCount) {
                    val v = (fArr[i].coerceIn(-1f, 1f) * 32767f).toInt()
                    shortsBuf[i] = v.toShort()
                }
                totalSamples = floatCount
            }
            AudioFormat.ENCODING_PCM_8BIT -> {
                val byteCount = remainingBytes
                if (byteCount <= 0) return
                val raw = scratch.ensureRawBytes(byteCount)
                order.get(raw, 0, byteCount)
                shortsBuf = scratch.ensureShorts(byteCount)
                for (i in 0 until byteCount) {
                    val unsigned = raw[i].toInt() and 0xFF
                    shortsBuf[i] = ((unsigned - 128) shl 8).toShort()
                }
                totalSamples = byteCount
            }
            else -> { // ENCODING_PCM_16BIT
                val shortCount = remainingBytes / 2
                if (shortCount <= 0) return
                shortsBuf = scratch.ensureShorts(shortCount)
                order.asShortBuffer().get(shortsBuf, 0, shortCount)
                totalSamples = shortCount
            }
        }

        val srcFrames = totalSamples / srcChannels
        if (srcFrames <= 0) return

        // Fast stereo expansion/downmix when sample rate already matches 44.1kHz
        if (srcSampleRate == TARGET_SAMPLE_RATE) {
            val outBytes = scratch.ensureOutBytes(srcFrames * 4)
            var b = 0
            if (srcChannels == 1) {
                for (i in 0 until srcFrames) {
                    val s = shortsBuf[i].toInt()
                    val lo = (s and 0xFF).toByte()
                    val hi = ((s ushr 8) and 0xFF).toByte()
                    outBytes[b++] = lo
                    outBytes[b++] = hi
                    outBytes[b++] = lo
                    outBytes[b++] = hi
                }
            } else {
                for (i in 0 until srcFrames) {
                    val base = i * srcChannels
                    val l = shortsBuf[base].toInt()
                    val r = shortsBuf[base + 1].toInt()
                    outBytes[b++] = (l and 0xFF).toByte()
                    outBytes[b++] = ((l ushr 8) and 0xFF).toByte()
                    outBytes[b++] = (r and 0xFF).toByte()
                    outBytes[b++] = ((r ushr 8) and 0xFF).toByte()
                }
            }
            out.write(outBytes, 0, b)
            return
        }

        // Fast 16.16 fixed-point linear resampling + channel normalization (zero per-sample allocations)
        val outFrames = ((srcFrames.toLong() * TARGET_SAMPLE_RATE) / srcSampleRate).toInt().coerceAtLeast(1)
        val stepFp = ((srcFrames.toLong() shl 16) / outFrames).coerceAtLeast(1L)
        val outBytes = scratch.ensureOutBytes(outFrames * 4)
        val maxFrame = srcFrames - 1

        var posFp = 0L
        var b = 0
        if (srcChannels == 1) {
            for (i in 0 until outFrames) {
                val idx0 = (posFp ushr 16).toInt().coerceAtMost(maxFrame)
                val idx1 = min(idx0 + 1, maxFrame)
                val frac = (posFp and 0xFFFFL).toInt()
                val s0 = shortsBuf[idx0].toInt()
                val s1 = shortsBuf[idx1].toInt()
                val sample = (s0 + (((s1 - s0) * frac) shr 16)).coerceIn(-32768, 32767)
                val lo = (sample and 0xFF).toByte()
                val hi = ((sample ushr 8) and 0xFF).toByte()
                outBytes[b++] = lo
                outBytes[b++] = hi
                outBytes[b++] = lo
                outBytes[b++] = hi
                posFp += stepFp
            }
        } else {
            for (i in 0 until outFrames) {
                val idx0 = (posFp ushr 16).toInt().coerceAtMost(maxFrame)
                val idx1 = min(idx0 + 1, maxFrame)
                val frac = (posFp and 0xFFFFL).toInt()
                val b0 = idx0 * srcChannels
                val b1 = idx1 * srcChannels
                val l0 = shortsBuf[b0].toInt()
                val r0 = shortsBuf[b0 + 1].toInt()
                val l1 = shortsBuf[b1].toInt()
                val r1 = shortsBuf[b1 + 1].toInt()
                val left = (l0 + (((l1 - l0) * frac) shr 16)).coerceIn(-32768, 32767)
                val right = (r0 + (((r1 - r0) * frac) shr 16)).coerceIn(-32768, 32767)
                outBytes[b++] = (left and 0xFF).toByte()
                outBytes[b++] = ((left ushr 8) and 0xFF).toByte()
                outBytes[b++] = (right and 0xFF).toByte()
                outBytes[b++] = ((right ushr 8) and 0xFF).toByte()
                posFp += stepFp
            }
        }
        out.write(outBytes, 0, b)
    }

    fun computeWaveformFromPcmFile(pcmFile: File, bars: Int = 180): List<Float> {
        if (!pcmFile.exists() || pcmFile.length() < BYTES_PER_FRAME) {
            return List(bars) { 0.08f }
        }
        return runCatching {
            RandomAccessFile(pcmFile, "r").use { raf ->
                val totalBytes = raf.length()
                val bytesPerBar = max(BYTES_PER_FRAME.toLong(), totalBytes / bars)
                val sampleWindowBytes = min(bytesPerBar, 4096L).toInt() and 0xFFFC
                val buf = ByteArray(max(4, sampleWindowBytes))
                val peaks = FloatArray(bars)
                var globalMax = 1f

                for (b in 0 until bars) {
                    val pos = (b * bytesPerBar).coerceAtMost(max(0L, totalBytes - buf.size))
                    raf.seek(pos)
                    val read = raf.read(buf)
                    var barPeak = 0
                    var i = 0
                    while (i + 1 < read) {
                        val sample = (buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)
                        val absVal = abs(sample.toShort().toInt())
                        if (absVal > barPeak) barPeak = absVal
                        i += 4
                    }
                    peaks[b] = barPeak.toFloat()
                    if (peaks[b] > globalMax) globalMax = peaks[b]
                }

                peaks.map { (it / globalMax).coerceIn(0.06f, 1f) }
            }
        }.getOrDefault(List(bars) { 0.1f })
    }

    /**
     * Generates a genuine synthesized instrumental practice backing track (warm synth chords + beat)
     * locally in WAV format so users can practice sync/recording even without importing an external MP3.
     */
    suspend fun generatePracticeGuideWav(targetFile: File, durationSec: Int = 24): Long = withContext(Dispatchers.IO) {
        val totalFrames = TARGET_SAMPLE_RATE * durationSec
        val dataBytes = totalFrames * BYTES_PER_FRAME
        val chordRoots = doubleArrayOf(261.63, 196.00, 220.00, 174.61) // C - G - Am - F
        val beatFrames = TARGET_SAMPLE_RATE / 2 // 120 BPM

        BufferedOutputStream(FileOutputStream(targetFile), 64 * 1024).use { out ->
            writeWavHeader(out, dataBytes, TARGET_SAMPLE_RATE, TARGET_CHANNELS, 16)
            val buf = ByteArray(4096)
            var idx = 0
            for (f in 0 until totalFrames) {
                val sec = f.toDouble() / TARGET_SAMPLE_RATE
                val chordIdx = ((sec / 2.0).toInt()) % chordRoots.size
                val root = chordRoots[chordIdx]
                val third = root * 1.25
                val fifth = root * 1.5

                val pad = (
                    0.35 * sin(2.0 * PI * root * sec) +
                    0.22 * sin(2.0 * PI * third * sec) +
                    0.22 * sin(2.0 * PI * fifth * sec)
                ) * 0.45

                val beatPos = f % beatFrames
                val kickEnv = if (beatPos < 4410) {
                    val t = beatPos / 4410.0
                    (1.0 - t) * sin(2.0 * PI * (110.0 - 60.0 * t) * (beatPos.toDouble() / TARGET_SAMPLE_RATE)) * 0.45
                } else 0.0

                val sample = ((pad + kickEnv) * 14000.0).toInt().coerceIn(-32767, 32767)
                val lo = (sample and 0xFF).toByte()
                val hi = ((sample shr 8) and 0xFF).toByte()
                buf[idx++] = lo
                buf[idx++] = hi
                buf[idx++] = lo
                buf[idx++] = hi
                if (idx >= buf.size) {
                    out.write(buf, 0, idx)
                    idx = 0
                }
            }
            if (idx > 0) out.write(buf, 0, idx)
        }
        durationSec * 1000L
    }

    fun writeWavHeader(
        out: java.io.OutputStream,
        pcmDataSizeBytes: Int,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + pcmDataSizeBytes)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1.toShort())
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray())
        header.putInt(pcmDataSizeBytes)
        out.write(header.array())
    }
}
