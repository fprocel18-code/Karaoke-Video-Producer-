package com.example.audio

import com.example.model.VocalEffectsConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Stateful real-time & offline vocal DSP processor implementing:
 * - Noise Reduction (adaptive noise gate)
 * - Input Gain (dB)
 * - Bass & Treble Filters + 3-Band EQ (Low/Mid/High)
 * - Dynamics Compressor
 * - Pitch Shifter (dual-head granular delay-line pitch modulation)
 * - Echo / Delay with feedback
 * - Schroeder Multi-Tap Reverb
 */
class VocalDspProcessor(private val sampleRate: Int = 44100) {

    // Filter state (3-band + shelves)
    private var lp1 = 0f
    private var lp2 = 0f
    private var hp1 = 0f
    private var prevIn = 0f

    // Compressor envelope
    private var env = 0f

    // Delay / Echo ring buffer (max 1.5s)
    private val delayBuffer = FloatArray((sampleRate * 1.5f).toInt())
    private var delayWritePos = 0

    // Reverb 4 parallel comb buffers
    private val combLengths = intArrayOf(1557, 1617, 1491, 1422)
    private val combBuffers = Array(combLengths.size) { FloatArray(combLengths[it]) }
    private val combIdx = IntArray(combLengths.size)
    private val combFilterStore = FloatArray(combLengths.size)

    // Pitch shift circular buffer (40ms window)
    private val pitchBufSize = 2048
    private val pitchBuf = FloatArray(pitchBufSize)
    private var pitchWritePos = 0
    private var pitchPhase = 0f

    fun reset() {
        lp1 = 0f
        lp2 = 0f
        hp1 = 0f
        prevIn = 0f
        env = 0f
        delayBuffer.fill(0f)
        delayWritePos = 0
        combBuffers.forEach { it.fill(0f) }
        combIdx.fill(0)
        combFilterStore.fill(0f)
        pitchBuf.fill(0f)
        pitchWritePos = 0
        pitchPhase = 0f
    }

    fun processMonoBuffer(
        samples: FloatArray,
        count: Int,
        config: VocalEffectsConfig,
        effectsBusLevel: Float = 1f,
        effectsMuted: Boolean = false
    ) {
        if (!config.enabled) return

        val gainLin = 10f.pow(config.gainDb / 20f)
        val lowGain = 10f.pow((config.eqLowDb + config.bassFilterDb) / 20f) - 1f
        val midGain = 10f.pow(config.eqMidDb / 20f) - 1f
        val highGain = 10f.pow((config.eqHighDb + config.trebleFilterDb) / 20f) - 1f

        val gateThreshold = config.noiseReduction * 0.045f
        val delaySamples = ((config.delayMs.coerceIn(40, 1200) / 1000f) * sampleRate).toInt()
        val delayFb = config.delayFeedback.coerceIn(0f, 0.78f)
        val echoMix = if (effectsMuted) 0f else config.echoMix.coerceIn(0f, 0.8f) * effectsBusLevel
        val reverbMix = if (effectsMuted) 0f else config.reverbMix.coerceIn(0f, 0.85f) * effectsBusLevel
        val reverbFeedback = 0.65f + (config.reverbRoomSize.coerceIn(0f, 1f) * 0.24f)

        val pitchRatio = if (abs(config.pitchSemitones) > 0.05f) {
            2f.pow(config.pitchSemitones / 12f)
        } else 1f

        val alphaLow = 0.042f // ~300Hz
        val alphaMid = 0.24f  // ~2200Hz

        for (i in 0 until count) {
            var x = samples[i] * gainLin

            // 1. Noise gate
            val absX = abs(x)
            if (config.noiseReduction > 0.01f && absX < gateThreshold) {
                val atten = (absX / (gateThreshold + 1e-6f)).pow(2f)
                x *= atten
            }

            // 2. Pitch shifter (dual-head crossfaded delay line)
            if (pitchRatio != 1f) {
                pitchBuf[pitchWritePos] = x
                val window = 1024f
                val rate = (1f - pitchRatio) / window
                pitchPhase += rate
                if (pitchPhase >= 1f) pitchPhase -= 1f
                if (pitchPhase < 0f) pitchPhase += 1f

                val p2 = (pitchPhase + 0.5f) % 1f
                val d1 = pitchPhase * window
                val d2 = p2 * window

                val s1 = readInterpolated(pitchBuf, pitchWritePos - d1, pitchBufSize)
                val s2 = readInterpolated(pitchBuf, pitchWritePos - d2, pitchBufSize)

                val w1 = 0.5f * (1f - cos(2f * PI.toFloat() * pitchPhase))
                val w2 = 1f - w1
                x = s1 * w1 + s2 * w2
                pitchWritePos = (pitchWritePos + 1) % pitchBufSize
            }

            // 3. 3-band EQ & Bass/Treble shelf
            lp1 += alphaLow * (x - lp1)
            lp2 += alphaMid * (x - lp2)
            val lowBand = lp1
            val midBand = lp2 - lp1
            val highBand = x - lp2
            // Subtle high-pass rumble cleanup if bass filter is negative
            hp1 = 0.992f * (hp1 + x - prevIn)
            prevIn = x
            val baseSignal = if (config.bassFilterDb < -1f) hp1 else x
            x = baseSignal + lowBand * lowGain + midBand * midGain + highBand * highGain

            // 4. Dynamics Compressor
            if (config.compressorAmount > 0.01f) {
                val ax = abs(x)
                env = if (ax > env) env + 0.08f * (ax - env) else env + 0.002f * (ax - env)
                val thresh = 0.25f
                if (env > thresh) {
                    val ratio = 1f + config.compressorAmount * 5f
                    val over = env - thresh
                    val compressed = thresh + over / ratio
                    val makeup = 1f + config.compressorAmount * 0.45f
                    x *= (compressed / (env + 1e-6f)) * makeup
                }
            }

            // 5. Echo / Delay bus
            val readPos = (delayWritePos - delaySamples + delayBuffer.size) % delayBuffer.size
            val delayed = delayBuffer[readPos]
            delayBuffer[delayWritePos] = x + delayed * delayFb
            delayWritePos = (delayWritePos + 1) % delayBuffer.size

            // 6. Schroeder Reverb bus
            var reverbSum = 0f
            if (reverbMix > 0.005f) {
                for (c in combBuffers.indices) {
                    val buf = combBuffers[c]
                    val idx = combIdx[c]
                    val out = buf[idx]
                    combFilterStore[c] = out * 0.72f + combFilterStore[c] * 0.28f
                    buf[idx] = x + combFilterStore[c] * reverbFeedback
                    combIdx[c] = (idx + 1) % buf.size
                    reverbSum += out
                }
                reverbSum *= 0.25f
            }

            val wet = delayed * echoMix + reverbSum * reverbMix
            val mixed = x + wet
            // Soft limiter
            samples[i] = tanh(mixed.toDouble()).toFloat().coerceIn(-0.98f, 0.98f)
        }
    }

    private fun readInterpolated(buf: FloatArray, pos: Float, size: Int): Float {
        var wrapped = pos % size
        if (wrapped < 0f) wrapped += size
        val i0 = wrapped.toInt() % size
        val i1 = (i0 + 1) % size
        val frac = wrapped - wrapped.toInt()
        return buf[i0] + (buf[i1] - buf[i0]) * frac
    }
}
