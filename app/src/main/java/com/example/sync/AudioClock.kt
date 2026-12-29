package com.example.sync

/**
 * High-precision playback clock abstraction.
 * Always reports song-timeline milliseconds (independent of playback speed 0.5x / 0.75x / 1.0x)
 * directly from the active audio engine rather than UI frame intervals or wall-clock Date().
 */
interface AudioClock {
    fun currentPositionMs(): Long
    fun durationMs(): Long
    fun playbackSpeed(): Float
    fun isPlaying(): Boolean
    fun play()
    fun pause()
    fun seekToMs(ms: Long)
    fun setSpeed(speed: Float)
    fun playFragment(startMs: Long, endMs: Long, loop: Boolean)
    fun clearFragmentLoop()
}

/**
 * Deterministic AudioClock implementation for unit tests and offline drift verification.
 */
class ManualAudioClock(
    initialDurationMs: Long = 180_000L
) : AudioClock {
    private var totalDurationMs: Long = initialDurationMs
    private var anchorPositionMs: Long = 0L
    private var anchorNanoTime: Long = 0L
    private var speed: Float = 1.0f
    private var playing: Boolean = false
    private var fragmentStartMs: Long? = null
    private var fragmentEndMs: Long? = null
    private var fragmentLoop: Boolean = false
    private var simulatedElapsedNs: Long = 0L

    fun setDurationMs(ms: Long) {
        totalDurationMs = ms.coerceAtLeast(0L)
    }

    /**
     * Advances simulated wall-clock time without calling System.nanoTime() so tests stay
     * 100% deterministic across 1.0x, 0.75x, and 0.5x playback speeds.
     */
    fun advanceWallClockMs(wallMs: Long) {
        if (!playing || wallMs <= 0L) return
        val deltaSongMs = (wallMs * speed).toLong()
        var next = anchorPositionMs + deltaSongMs
        val fEnd = fragmentEndMs
        val fStart = fragmentStartMs ?: 0L
        if (fEnd != null && next >= fEnd) {
            if (fragmentLoop) {
                val span = (fEnd - fStart).coerceAtLeast(1L)
                next = fStart + ((next - fStart) % span)
            } else {
                next = fEnd
                playing = false
            }
        } else if (next >= totalDurationMs) {
            next = totalDurationMs
            playing = false
        }
        anchorPositionMs = next.coerceIn(0L, totalDurationMs)
        simulatedElapsedNs += wallMs * 1_000_000L
    }

    override fun currentPositionMs(): Long = anchorPositionMs

    override fun durationMs(): Long = totalDurationMs

    override fun playbackSpeed(): Float = speed

    override fun isPlaying(): Boolean = playing

    override fun play() {
        playing = true
        anchorNanoTime = simulatedElapsedNs
    }

    override fun pause() {
        playing = false
    }

    override fun seekToMs(ms: Long) {
        anchorPositionMs = ms.coerceIn(0L, totalDurationMs)
        anchorNanoTime = simulatedElapsedNs
    }

    override fun setSpeed(speed: Float) {
        this.speed = speed.coerceIn(0.5f, 1.75f)
    }

    override fun playFragment(startMs: Long, endMs: Long, loop: Boolean) {
        val s = startMs.coerceIn(0L, totalDurationMs)
        val e = endMs.coerceIn(s + 50L, totalDurationMs.coerceAtLeast(s + 50L))
        fragmentStartMs = s
        fragmentEndMs = e
        fragmentLoop = loop
        anchorPositionMs = s
        playing = true
    }

    override fun clearFragmentLoop() {
        fragmentStartMs = null
        fragmentEndMs = null
        fragmentLoop = false
    }
}
