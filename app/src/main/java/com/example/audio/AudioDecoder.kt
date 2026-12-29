package com.example.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
     */
    suspend fun decodeToPcmCache(
        sourceFile: File,
        pcmCacheFile: File,
        waveformBars: Int = 180
    ): DecodedAudioInfo = withContext(Dispatchers.IO) {
        if (pcmCacheFile.exists() && pcmCacheFile.length() > 4096L) {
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

        // Fast path if already standard 16-bit WAV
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
        val tempFile = File(pcmCacheFile.parentFile, "${pcmCacheFile.name}.tmp")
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
            var srcSampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var srcChannels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var sawInputEOS = false
            var sawOutputEOS = false

            BufferedOutputStream(FileOutputStream(tempFile), 64 * 1024).use { out ->
                val outByteBuf = ByteArray(16384)
                while (!sawOutputEOS) {
                    if (!sawInputEOS) {
                        val inIdx = codec.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEOS = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val newFmt = codec.outputFormat
                            srcSampleRate = newFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            srcChannels = newFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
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
                                    out = out,
                                    scratch = outByteBuf
                                )
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEOS = true
                            }
                        }
                    }
                }
            }

            if (pcmCacheFile.exists()) pcmCacheFile.delete()
            tempFile.renameTo(pcmCacheFile)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            if (tempFile.exists()) tempFile.delete()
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
        return runCatching {
            RandomAccessFile(wavFile, "r").use { raf ->
                if (raf.length() < 44) return false
                val header = ByteArray(44)
                raf.readFully(header)
                val riff = String(header, 0, 4)
                val wave = String(header, 8, 4)
                if (riff != "RIFF" || wave != "WAVE") return false
                val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                val channels = bb.getShort(22).toInt()
                val sampleRate = bb.getInt(24)
                val bitsPerSample = bb.getShort(34).toInt()
                if (bitsPerSample != 16) return false

                BufferedOutputStream(FileOutputStream(pcmOut), 64 * 1024).use { out ->
                    val chunk = ByteArray(16384)
                    val scratch = ByteArray(32768)
                    while (true) {
                        val read = raf.read(chunk)
                        if (read <= 0) break
                        val buf = ByteBuffer.wrap(chunk, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                        writeNormalizedPcmChunk(buf, sampleRate, channels, out, scratch)
                    }
                }
                true
            }
        }.getOrDefault(false)
    }

    private fun writeNormalizedPcmChunk(
        buffer: ByteBuffer,
        srcSampleRate: Int,
        srcChannels: Int,
        out: BufferedOutputStream,
        scratch: ByteArray
    ) {
        val order = buffer.order(ByteOrder.LITTLE_ENDIAN)
        val totalShorts = order.remaining() / 2
        if (totalShorts <= 0 || srcChannels <= 0 || srcSampleRate <= 0) return

        val srcFrames = totalShorts / srcChannels
        val shorts = ShortArray(totalShorts)
        order.asShortBuffer().get(shorts)

        if (srcSampleRate == TARGET_SAMPLE_RATE && srcChannels == TARGET_CHANNELS) {
            var byteIdx = 0
            for (s in shorts) {
                scratch[byteIdx++] = (s.toInt() and 0xFF).toByte()
                scratch[byteIdx++] = ((s.toInt() shr 8) and 0xFF).toByte()
                if (byteIdx >= scratch.size - 4) {
                    out.write(scratch, 0, byteIdx)
                    byteIdx = 0
                }
            }
            if (byteIdx > 0) out.write(scratch, 0, byteIdx)
            return
        }

        // Linear interpolation resampling + mono-to-stereo / multichannel downmix
        val outFrames = ((srcFrames.toLong() * TARGET_SAMPLE_RATE) / srcSampleRate).toInt().coerceAtLeast(1)
        val ratio = srcFrames.toDouble() / outFrames.toDouble()
        var byteIdx = 0
        for (i in 0 until outFrames) {
            val srcPos = i * ratio
            val idx0 = srcPos.toInt().coerceIn(0, srcFrames - 1)
            val idx1 = min(idx0 + 1, srcFrames - 1)
            val frac = (srcPos - idx0).toFloat()

            val l0 = shorts[idx0 * srcChannels].toFloat()
            val r0 = if (srcChannels >= 2) shorts[idx0 * srcChannels + 1].toFloat() else l0
            val l1 = shorts[idx1 * srcChannels].toFloat()
            val r1 = if (srcChannels >= 2) shorts[idx1 * srcChannels + 1].toFloat() else l1

            val left = (l0 + (l1 - l0) * frac).toInt().coerceIn(-32768, 32767)
            val right = (r0 + (r1 - r0) * frac).toInt().coerceIn(-32768, 32767)

            scratch[byteIdx++] = (left and 0xFF).toByte()
            scratch[byteIdx++] = ((left shr 8) and 0xFF).toByte()
            scratch[byteIdx++] = (right and 0xFF).toByte()
            scratch[byteIdx++] = ((right shr 8) and 0xFF).toByte()

            if (byteIdx >= scratch.size - 4) {
                out.write(scratch, 0, byteIdx)
                byteIdx = 0
            }
        }
        if (byteIdx > 0) out.write(scratch, 0, byteIdx)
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
                        i += 4 // sample every stereo frame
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

                // Warm pad chords
                val pad = (
                    0.35 * sin(2.0 * PI * root * sec) +
                    0.22 * sin(2.0 * PI * third * sec) +
                    0.22 * sin(2.0 * PI * fifth * sec)
                ) * 0.45

                // Soft beat pulse every 0.5s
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
        header.putInt(16) // PCM chunk size
        header.putShort(1.toShort()) // AudioFormat PCM = 1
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
