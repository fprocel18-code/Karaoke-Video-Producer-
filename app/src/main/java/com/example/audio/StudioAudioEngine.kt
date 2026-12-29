package com.example.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import com.example.model.MixerConfig
import com.example.model.VocalEffectsConfig
import com.example.service.KaraokePlaybackService
import com.example.sync.AudioClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tanh

data class AudioEngineState(
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val masterVolume: Float = 1.0f,
    val loopSegment: Boolean = false,
    val musicMeter: Float = 0f,
    val voiceMeter: Float = 0f,
    val hasMusicLoaded: Boolean = false,
    val hasVoiceLoaded: Boolean = false,
    val trackTitle: String = "",
    val trackArtist: String = "",
    val isDucked: Boolean = false,
    val lastError: String? = null
)

class StudioAudioEngine(private val context: Context) : AudioClock {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    @Volatile private var playbackGeneration: Long = 0L

    private val _state = MutableStateFlow(AudioEngineState())
    val state: StateFlow<AudioEngineState> = _state.asStateFlow()

    @Volatile private var musicPcmFile: File? = null
    @Volatile private var voiceWavFile: File? = null
    @Volatile private var musicTotalFrames: Long = 0L
    @Volatile private var voiceTotalFrames: Long = 0L
    @Volatile var onMissingPcmRecovery: (() -> Unit)? = null

    @Volatile private var currentFrame: Long = 0L
    @Volatile private var trimStartMs: Long = 0L
    @Volatile private var trimEndMs: Long = 0L
    @Volatile private var fragmentStartMs: Long? = null
    @Volatile private var fragmentEndMs: Long? = null
    @Volatile private var fragmentLoop: Boolean = false
    @Volatile private var clockAnchorPosMs: Long = 0L
    @Volatile private var clockAnchorNanoTime: Long = 0L
    @Volatile private var mixerConfig: MixerConfig = MixerConfig()
    @Volatile private var vocalEffectsConfig: VocalEffectsConfig = VocalEffectsConfig()
    @Volatile private var speed: Float = 1.0f
    @Volatile private var masterVolume: Float = 1.0f
    @Volatile private var focusDuckMultiplier: Float = 1.0f
    @Volatile private var loopSegment: Boolean = false
    @Volatile private var seekRequestedFrame: Long? = null
    @Volatile private var resumeOnFocusGain: Boolean = false
    @Volatile private var noisyReceiverRegistered: Boolean = false

