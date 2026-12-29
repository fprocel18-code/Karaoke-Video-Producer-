package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.audio.AudioDecoder
import com.example.audio.StudioAudioEngine
import com.example.audio.VocalDspProcessor
import com.example.data.local.ProjectFileStorage
import com.example.data.local.ProjectJsonSerializer
import com.example.export.AudioExporter
import com.example.lyrics.KaraokeLineLayout
import com.example.lyrics.LyricParsers
import com.example.model.KaraokeProject
import com.example.model.LyricAlignment
import com.example.model.LyricLine
import com.example.model.LyricWord
import com.example.model.VideoComposerConfig
import com.example.model.VocalEffectsConfig
import com.example.model.VocalPreset
import com.example.ui.components.extractYouTubeVideoId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KaraokeStudioUnitTests {

    @Test
    fun `parse and export standard and enhanced LRC with word interpolation`() {
        val enhanced = "[00:12.00]<00:12.00>Hola <00:12.50>mundo <00:13.00>hoy"
        val lines = LyricParsers.parseAuto(enhanced)
        assertEquals(1, lines.size)
        val line = lines.first()
        assertEquals("Hola mundo hoy", line.text)
        assertEquals(12_000L, line.startMs)
        assertEquals(3, line.words.size)

        // Word 0 progress at 12_250ms should be 0.5f
        val prog0 = LyricParsers.computeWordProgress(line, 0, 12_250L, 0L)
        assertEquals(0.5f, prog0, 0.02f)

        // Word 1 progress at 12_250ms should be 0f
        val prog1 = LyricParsers.computeWordProgress(line, 1, 12_250L, 0L)
        assertEquals(0f, prog1, 0.001f)

        // Export formats should contain expected markers
        val exportedLrc = LyricParsers.exportLrc("Test", "Artist", lines, 0L)
        assertTrue(exportedLrc.contains("[00:12.00]Hola mundo hoy"))

        val exportedElrc = LyricParsers.exportEnhancedLrc("Test", "Artist", lines, 0L)
        assertTrue(exportedElrc.contains("<00:12.50>mundo"))

        val exportedSrt = LyricParsers.exportSrt(lines, 0L)
        assertTrue(exportedSrt.contains("00:00:12,000 -->"))

        val exportedTtml = LyricParsers.exportTtml("Test", lines, 0L)
        assertTrue(exportedTtml.contains("<tt xmlns=\"http://www.w3.org/ns/ttml\""))

        val exportedCsv = LyricParsers.exportCsv(lines, 0L)
        assertTrue(exportedCsv.contains("index,start_ms,end_ms"))

        val exportedSmule = LyricParsers.exportSmuleCompatible("Test", "Artist", lines, 0L)
        assertTrue(exportedSmule.contains("karaoke_studio_smule_compatible_v1"))
    }

    @Test
    fun `parse SRT correctly`() {
        val srt = """
            1
            00:00:05,250 --> 00:00:08,750
            Primera línea del coro

            2
            00:00:09,000 --> 00:00:12,100
            Segunda línea
        """.trimIndent()
        val lines = LyricParsers.parseAuto(srt)
        assertEquals(2, lines.size)
        assertEquals(5250L, lines[0].startMs)
        assertEquals(8750L, lines[0].endMs)
        assertEquals("Primera línea del coro", lines[0].text)
    }

    @Test
    fun `project JSON export and import preserves lyrics DSP and confines paths`() {
        val rootDir = createTempDirectory("ks_root").toFile()
        val outsideDir = createTempDirectory("ks_outside").toFile()
        try {
            val validInsideAudio = File(rootDir, "proj1/song.wav").apply {
                parentFile?.mkdirs()
                writeText("dummy-audio")
            }
            val outsideSecret = File(outsideDir, "secret.txt").apply {
                writeText("sensitive")
            }
            val traversalPath = File(rootDir, "proj1/../../${outsideDir.name}/secret.txt").path

            val original = KaraokeProject(
                name = "Noche Estelar",
                artist = "Estudio Sur",
                audioPath = validInsideAudio.absolutePath,
                coverArtworkPath = traversalPath,
                videoConfig = VideoComposerConfig(imagePath = outsideSecret.absolutePath),
                lyrics = listOf(
                    LyricLine(
                        text = "Brilla la noche",
                        startMs = 1500L,
                        endMs = 4500L,
                        words = listOf(
                            LyricWord(text = "Brilla", startMs = 1500L, endMs = 2500L),
                            LyricWord(text = "la", startMs = 2500L, endMs = 3000L),
                            LyricWord(text = "noche", startMs = 3000L, endMs = 4500L)
                        )
                    )
                ),
                vocalEffects = VocalEffectsConfig.fromPreset(VocalPreset.AMBIENT)
            )
            val json = ProjectJsonSerializer.projectToExportJson(original)
            val imported = ProjectJsonSerializer.importProjectFromJson(json, allowedRootDir = rootDir)
            assertNotNull(imported)
            assertEquals("Noche Estelar", imported!!.name)
            assertEquals("Estudio Sur", imported.artist)
            assertEquals(1, imported.lyrics.size)
            assertEquals(3, imported.lyrics[0].words.size)
            assertEquals(VocalPreset.AMBIENT, imported.vocalEffects.preset)
            assertEquals(validInsideAudio.canonicalPath, imported.audioPath)
            assertNull(imported.coverArtworkPath)
            assertNull(imported.videoConfig.imagePath)

            // Without allowedRootDir all file paths are sanitized to null
            val importedNoRoot = ProjectJsonSerializer.importProjectFromJson(json)
            assertNotNull(importedNoRoot)
            assertNull(importedNoRoot!!.audioPath)
        } finally {
            rootDir.deleteRecursively()
            outsideDir.deleteRecursively()
        }
    }

    @Test
    fun `vocal DSP processor applies gain and echo cleanly without NaN`() {
        val dsp = VocalDspProcessor(44100)
        val samples = FloatArray(1024) { i -> if (i < 100) 0.4f else 0f }
        dsp.processMonoBuffer(samples, samples.size, VocalEffectsConfig.fromPreset(VocalPreset.ECHO))
        assertTrue(samples.all { !it.isNaN() && abs(it) <= 1f })
    }

    @Test
    fun `extract YouTube video ID from standard and short URLs`() {
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", extractYouTubeVideoId("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertNull(extractYouTubeVideoId("https://example.com/not-youtube"))
    }

    @Test
    fun `generated practice WAV passes RIFF header verification and rejects corrupt files`() = runBlocking {
        val tmpDir = createTempDirectory("ks_wav").toFile()
        try {
            val wav = File(tmpDir, "guide.wav")
            val durMs = AudioDecoder.generatePracticeGuideWav(wav, durationSec = 1)
            assertEquals(1000L, durMs)
            AudioExporter.verifyPlayableMediaFile(wav)

            val corrupt = File(tmpDir, "bad.wav").apply {
                writeBytes(ByteArray(128) { 0x11 })
            }
            var threw = false
            try {
                AudioExporter.verifyPlayableMediaFile(corrupt)
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue("Expected corrupt WAV to fail verification", threw)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `StudioAudioEngine clamps playback speed and updates track metadata`() {
        val engine = StudioAudioEngine(ApplicationProvider.getApplicationContext())
        engine.setSpeed(4.0f)
        assertEquals(1.75f, engine.state.value.playbackSpeed, 0.001f)
        engine.setSpeed(0.1f)
        assertEquals(0.5f, engine.state.value.playbackSpeed, 0.001f)

        engine.updateTrackMetadata("Bohemian Rhapsody", "Queen")
        assertEquals("Bohemian Rhapsody", engine.state.value.trackTitle)
        assertEquals("Queen", engine.state.value.trackArtist)
        engine.release()
    }

    @Test
    fun `AudioDecoder decodes WAV with JUNK metadata chunk and normalizes 48kHz mono to 44_1kHz stereo PCM`() = runBlocking {
        val tmpDir = createTempDirectory("ks_wav_chunk").toFile()
        try {
            val wav = File(tmpDir, "chunked_48k_mono.wav")
            val pcmCache = File(tmpDir, "out.pcm")
            val sampleRate = 48000
            val frames = 48000 // 1 second mono
            val dataBytes = frames * 2
            val junkPayload = ByteArray(16) { 0x55 }
            val totalSize = 4 + (8 + junkPayload.size) + (8 + 16) + (8 + dataBytes)

            val bb = java.nio.ByteBuffer.allocate(12 + totalSize - 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            bb.put("RIFF".toByteArray())
            bb.putInt(totalSize)
            bb.put("WAVE".toByteArray())
            bb.put("JUNK".toByteArray())
            bb.putInt(junkPayload.size)
            bb.put(junkPayload)
            bb.put("fmt ".toByteArray())
            bb.putInt(16)
            bb.putShort(1.toShort()) // PCM
            bb.putShort(1.toShort()) // mono
            bb.putInt(sampleRate)
            bb.putInt(sampleRate * 2)
            bb.putShort(2.toShort())
            bb.putShort(16.toShort())
            bb.put("data".toByteArray())
            bb.putInt(dataBytes)
            for (i in 0 until frames) {
                bb.putShort(((i % 200) * 100).toShort())
            }
            wav.writeBytes(bb.array())

            val info = AudioDecoder.decodeToPcmCache(wav, pcmCache)
            assertEquals(44100, info.sampleRate)
            assertEquals(2, info.channels)
            assertTrue("Expected ~1000ms decoded, got ${info.durationMs}", info.durationMs in 950L..1050L)
            assertTrue(pcmCache.exists() && pcmCache.length() >= 44100L * 4L - 64L)

            val engine = StudioAudioEngine(ApplicationProvider.getApplicationContext())
            engine.loadTracks(pcmCache, null, 0L, info.durationMs, "Test", "Artist")
            assertTrue(engine.state.value.hasMusicLoaded)
            assertEquals(info.durationMs, engine.state.value.durationMs)
            engine.release()
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `wrapped karaoke words advance vertically instead of overlapping previous row words`() {
        // Simulates "si es verdad que quieres tu dejarme ya" where "ya" overflows row 0
        val words = listOf("si", "es", "verdad", "que", "quieres", "tu", "dejarme", "ya")
        val widths = listOf(22f, 30f, 88f, 48f, 92f, 28f, 102f, 34f)
        val heights = List(words.size) { 36f }
        val layout = KaraokeLineLayout.layoutWrappedWords(
            wordWidths = widths,
            wordHeights = heights,
            spaceWidth = 12f,
            canvasWidth = 420f,
            horizontalMargin = 24f,
            alignment = LyricAlignment.CENTER
        )

        assertTrue("Expected line to wrap into 2 rows, got ${layout.rowCount}", layout.rowCount >= 2)
        val firstWord = layout.placements.first()
        val lastWord = layout.placements.last()
        assertEquals(0, firstWord.rowIndex)
        assertEquals(1, lastWord.rowIndex)
        assertTrue(
            "Wrapped word 'ya' must have strictly greater Y (${lastWord.yOffset}) than 'si' (${firstWord.yOffset})",
            lastWord.yOffset > firstWord.yOffset + firstWord.height * 0.9f
        )
    }

    @Test
    fun `ProjectFileStorage stores PCM cache in persistent filesDir and StudioAudioEngine triggers recovery on missing PCM`() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val storage = ProjectFileStorage(ctx)
        val cacheFile = storage.pcmCacheFileFor("/some/project/song.mp3")
        assertTrue(
            "PCM cache must live under filesDir to survive OS cache trimming, was ${cacheFile.absolutePath}",
            cacheFile.absolutePath.startsWith(ctx.filesDir.absolutePath)
        )

        val tmpDir = createTempDirectory("ks_missing_pcm").toFile()
        try {
            val pcmFile = File(tmpDir, "temp.raw").apply { writeBytes(ByteArray(44100 * 4)) }
            val engine = StudioAudioEngine(ctx)
            var recoveryTriggered = 0
            engine.onMissingPcmRecovery = { recoveryTriggered++ }
            engine.loadTracks(pcmFile, null, 0L, 1000L, "Song", "Artist")
            assertTrue(engine.state.value.hasMusicLoaded)

            // Simulate OS/user deleting PCM file from disk before Play
            assertTrue(pcmFile.delete())
            engine.play()

            assertEquals(1, recoveryTriggered)
            assertFalse(engine.state.value.isPlaying)
            assertFalse(engine.state.value.hasMusicLoaded)
            assertNull(engine.state.value.lastError)
            engine.release()
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
