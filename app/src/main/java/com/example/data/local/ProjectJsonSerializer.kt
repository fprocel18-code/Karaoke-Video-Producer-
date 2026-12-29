package com.example.data.local

import com.example.model.*
import org.json.JSONArray
import org.json.JSONObject

object ProjectJsonSerializer {

    fun lyricsToJson(lyrics: List<LyricLine>): String {
        val arr = JSONArray()
        lyrics.forEach { line ->
            val obj = JSONObject().apply {
                put("id", line.id)
                put("text", line.text)
                put("startMs", line.startMs)
                put("endMs", line.endMs)
                val wordsArr = JSONArray()
                line.words.forEach { w ->
                    wordsArr.put(JSONObject().apply {
                        put("id", w.id)
                        put("text", w.text)
                        put("startMs", w.startMs)
                        put("endMs", w.endMs)
                        put("isSynced", w.isSynced)
                        put("endLocked", w.endLocked)
                    })
                }
                put("words", wordsArr)
            }
            arr.put(obj)
        }
        return arr.toString()
    }

    fun jsonToLyrics(json: String): List<LyricLine> {
        if (json.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                val wordsArr = obj.optJSONArray("words")
                val words = if (wordsArr != null) {
                    (0 until wordsArr.length()).map { wi ->
                        val wo = wordsArr.getJSONObject(wi)
                        val sMs = wo.optLong("startMs")
                        val eMs = wo.optLong("endMs")
                        val synced = if (wo.has("isSynced")) wo.optBoolean("isSynced", true) else (sMs > 0L || eMs > 0L)
                        LyricWord(
                            id = wo.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                            text = wo.optString("text"),
                            startMs = sMs,
                            endMs = eMs,
                            isSynced = synced,
                            endLocked = wo.optBoolean("endLocked", false)
                        )
                    }
                } else emptyList()
                LyricLine(
                    id = obj.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    text = obj.optString("text"),
                    startMs = obj.optLong("startMs"),
                    endMs = obj.optLong("endMs"),
                    words = words
                )
            }
        }.getOrDefault(emptyList())
    }

    fun vocalEffectsToJson(cfg: VocalEffectsConfig): String = JSONObject().apply {
        put("preset", cfg.preset.name)
        put("enabled", cfg.enabled)
        put("gainDb", cfg.gainDb.toDouble())
        put("noiseReduction", cfg.noiseReduction.toDouble())
        put("bassFilterDb", cfg.bassFilterDb.toDouble())
        put("trebleFilterDb", cfg.trebleFilterDb.toDouble())
        put("eqLowDb", cfg.eqLowDb.toDouble())
        put("eqMidDb", cfg.eqMidDb.toDouble())
        put("eqHighDb", cfg.eqHighDb.toDouble())
        put("compressorAmount", cfg.compressorAmount.toDouble())
        put("echoMix", cfg.echoMix.toDouble())
        put("delayMs", cfg.delayMs)
        put("delayFeedback", cfg.delayFeedback.toDouble())
        put("reverbMix", cfg.reverbMix.toDouble())
        put("reverbRoomSize", cfg.reverbRoomSize.toDouble())
        put("pitchSemitones", cfg.pitchSemitones.toDouble())
    }.toString()

    fun jsonToVocalEffects(json: String): VocalEffectsConfig {
        if (json.isBlank()) return VocalEffectsConfig()
        return runCatching {
            val o = JSONObject(json)
            VocalEffectsConfig(
                preset = runCatching { VocalPreset.valueOf(o.optString("preset")) }.getOrDefault(VocalPreset.STUDIO),
                enabled = o.optBoolean("enabled", true),
                gainDb = o.optDouble("gainDb", 2.0).toFloat(),
                noiseReduction = o.optDouble("noiseReduction", 0.25).toFloat(),
                bassFilterDb = o.optDouble("bassFilterDb", 0.0).toFloat(),
                trebleFilterDb = o.optDouble("trebleFilterDb", 2.0).toFloat(),
                eqLowDb = o.optDouble("eqLowDb", 1.0).toFloat(),
                eqMidDb = o.optDouble("eqMidDb", 1.5).toFloat(),
                eqHighDb = o.optDouble("eqHighDb", 2.5).toFloat(),
                compressorAmount = o.optDouble("compressorAmount", 0.4).toFloat(),
                echoMix = o.optDouble("echoMix", 0.12).toFloat(),
                delayMs = o.optInt("delayMs", 240),
                delayFeedback = o.optDouble("delayFeedback", 0.28).toFloat(),
                reverbMix = o.optDouble("reverbMix", 0.22).toFloat(),
                reverbRoomSize = o.optDouble("reverbRoomSize", 0.5).toFloat(),
                pitchSemitones = o.optDouble("pitchSemitones", 0.0).toFloat()
            )
        }.getOrDefault(VocalEffectsConfig())
    }

    fun mixerToJson(cfg: MixerConfig): String = JSONObject().apply {
        put("musicVolume", cfg.musicVolume.toDouble())
        put("voiceVolume", cfg.voiceVolume.toDouble())
        put("effectsBusLevel", cfg.effectsBusLevel.toDouble())
        put("musicMuted", cfg.musicMuted)
        put("voiceMuted", cfg.voiceMuted)
        put("effectsMuted", cfg.effectsMuted)
        put("voiceOffsetMs", cfg.voiceOffsetMs)
        put("mixBalance", cfg.mixBalance.toDouble())
    }.toString()

    fun jsonToMixer(json: String): MixerConfig {
        if (json.isBlank()) return MixerConfig()
        return runCatching {
            val o = JSONObject(json)
            MixerConfig(
                musicVolume = o.optDouble("musicVolume", 0.85).toFloat(),
                voiceVolume = o.optDouble("voiceVolume", 1.0).toFloat(),
                effectsBusLevel = o.optDouble("effectsBusLevel", 1.0).toFloat(),
                musicMuted = o.optBoolean("musicMuted", false),
                voiceMuted = o.optBoolean("voiceMuted", false),
                effectsMuted = o.optBoolean("effectsMuted", false),
                voiceOffsetMs = o.optLong("voiceOffsetMs", 0L),
                mixBalance = o.optDouble("mixBalance", 0.5).toFloat()
            )
        }.getOrDefault(MixerConfig())
    }

    fun playerStyleToJson(s: KaraokePlayerStyle): String = JSONObject().apply {
        put("fontChoice", s.fontChoice.name)
        put("fontSizeSp", s.fontSizeSp.toDouble())
        put("baseColorHex", s.baseColorHex)
        put("highlightColorHex", s.highlightColorHex)
        put("verticalPosition", s.verticalPosition.toDouble())
        put("alignment", s.alignment.name)
        put("lineSpacingDp", s.lineSpacingDp.toDouble())
        put("shadowEnabled", s.shadowEnabled)
        put("outlineEnabled", s.outlineEnabled)
        put("backgroundDimAlpha", s.backgroundDimAlpha.toDouble())
        put("displayMode", s.displayMode.name)
    }.toString()

    fun jsonToPlayerStyle(json: String): KaraokePlayerStyle {
        if (json.isBlank()) return KaraokePlayerStyle()
        return runCatching {
            val o = JSONObject(json)
            KaraokePlayerStyle(
                fontChoice = runCatching { LyricFontChoice.valueOf(o.optString("fontChoice")) }.getOrDefault(LyricFontChoice.SPACE_GROTESK),
                fontSizeSp = o.optDouble("fontSizeSp", 26.0).toFloat(),
                baseColorHex = o.optLong("baseColorHex", 0xFFE2E8F0),
                highlightColorHex = o.optLong("highlightColorHex", 0xFF38BDF8),
                verticalPosition = o.optDouble("verticalPosition", 0.52).toFloat(),
                alignment = runCatching { LyricAlignment.valueOf(o.optString("alignment")) }.getOrDefault(LyricAlignment.CENTER),
                lineSpacingDp = o.optDouble("lineSpacingDp", 14.0).toFloat(),
                shadowEnabled = o.optBoolean("shadowEnabled", true),
                outlineEnabled = o.optBoolean("outlineEnabled", true),
                backgroundDimAlpha = o.optDouble("backgroundDimAlpha", 0.45).toFloat(),
                displayMode = when (val rawMode = o.optString("displayMode")) {
                    "FOCUS" -> LyricDisplayMode.OVERWRITE
                    "TELEPROMPTER", "FULL_SCROLL" -> LyricDisplayMode.SCROLLING
                    else -> runCatching { LyricDisplayMode.valueOf(rawMode) }.getOrDefault(LyricDisplayMode.SCROLLING)
                }
            )
        }.getOrDefault(KaraokePlayerStyle())
    }

    fun videoConfigToJson(v: VideoComposerConfig): String = JSONObject().apply {
        put("backgroundMode", v.backgroundMode.name)
        put("primaryColorHex", v.primaryColorHex)
        put("secondaryColorHex", v.secondaryColorHex)
        put("imagePath", v.imagePath)
        put("videoPath", v.videoPath)
        put("loopVideo", v.loopVideo)
        put("showCoverIntro", v.showCoverIntro)
        put("coverDurationMs", v.coverDurationMs)
        put("introTimingMode", v.introTimingMode.name)
        put("introLeadBeforeLyricsMs", v.introLeadBeforeLyricsMs)
        put("aspectRatio", v.aspectRatio.name)
        put("resolution", v.resolution.name)
        put("fps", v.fps)
    }.toString()

    fun jsonToVideoConfig(json: String): VideoComposerConfig {
        if (json.isBlank()) return VideoComposerConfig()
        return runCatching {
            val o = JSONObject(json)
            VideoComposerConfig(
                backgroundMode = runCatching { VideoBackgroundMode.valueOf(o.optString("backgroundMode")) }.getOrDefault(VideoBackgroundMode.GRADIENT),
                primaryColorHex = o.optLong("primaryColorHex", 0xFF0F172A),
                secondaryColorHex = o.optLong("secondaryColorHex", 0xFF3B0764),
                imagePath = o.optString("imagePath").ifBlank { null },
                videoPath = o.optString("videoPath").ifBlank { null },
                loopVideo = o.optBoolean("loopVideo", true),
                showCoverIntro = o.optBoolean("showCoverIntro", true),
                coverDurationMs = o.optLong("coverDurationMs", 3500L),
                introTimingMode = runCatching { IntroTimingMode.valueOf(o.optString("introTimingMode")) }.getOrDefault(IntroTimingMode.BEFORE_FIRST_LYRIC),
                introLeadBeforeLyricsMs = o.optLong("introLeadBeforeLyricsMs", 4000L),
                aspectRatio = runCatching { AspectRatioPreset.valueOf(o.optString("aspectRatio")) }.getOrDefault(AspectRatioPreset.RATIO_16_9),
                resolution = runCatching { VideoResolutionPreset.valueOf(o.optString("resolution")) }.getOrDefault(VideoResolutionPreset.HD_720),
                fps = o.optInt("fps", 30)
            )
        }.getOrDefault(VideoComposerConfig())
    }

    fun projectToExportJson(project: KaraokeProject): String {
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("app", "Karaoke Studio Pro")
            put("id", project.id)
            put("name", project.name)
            put("artist", project.artist)
            put("album", project.album)
            put("audioPath", project.audioPath)
            put("audioDisplayName", project.audioDisplayName)
            put("durationMs", project.durationMs)
            put("trimStartMs", project.trimStartMs)
            put("trimEndMs", project.trimEndMs)
            put("globalLyricOffsetMs", project.globalLyricOffsetMs)
            put("youtubeUrl", project.youtubeUrl)
            put("coverArtworkPath", project.coverArtworkPath)
            put("activeRecordingId", project.activeRecordingId)
            put("lyrics", JSONArray(lyricsToJson(project.lyrics)))
            put("vocalEffects", JSONObject(vocalEffectsToJson(project.vocalEffects)))
            put("mixer", JSONObject(mixerToJson(project.mixer)))
            put("playerStyle", JSONObject(playerStyleToJson(project.playerStyle)))
            put("videoConfig", JSONObject(videoConfigToJson(project.videoConfig)))
            put("createdAt", project.createdAt)
            put("updatedAt", project.updatedAt)
        }.toString(2)
    }

    private fun confinePath(rawPath: String, allowedRootDir: java.io.File?): String? {
        if (rawPath.isBlank()) return null
        val candidate = java.io.File(rawPath)
        if (!candidate.exists() || !candidate.isFile) return null
        if (allowedRootDir == null) return null
        return runCatching {
            val rootCanonical = allowedRootDir.canonicalPath
            val fileCanonical = candidate.canonicalPath
            if (fileCanonical.startsWith(rootCanonical + java.io.File.separator)) fileCanonical else null
        }.getOrNull()
    }

    fun importProjectFromJson(rawJson: String, allowedRootDir: java.io.File? = null): KaraokeProject? {
        return runCatching {
            val o = JSONObject(rawJson)
            val newId = java.util.UUID.randomUUID().toString()
            val lyricsArr = o.optJSONArray("lyrics")?.toString() ?: "[]"
            val fxObj = o.optJSONObject("vocalEffects")?.toString() ?: "{}"
            val mixerObj = o.optJSONObject("mixer")?.toString() ?: "{}"
            val styleObj = o.optJSONObject("playerStyle")?.toString() ?: "{}"
            val videoObj = o.optJSONObject("videoConfig")?.toString() ?: "{}"
            val parsedVideo = jsonToVideoConfig(videoObj)
            val safeVideo = parsedVideo.copy(
                imagePath = parsedVideo.imagePath?.let { confinePath(it, allowedRootDir) },
                videoPath = parsedVideo.videoPath?.let { confinePath(it, allowedRootDir) }
            )
            KaraokeProject(
                id = newId,
                name = o.optString("name", "Proyecto importado").ifBlank { "Proyecto importado" },
                artist = o.optString("artist", ""),
                album = o.optString("album", ""),
                audioPath = confinePath(o.optString("audioPath"), allowedRootDir),
                audioDisplayName = o.optString("audioDisplayName").ifBlank { null },
                durationMs = o.optLong("durationMs", 0L),
                trimStartMs = o.optLong("trimStartMs", 0L),
                trimEndMs = o.optLong("trimEndMs", 0L),
                globalLyricOffsetMs = o.optLong("globalLyricOffsetMs", 0L),
                youtubeUrl = o.optString("youtubeUrl").ifBlank { null },
                coverArtworkPath = confinePath(o.optString("coverArtworkPath"), allowedRootDir),
                lyrics = jsonToLyrics(lyricsArr),
                vocalEffects = jsonToVocalEffects(fxObj),
                mixer = jsonToMixer(mixerObj),
                playerStyle = jsonToPlayerStyle(styleObj),
                videoConfig = safeVideo,
                createdAt = System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis()
            )
        }.getOrNull()
    }
}