    private val dsp = VocalDspProcessor(AudioDecoder.TARGET_SAMPLE_RATE)
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                resumeOnFocusGain = false
                pause(abandonFocus = true)
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                focusDuckMultiplier = 1.0f
                _state.value = _state.value.copy(isDucked = false)
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    playInternal()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                focusDuckMultiplier = 1.0f
                pause(abandonFocus = true)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = _state.value.isPlaying
                pause(abandonFocus = false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                focusDuckMultiplier = 0.25f
                _state.value = _state.value.copy(isDucked = true)
            }
        }
    }

    fun clearError() {
        if (_state.value.lastError != null) {
            _state.value = _state.value.copy(lastError = null)
        }
    }

    fun loadTracks(
        musicPcm: File?,
        voiceWav: File?,
        trimStart: Long,
        trimEnd: Long,
        title: String = "",
        artist: String = ""
    ) {
        val wasPlaying = _state.value.isPlaying
        pause(abandonFocus = false)
        musicPcmFile = musicPcm?.takeIf { it.exists() && it.length() >= AudioDecoder.BYTES_PER_FRAME }
        voiceWavFile = voiceWav?.takeIf { it.exists() && it.length() > 44 }

        musicTotalFrames = musicPcmFile?.let { it.length() / AudioDecoder.BYTES_PER_FRAME } ?: 0L
        voiceTotalFrames = voiceWavFile?.let { max(0L, (it.length() - 44L) / 2L) } ?: 0L

        val musicDur = (musicTotalFrames * 1000L) / AudioDecoder.TARGET_SAMPLE_RATE
        val voiceDur = (voiceTotalFrames * 1000L) / AudioDecoder.TARGET_SAMPLE_RATE
        val totalDur = max(musicDur, voiceDur)

        trimStartMs = if (totalDur > 200L) trimStart.coerceIn(0L, totalDur - 200L) else 0L
        trimEndMs = if (trimEnd in (trimStartMs + 200L)..totalDur) trimEnd else totalDur
        currentFrame = ((trimStartMs * AudioDecoder.TARGET_SAMPLE_RATE) / 1000L).coerceAtLeast(0L)
        clockAnchorPosMs = trimStartMs
        clockAnchorNanoTime = 0L

        _state.value = _state.value.copy(
            durationMs = totalDur,
            positionMs = trimStartMs,
            hasMusicLoaded = musicPcmFile != null,
            hasVoiceLoaded = voiceWavFile != null,
            trackTitle = title,
            trackArtist = artist,
            musicMeter = 0f,
            voiceMeter = 0f,
            lastError = null
        )
        if (wasPlaying && totalDur > 0) play()
    }

    fun updateTrackMetadata(title: String, artist: String) {
        _state.value = _state.value.copy(trackTitle = title, trackArtist = artist)
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        val dur = _state.value.durationMs
        if (dur <= 200L) {
            trimStartMs = 0L
            trimEndMs = dur
            return
        }
        trimStartMs = startMs.coerceIn(0L, dur - 200L)
        trimEndMs = if (endMs > trimStartMs + 200L) endMs.coerceAtMost(dur) else dur
    }

    fun setLoopSegment(enabled: Boolean) {
        loopSegment = enabled
        _state.value = _state.value.copy(loopSegment = enabled)
    }

    fun updateMixerAndEffects(mixer: MixerConfig, effects: VocalEffectsConfig) {
        mixerConfig = mixer
        vocalEffectsConfig = effects
    }

    override fun setSpeed(speed: Float) {
        this.speed = speed.coerceIn(0.5f, 1.75f)
        if (_state.value.isPlaying) {
            clockAnchorPosMs = currentPositionMs()
            clockAnchorNanoTime = System.nanoTime()
        }
        _state.value = _state.value.copy(playbackSpeed = this.speed)
    }

    override fun currentPositionMs(): Long {
        val dur = _state.value.durationMs
        if (!_state.value.isPlaying) {
            return ((currentFrame * 1000L) / AudioDecoder.TARGET_SAMPLE_RATE).coerceIn(0L, dur)
        }
        val anchorNs = clockAnchorNanoTime
        if (anchorNs <= 0L) {
            return _state.value.positionMs.coerceIn(0L, dur)
        }
        val elapsedMs = ((System.nanoTime() - anchorNs) / 1_000_000.0) * speed
        return (clockAnchorPosMs + elapsedMs.toLong()).coerceIn(0L, dur)
    }

    override fun durationMs(): Long = _state.value.durationMs

    override fun playbackSpeed(): Float = speed

    override fun isPlaying(): Boolean = _state.value.isPlaying

    fun setMasterVolume(vol: Float) {
        masterVolume = vol.coerceIn(0f, 1.5f)
        _state.value = _state.value.copy(masterVolume = masterVolume)
    }

    override fun seekToMs(ms: Long) {
        val dur = _state.value.durationMs
        val clampedMs = ms.coerceIn(0L, dur)
        val targetFrame = (clampedMs * AudioDecoder.TARGET_SAMPLE_RATE) / 1000L
        currentFrame = targetFrame
        seekRequestedFrame = targetFrame
        clockAnchorPosMs = clampedMs
        clockAnchorNanoTime = System.nanoTime()
        _state.value = _state.value.copy(positionMs = clampedMs)
    }

    override fun playFragment(startMs: Long, endMs: Long, loop: Boolean) {
        val dur = _state.value.durationMs
        if (dur <= 0L) return
        val s = startMs.coerceIn(0L, dur)
        val e = endMs.coerceIn(min(dur, s + 80L), dur)
        fragmentStartMs = s
        fragmentEndMs = e
        fragmentLoop = loop
        seekToMs(s)
        if (!_state.value.isPlaying) {
            play()
        }
    }

    override fun clearFragmentLoop() {
        fragmentStartMs = null
        fragmentEndMs = null
        fragmentLoop = false
    }

    override fun play() {
        if (_state.value.isPlaying) return
        val existingMusic = musicPcmFile
        if (existingMusic != null && (!existingMusic.exists() || existingMusic.length() < AudioDecoder.BYTES_PER_FRAME)) {
            musicPcmFile = null
            musicTotalFrames = 0L
            _state.value = _state.value.copy(hasMusicLoaded = false)
            val recovery = onMissingPcmRecovery
            if (recovery != null) {
                recovery.invoke()
            } else {
                _state.value = _state.value.copy(lastError = "La pista de audio temporal fue eliminada. Recargando...")
            }
            return
        }
        val existingVoice = voiceWavFile
        if (existingVoice != null && (!existingVoice.exists() || existingVoice.length() <= 44L)) {
            voiceWavFile = null
            voiceTotalFrames = 0L
            _state.value = _state.value.copy(hasVoiceLoaded = false)
        }
        if (musicPcmFile == null && voiceWavFile == null) {
            val recovery = onMissingPcmRecovery
            if (recovery != null) {
                recovery.invoke()
            } else {
                _state.value = _state.value.copy(lastError = "Aún no hay una pista de audio decodificada lista para reproducir")
            }
            return
        }
        if (_state.value.durationMs <= 0L) {
            _state.value = _state.value.copy(lastError = "La pista de audio tiene duración 0 ms")
            return
        }
        if (!requestAudioFocus()) {
            _state.value = _state.value.copy(lastError = "El sistema denegó el foco de audio")
            return
        }
        playInternal()
    }

    private fun playInternal() {
        if (_state.value.isPlaying) return
        val activeStartMs = fragmentStartMs ?: trimStartMs
        val activeEndMs = fragmentEndMs ?: trimEndMs
        val startLimitMs = activeStartMs.coerceAtLeast(0L)
        val currentMs = (currentFrame * 1000L) / AudioDecoder.TARGET_SAMPLE_RATE
        if (activeEndMs > startLimitMs && currentMs >= activeEndMs - 20L) {
            currentFrame = (startLimitMs * AudioDecoder.TARGET_SAMPLE_RATE) / 1000L
        }
        clockAnchorPosMs = (currentFrame * 1000L) / AudioDecoder.TARGET_SAMPLE_RATE
        clockAnchorNanoTime = System.nanoTime()
        registerBecomingNoisyReceiver()
        _state.value = _state.value.copy(isPlaying = true, lastError = null)
        runCatching { KaraokePlaybackService.startOrUpdate(context) }

        val gen = ++playbackGeneration
        playJob?.cancel()
        playJob = scope.launch {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            runPlaybackLoop(gen)
        }
    }

    override fun pause() {
        pause(abandonFocus = true)
    }

    fun pause(abandonFocus: Boolean = true) {
        playbackGeneration++
        clockAnchorPosMs = currentPositionMs()
        clockAnchorNanoTime = 0L
        _state.value = _state.value.copy(isPlaying = false, musicMeter = 0f, voiceMeter = 0f)
        playJob?.cancel()
        playJob = null
        unregisterBecomingNoisyReceiver()
        if (abandonFocus) {
            resumeOnFocusGain = false
            abandonAudioFocus()
        }
    }

    fun stop() {
        clearFragmentLoop()
        pause(abandonFocus = true)
        val startFrame = (trimStartMs * AudioDecoder.TARGET_SAMPLE_RATE) / 1000L
        currentFrame = startFrame
        clockAnchorPosMs = trimStartMs
        clockAnchorNanoTime = 0L
        _state.value = _state.value.copy(positionMs = trimStartMs, musicMeter = 0f, voiceMeter = 0f)
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        return runCatching {
            val res = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(true)
                    .setOnAudioFocusChangeListener(focusChangeListener)
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(focusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
            res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED || res == AudioManager.AUDIOFOCUS_REQUEST_DELAYED
        }.getOrDefault(true)
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { am.abandonAudioFocusRequest(it) }
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(focusChangeListener)
            }
        }
    }

    private fun registerBecomingNoisyReceiver() {
        if (noisyReceiverRegistered) return
        runCatching {
            ContextCompat.registerReceiver(
                context,
                becomingNoisyReceiver,
                IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            noisyReceiverRegistered = true
        }
    }

    private fun unregisterBecomingNoisyReceiver() {
        if (!noisyReceiverRegistered) return
        runCatching { context.unregisterReceiver(becomingNoisyReceiver) }
        noisyReceiverRegistered = false
    }

    private fun applyTrackSpeed(track: AudioTrack, targetSpeed: Float) {
        runCatching {
            val params = track.playbackParams
            params.speed = targetSpeed.coerceIn(0.5f, 1.75f)
            track.playbackParams = params
        }.onFailure {
            runCatching {
                track.playbackRate = (AudioDecoder.TARGET_SAMPLE_RATE * targetSpeed).toInt()
            }
        }
    }

    private suspend fun runPlaybackLoop(generation: Long) {
        val sampleRate = AudioDecoder.TARGET_SAMPLE_RATE
        val rawMinBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val minBuf = if (rawMinBuf > 0) rawMinBuf else 16384
        val framesPerChunk = 1024
        val bufferBytes = max(minBuf * 2, framesPerChunk * AudioDecoder.BYTES_PER_FRAME * 4)

        var track: AudioTrack? = null
        var musicRaf: RandomAccessFile? = null
        var voiceRaf: RandomAccessFile? = null
        val musicBytes = ByteArray(framesPerChunk * 4)
        val voiceBytes = ByteArray(framesPerChunk * 2)
        val voiceFloat = FloatArray(framesPerChunk)
        val outShorts = ShortArray(framesPerChunk * 2)

        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                throw IllegalStateException("AudioTrack no pudo inicializarse en este dispositivo")
            }

            val currentMusic = musicPcmFile
            if (currentMusic != null && (!currentMusic.exists() || currentMusic.length() < AudioDecoder.BYTES_PER_FRAME)) {
                musicPcmFile = null
                musicTotalFrames = 0L
                _state.value = _state.value.copy(
                    isPlaying = false,
                    hasMusicLoaded = false,
                    musicMeter = 0f,
                    voiceMeter = 0f
                )
                unregisterBecomingNoisyReceiver()
                abandonAudioFocus()
                val recovery = onMissingPcmRecovery
                if (recovery != null) {
                    recovery.invoke()
                } else {
                    _state.value = _state.value.copy(lastError = "El archivo de audio en caché no está disponible. Vuelve a cargar la pista.")
                }
                return
            }

            musicRaf = currentMusic?.let { RandomAccessFile(it, "r") }
            voiceRaf = voiceWavFile?.takeIf { it.exists() && it.length() > 44L }?.let { RandomAccessFile(it, "r") }
            if (musicRaf == null && voiceRaf == null) {
                _state.value = _state.value.copy(isPlaying = false, hasMusicLoaded = false, hasVoiceLoaded = false)
                unregisterBecomingNoisyReceiver()
                abandonAudioFocus()
                onMissingPcmRecovery?.invoke()
                return
            }
            dsp.reset()
            track.play()

            var lastSpeed = speed
            if (abs(lastSpeed - 1.0f) > 0.01f) {
                applyTrackSpeed(track, lastSpeed)
            }

            var frameCursor = currentFrame
            var totalFramesWritten = 0L
            var baseFrameAtStart = frameCursor
            var headOffsetAtSeek = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL

            while (coroutineContext.isActive && generation == playbackGeneration && _state.value.isPlaying) {
                val seekTo = seekRequestedFrame
                if (seekTo != null) {
                    seekRequestedFrame = null
                    frameCursor = seekTo
                    baseFrameAtStart = seekTo
                    totalFramesWritten = 0L
                    dsp.reset()
                    track.pause()
                    track.flush()
                    track.play()
                    headOffsetAtSeek = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                }

                if (abs(speed - lastSpeed) > 0.01f) {
                    lastSpeed = speed
                    applyTrackSpeed(track, lastSpeed)
                }

                val activeStartMs = fragmentStartMs ?: trimStartMs
                val activeEndMs = fragmentEndMs ?: trimEndMs
                val shouldLoop = if (fragmentEndMs != null) fragmentLoop else loopSegment
                val endLimitFrame = if (activeEndMs > 0L) {
                    (activeEndMs * sampleRate) / 1000L
                } else {
                    max(musicTotalFrames, voiceTotalFrames)
                }

                if (frameCursor >= endLimitFrame) {
                    if (shouldLoop) {
                        frameCursor = (activeStartMs * sampleRate) / 1000L
                        baseFrameAtStart = frameCursor
                        totalFramesWritten = 0L
                        clockAnchorPosMs = activeStartMs
                        clockAnchorNanoTime = System.nanoTime()
                        dsp.reset()
                    } else {
                        break
                    }
                }

                val mRead = if (musicRaf != null && frameCursor < musicTotalFrames) {
                    musicRaf.seek(frameCursor * 4L)
                    musicRaf.read(musicBytes).coerceAtLeast(0)
                } else 0

                val mix = mixerConfig
                val voiceOffsetFrames = (mix.voiceOffsetMs * sampleRate) / 1000L
                val vStart = frameCursor - voiceOffsetFrames
                voiceFloat.fill(0f)
                if (voiceRaf != null && vStart + framesPerChunk > 0 && vStart < voiceTotalFrames) {
                    val firstValid = max(0L, vStart)
                    val offsetInChunk = (firstValid - vStart).toInt()
                    val readable = min(framesPerChunk - offsetInChunk, (voiceTotalFrames - firstValid).toInt())
                    if (readable > 0) {
                        voiceRaf.seek(44L + firstValid * 2L)
                        val got = voiceRaf.read(voiceBytes, 0, readable * 2).coerceAtLeast(0)
                        val count = got / 2
                        for (k in 0 until count) {
                            val lo = voiceBytes[k * 2].toInt() and 0xFF
                            val hi = voiceBytes[k * 2 + 1].toInt() shl 8
                            voiceFloat[offsetInChunk + k] = (lo or hi).toShort() / 32768f
                        }
                    }
                }

                if (voiceRaf != null && !mix.voiceMuted) {
                    dsp.processMonoBuffer(
                        samples = voiceFloat,
                        count = framesPerChunk,
                        config = vocalEffectsConfig,
                        effectsBusLevel = mix.effectsBusLevel,
                        effectsMuted = mix.effectsMuted
                    )
                }

                val balMusic = ((1f - mix.mixBalance) * 2f).coerceIn(0f, 1.35f)
                val balVoice = (mix.mixBalance * 2f).coerceIn(0f, 1.35f)
                val effectiveMaster = masterVolume * focusDuckMultiplier
                val mGain = if (mix.musicMuted) 0f else mix.musicVolume * balMusic * effectiveMaster
                val vGain = if (mix.voiceMuted) 0f else mix.voiceVolume * balVoice * effectiveMaster

                var mPeak = 0f
                var vPeak = 0f
                val mFramesRead = mRead / 4

                for (f in 0 until framesPerChunk) {
                    val ml: Float
                    val mr: Float
                    if (f < mFramesRead) {
                        val bIdx = f * 4
                        val sL = ((musicBytes[bIdx].toInt() and 0xFF) or (musicBytes[bIdx + 1].toInt() shl 8)).toShort() / 32768f
                        val sR = ((musicBytes[bIdx + 2].toInt() and 0xFF) or (musicBytes[bIdx + 3].toInt() shl 8)).toShort() / 32768f
                        ml = sL * mGain
                        mr = sR * mGain
                        val p = max(abs(ml), abs(mr))
                        if (p > mPeak) mPeak = p
                    } else {
                        ml = 0f
                        mr = 0f
                    }

                    val v = voiceFloat[f] * vGain
                    if (abs(v) > vPeak) vPeak = abs(v)

                    val outL = tanh((ml + v).toDouble()).toFloat()
                    val outR = tanh((mr + v).toDouble()).toFloat()
                    outShorts[f * 2] = (outL * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                    outShorts[f * 2 + 1] = (outR * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                }

                val writtenShorts = track.write(outShorts, 0, outShorts.size, AudioTrack.WRITE_BLOCKING)
                if (writtenShorts < 0) {
                    throw IllegalStateException("AudioTrack.write devolvió error ($writtenShorts)")
                }

                frameCursor += framesPerChunk
                totalFramesWritten += framesPerChunk
                currentFrame = frameCursor

                val playedHead = (track.playbackHeadPosition.toLong() and 0xFFFFFFFFL) - headOffsetAtSeek
                val actualFrame = if (playedHead in 1..totalFramesWritten) {
                    baseFrameAtStart + playedHead
                } else {
                    frameCursor
                }
                val posMs = (actualFrame * 1000L) / sampleRate
                clockAnchorPosMs = posMs.coerceIn(0L, _state.value.durationMs)
                clockAnchorNanoTime = System.nanoTime()
                _state.value = _state.value.copy(
                    positionMs = clockAnchorPosMs,
                    musicMeter = mPeak.coerceIn(0f, 1f),
                    voiceMeter = vPeak.coerceIn(0f, 1f)
                )
            }

            if (coroutineContext.isActive && generation == playbackGeneration && _state.value.isPlaying) {
                val resetMs = fragmentStartMs ?: trimStartMs
                val startFrame = (resetMs * sampleRate) / 1000L
                currentFrame = startFrame
                clockAnchorPosMs = resetMs
                clockAnchorNanoTime = 0L
                clearFragmentLoop()
                _state.value = _state.value.copy(
                    isPlaying = false,
                    positionMs = resetMs,
                    musicMeter = 0f,
                    voiceMeter = 0f
                )
                unregisterBecomingNoisyReceiver()
                abandonAudioFocus()
            }
        } catch (e: java.io.FileNotFoundException) {
            if (generation == playbackGeneration) {
                musicPcmFile = null
                musicTotalFrames = 0L
                _state.value = _state.value.copy(
                    isPlaying = false,
                    hasMusicLoaded = false,
                    musicMeter = 0f,
                    voiceMeter = 0f
                )
                unregisterBecomingNoisyReceiver()
                abandonAudioFocus()
                val recovery = onMissingPcmRecovery
                if (recovery != null) {
                    recovery.invoke()
                } else {
                    _state.value = _state.value.copy(lastError = "No se encontró el archivo de audio decodificado. Vuelve a importarlo.")
                }
            }
        } catch (e: Exception) {
            if (generation == playbackGeneration) {
                _state.value = _state.value.copy(
                    isPlaying = false,
                    musicMeter = 0f,
                    voiceMeter = 0f,
                    lastError = e.message ?: "Error al reproducir audio"
                )
                unregisterBecomingNoisyReceiver()
                abandonAudioFocus()
            }
        } finally {
            runCatching { track?.stop() }
            runCatching { track?.release() }
            runCatching { musicRaf?.close() }
            runCatching { voiceRaf?.close() }
        }
    }

    fun release() {
        stop()
    }
}
