package com.example.model

import java.util.UUID

enum class LyricFontChoice(val displayName: String) {
    SPACE_GROTESK("Space Grotesk"),
    PLUS_JAKARTA("Plus Jakarta Sans"),
    JETBRAINS_MONO("JetBrains Mono"),
    SERIF("Clásica Serif"),
    SANS("Sistema Sans")
}

enum class LyricAlignment(val displayName: String) {
    LEFT("Izquierda"),
    CENTER("Centro"),
    RIGHT("Derecha")
}

enum class LyricDisplayMode(val displayName: String) {
    OVERWRITE("Overwrite"),
    SCROLLING("Scrolling"),
    PAGE_BY_PAGE("Page by Page"),
    HALF_BY_HALF("Half by Half")
}

enum class SyncCaptureMode(val displayName: String) {
    CLASSIC("Clásico (1 toque)"),
    DURATION_HOLD("Duración (mantener)"),
    HYBRID("Híbrido")
}

enum class SyncEngineState(val label: String) {
    IDLE("IDLE"),
    PLAYING("PLAYING"),
    PAUSED("PAUSED"),
    SYNCING("SYNCING"),
    UNDO("UNDO"),
    REDO("REDO"),
    REVIEW("REVIEW"),
    COMPLETED("COMPLETED")
}

enum class VideoBackgroundMode(val displayName: String) {
    SOLID_COLOR("Color sólido"),
    GRADIENT("Degradado"),
    IMAGE("Fotografía"),
    VIDEO_LOOP("Vídeo en bucle")
}

enum class IntroTimingMode(val displayName: String) {
    BEFORE_FIRST_LYRIC("Antes de la 1.ª letra"),
    FIXED_DURATION("Momento exacto")
}

enum class AspectRatioPreset(
    val label: String,
    val ratioWidth: Int,
    val ratioHeight: Int
) {
    RATIO_16_9("16:9", 16, 9),
    RATIO_9_16("9:16", 9, 16),
    RATIO_1_1("1:1", 1, 1),
    RATIO_4_3("4:3", 4, 3)
}

enum class VideoResolutionPreset(
    val label: String,
    val shortEdge: Int
) {
    HD_720("720p", 720),
    FHD_1080("1080p", 1080),
    SD_480("480p", 480);

    fun dimensionsFor(aspect: AspectRatioPreset): Pair<Int, Int> {
        val (w, h) = when (aspect) {
            AspectRatioPreset.RATIO_16_9 -> (shortEdge * 16 / 9) to shortEdge
            AspectRatioPreset.RATIO_9_16 -> shortEdge to (shortEdge * 16 / 9)
            AspectRatioPreset.RATIO_1_1 -> shortEdge to shortEdge
            AspectRatioPreset.RATIO_4_3 -> (shortEdge * 4 / 3) to shortEdge
        }
        // MediaCodec requires dimensions divisible by 16 (or at least 2)
        val alignedW = (w / 16) * 16
        val alignedH = (h / 16) * 16
        return alignedW.coerceAtLeast(256) to alignedH.coerceAtLeast(256)
    }
}

enum class VocalPreset(val displayName: String) {
    NATURAL("Voz natural"),
    DEEP("Voz profunda"),
    BRIGHT("Voz brillante"),
    STUDIO("Voz de estudio"),
    ECHO("Eco"),
    AMBIENT("Voz ambiental"),
    CUSTOM("Personalizado")
}

data class LyricWord(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val isSynced: Boolean = true,
    val endLocked: Boolean = false
)

data class LyricLine(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val words: List<LyricWord> = emptyList()
)

data class VocalEffectsConfig(
    val preset: VocalPreset = VocalPreset.STUDIO,
    val enabled: Boolean = true,
    val gainDb: Float = 2f,
    val noiseReduction: Float = 0.25f,
    val bassFilterDb: Float = 0f,
    val trebleFilterDb: Float = 2f,
    val eqLowDb: Float = 1f,
    val eqMidDb: Float = 1.5f,
    val eqHighDb: Float = 2.5f,
    val compressorAmount: Float = 0.4f,
    val echoMix: Float = 0.12f,
    val delayMs: Int = 240,
    val delayFeedback: Float = 0.28f,
    val reverbMix: Float = 0.22f,
    val reverbRoomSize: Float = 0.5f,
    val pitchSemitones: Float = 0f
) {
    companion object {
        fun fromPreset(preset: VocalPreset): VocalEffectsConfig = when (preset) {
            VocalPreset.NATURAL -> VocalEffectsConfig(
                preset = preset, enabled = true, gainDb = 0f, noiseReduction = 0.15f,
                bassFilterDb = 0f, trebleFilterDb = 0f, eqLowDb = 0f, eqMidDb = 0f, eqHighDb = 0f,
                compressorAmount = 0.15f, echoMix = 0f, delayMs = 200, delayFeedback = 0.1f,
                reverbMix = 0.05f, reverbRoomSize = 0.2f, pitchSemitones = 0f
            )
            VocalPreset.DEEP -> VocalEffectsConfig(
                preset = preset, enabled = true, gainDb = 2f, noiseReduction = 0.25f,
                bassFilterDb = 4f, trebleFilterDb = -1.5f, eqLowDb = 5f, eqMidDb = 1f, eqHighDb = -1f,
                compressorAmount = 0.45f, echoMix = 0.08f, delayMs = 220, delayFeedback = 0.2f,
                reverbMix = 0.25f, reverbRoomSize = 0.6f, pitchSemitones = -1f
            )
            VocalPreset.BRIGHT -> VocalEffectsConfig(
                preset = preset, enabled = true, gainDb = 2f, noiseReduction = 0.2f,
                bassFilterDb = -2f, trebleFilterDb = 5f, eqLowDb = -1f, eqMidDb = 2f, eqHighDb = 5.5f,
                compressorAmount = 0.35f, echoMix = 0.1f, delayMs = 180, delayFeedback = 0.2f,
                reverbMix = 0.18f, reverbRoomSize = 0.4f, pitchSemitones = 0f
            )
            VocalPreset.STUDIO -> VocalEffectsConfig(
                preset = preset, enabled = true, gainDb = 2.5f, noiseReduction = 0.3f,
                bassFilterDb = -1f, trebleFilterDb = 2.5f, eqLowDb = 1f, eqMidDb = 2f, eqHighDb = 3f,
                compressorAmount = 0.55f, echoMix = 0.12f, delayMs = 240, delayFeedback = 0.22f,
                reverbMix = 0.22f, reverbRoomSize = 0.5f, pitchSemitones = 0f
            )
            VocalPreset.ECHO -> VocalEffectsConfig(
                preset = preset, enabled = true, gainDb = 1.5f, noiseReduction = 0.2f,
                bassFilterDb = 0f, trebleFilterDb = 1.5f, eqLowDb = 0f, eqMidDb = 1f, eqHighDb = 2f,
                compressorAmount = 0.3f, echoMix = 0.48f, delayMs = 340, delayFeedback = 0.45f,
                reverbMix = 0.25f, reverbRoomSize = 0.55f, pitchSemitones = 0f
            )
            VocalPreset.AMBIENT -> VocalEffectsConfig(
                preset = preset, enabled = true, gainDb = 1f, noiseReduction = 0.2f,
                bassFilterDb = -1f, trebleFilterDb = 2f, eqLowDb = 0f, eqMidDb = -0.5f, eqHighDb = 3f,
                compressorAmount = 0.4f, echoMix = 0.28f, delayMs = 420, delayFeedback = 0.4f,
                reverbMix = 0.58f, reverbRoomSize = 0.85f, pitchSemitones = 0f
            )
            VocalPreset.CUSTOM -> VocalEffectsConfig(preset = VocalPreset.CUSTOM)
        }
    }
}

data class MixerConfig(
    val musicVolume: Float = 0.85f,
    val voiceVolume: Float = 1.0f,
    val effectsBusLevel: Float = 1.0f,
    val musicMuted: Boolean = false,
    val voiceMuted: Boolean = false,
    val effectsMuted: Boolean = false,
    val voiceOffsetMs: Long = 0L,
    val mixBalance: Float = 0.5f // 0 = all music, 0.5 = balanced, 1 = all voice
)

data class KaraokePlayerStyle(
    val fontChoice: LyricFontChoice = LyricFontChoice.SPACE_GROTESK,
    val fontSizeSp: Float = 26f,
    val baseColorHex: Long = 0xFFE2E8F0,
    val highlightColorHex: Long = 0xFF38BDF8,
    val verticalPosition: Float = 0.52f, // 0.15..0.85
    val alignment: LyricAlignment = LyricAlignment.CENTER,
    val lineSpacingDp: Float = 14f,
    val shadowEnabled: Boolean = true,
    val outlineEnabled: Boolean = true,
    val backgroundDimAlpha: Float = 0.45f,
    val displayMode: LyricDisplayMode = LyricDisplayMode.SCROLLING
)

data class VideoComposerConfig(
    val backgroundMode: VideoBackgroundMode = VideoBackgroundMode.GRADIENT,
    val primaryColorHex: Long = 0xFF0F172A,
    val secondaryColorHex: Long = 0xFF3B0764,
    val imagePath: String? = null,
    val videoPath: String? = null,
    val loopVideo: Boolean = true,
    val showCoverIntro: Boolean = true,
    val coverDurationMs: Long = 3500L,
    val introTimingMode: IntroTimingMode = IntroTimingMode.BEFORE_FIRST_LYRIC,
    val introLeadBeforeLyricsMs: Long = 4000L,
    val aspectRatio: AspectRatioPreset = AspectRatioPreset.RATIO_16_9,
    val resolution: VideoResolutionPreset = VideoResolutionPreset.HD_720,
    val fps: Int = 30
)

data class RecordingTake(
    val id: String = UUID.randomUUID().toString(),
    val projectId: String,
    val name: String,
    val filePath: String,
    val durationMs: Long,
    val songOffsetMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

data class ExportRecord(
    val id: String = UUID.randomUUID().toString(),
    val projectId: String,
    val projectTitle: String,
    val formatLabel: String,
    val mimeType: String,
    val filePath: String,
    val sizeBytes: Long,
    val createdAt: Long = System.currentTimeMillis()
)

data class KaraokeProject(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val artist: String = "",
    val album: String = "",
    val audioPath: String? = null,
    val audioDisplayName: String? = null,
    val durationMs: Long = 0L,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = 0L,
    val globalLyricOffsetMs: Long = 0L,
    val youtubeUrl: String? = null,
    val coverArtworkPath: String? = null,
    val activeRecordingId: String? = null,
    val lyrics: List<LyricLine> = emptyList(),
    val vocalEffects: VocalEffectsConfig = VocalEffectsConfig(),
    val mixer: MixerConfig = MixerConfig(),
    val playerStyle: KaraokePlayerStyle = KaraokePlayerStyle(),
    val videoConfig: VideoComposerConfig = VideoComposerConfig(),
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

data class LrcLibResult(
    val id: Long,
    val trackName: String,
    val artistName: String,
    val albumName: String,
    val durationSec: Double,
    val instrumental: Boolean,
    val plainLyrics: String?,
    val syncedLyrics: String?
)

data class SearchSongResult(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Int,
    val coverUrl: String?,
    val link: String?
)

enum class ExportFormat(
    val title: String,
    val extension: String,
    val mimeType: String,
    val isHeavyProcessing: Boolean
) {
    LRC("LRC estándar", "lrc", "text/plain", false),
    ENHANCED_LRC("Enhanced LRC (palabra por palabra)", "lrc", "text/plain", false),
    SRT("Subtítulos SRT", "srt", "application/x-subrip", false),
    CSV("Tabla CSV", "csv", "text/csv", false),
    TTML("TTML (Timed Text XML)", "ttml", "application/ttml+xml", false),
    SMULE("Formato compatible Smule", "json", "application/json", false),
    WAV_MIX("Audio WAV (Mezcla completa + FX)", "wav", "audio/wav", true),
    WAV_VOCAL("Audio WAV (Solo voz + FX)", "wav", "audio/wav", true),
    M4A_MIX("Audio M4A/AAC (Mezcla completa)", "m4a", "audio/mp4", true),
    M4A_VOCAL("Audio M4A/AAC (Solo voz + FX)", "m4a", "audio/mp4", true),
    MP4_VIDEO("Vídeo Karaoke MP4 (H.264 + AAC)", "mp4", "video/mp4", true)
}

data class ExportProgressState(
    val isRunning: Boolean = false,
    val format: ExportFormat? = null,
    val progress: Float = 0f,
    val statusText: String = "",
    val elapsedMs: Long = 0L,
    val completedFilePath: String? = null,
    val errorMessage: String? = null
)
