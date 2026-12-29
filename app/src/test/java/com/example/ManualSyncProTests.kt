package com.example

import com.example.data.local.ProjectJsonSerializer
import com.example.lyrics.LyricParsers
import com.example.model.IntroTimingMode
import com.example.model.KaraokeProject
import com.example.model.LyricDisplayMode
import com.example.model.LyricLine
import com.example.model.SyncCaptureMode
import com.example.model.SyncEngineState
import com.example.model.VideoComposerConfig
import com.example.sync.ManualAudioClock
import com.example.sync.ManualSyncEngine
import com.example.sync.WordCursor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mandatory Manual Sync Pro verification suite (Cases 1–13).
 */
class ManualSyncProTests {

    private fun buildSampleLines(lineCount: Int = 3, wordsPerLine: Int = 4): List<LyricLine> {
        return (1..lineCount).map { l ->
            val text = (1..wordsPerLine).joinToString(" ") { w -> "L${l}W$w" }
            LyricLine(
                startMs = 0L,
                endMs = 0L,
                text = text,
                words = LyricParsers.tokenizeUnsyncedWords(text)
            )
        }
    }

    @Test
    fun `01 full song synchronization transitions IDLE to SYNCING to COMPLETED`() {
        val clock = ManualAudioClock(initialDurationMs = 60_000L)
        val engine = ManualSyncEngine(clock)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 2, wordsPerLine = 3))

        assertEquals(SyncEngineState.IDLE, engine.state.value.engineState)
        assertEquals(6, engine.state.value.totalWords)
        assertEquals(0, engine.state.value.syncedWords)

        engine.activateManualSyncPro(startPlayback = true)
        assertEquals(SyncEngineState.SYNCING, engine.state.value.engineState)

        for (i in 1..6) {
            clock.advanceWallClockMs(500L)
            assertTrue(engine.onSpaceKeyDown(isRepeat = false))
            assertTrue(engine.onSpaceKeyUp())
            if (i < 6) {
                assertEquals(SyncEngineState.SYNCING, engine.state.value.engineState)
            }
        }

        val st = engine.state.value
        assertEquals(SyncEngineState.COMPLETED, st.engineState)
        assertEquals(6, st.syncedWords)
        assertEquals(1f, st.progressFraction, 0.001f)
        assertFalse(st.diagnostics.hasIssues)
    }

    @Test
    fun `02 100 consecutive words sync accurately without drops or lag`() {
        val clock = ManualAudioClock(initialDurationMs = 120_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(150, enabled = true)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 10, wordsPerLine = 10))
        engine.activateManualSyncPro(startPlayback = true)

        val stepMs = 400L
        repeat(100) { idx ->
            clock.advanceWallClockMs(stepMs)
            val expectedStart = ((idx + 1) * stepMs - 150L).coerceAtLeast(0L)
            engine.onSpaceKeyDown(isRepeat = false)
            engine.onSpaceKeyUp()
            val lineIdx = idx / 10
            val wordIdx = idx % 10
            val stamped = engine.state.value.lines[lineIdx].words[wordIdx]
            assertTrue(stamped.isSynced)
            assertEquals(expectedStart, stamped.startMs)
        }

        assertEquals(100, engine.state.value.syncedWords)
        assertEquals(SyncEngineState.COMPLETED, engine.state.value.engineState)
    }

    @Test
    fun `03 undo last word with Backspace plus multi-step undo and redo`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 1, wordsPerLine = 4))
        engine.activateManualSyncPro(startPlayback = true)

        clock.advanceWallClockMs(1000L)
        engine.onSpaceKeyDown(false); engine.onSpaceKeyUp() // W0 @ 1000
        clock.advanceWallClockMs(1000L)
        engine.onSpaceKeyDown(false); engine.onSpaceKeyUp() // W1 @ 2000
        clock.advanceWallClockMs(1000L)
        engine.onSpaceKeyDown(false); engine.onSpaceKeyUp() // W2 @ 3000

        assertEquals(3, engine.state.value.syncedWords)
        assertEquals(WordCursor(0, 3), engine.state.value.cursor)

        // Undo last word
        assertTrue(engine.undo())
        assertEquals(2, engine.state.value.syncedWords)
        assertEquals(WordCursor(0, 2), engine.state.value.cursor)
        assertFalse(engine.state.value.lines[0].words[2].isSynced)
        assertTrue(engine.state.value.canRedo)

        // Second undo step
        assertTrue(engine.undo())
        assertEquals(1, engine.state.value.syncedWords)
        assertEquals(WordCursor(0, 1), engine.state.value.cursor)

        // Redo restores step cleanly
        assertTrue(engine.redo())
        assertEquals(2, engine.state.value.syncedWords)
        assertEquals(2000L, engine.state.value.lines[0].words[1].startMs)
    }

    @Test
    fun `04 rewind 10 seconds clears only words inside rewound interval`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 2, wordsPerLine = 3))
        engine.activateManualSyncPro(startPlayback = true)

        // Stamp early words at 2s, 4s (outside [8s, 18s]) and late words at 10s, 14s (inside [8s, 18s])
        clock.seekToMs(2_000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        clock.seekToMs(4_000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        clock.seekToMs(10_000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        clock.seekToMs(14_000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()

        clock.seekToMs(18_000L)
        val newPos = engine.rewindTenSecondsAndClearInterval()

        assertEquals(8_000L, newPos)
        assertEquals(8_000L, clock.currentPositionMs())
        val words = engine.state.value.lines.flatMap { it.words }
        assertTrue(words[0].isSynced)
        assertTrue(words[1].isSynced)
        assertFalse(words[2].isSynced)
        assertFalse(words[3].isSynced)
        assertEquals(WordCursor(0, 2), engine.state.value.cursor)
    }

    @Test
    fun `05 reset current line clears target line while preserving prior lines`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 2, wordsPerLine = 3))
        engine.activateManualSyncPro(startPlayback = true)

        val times = listOf(1000L, 1500L, 2000L, 4000L, 4500L, 5000L)
        times.forEach { t ->
            clock.seekToMs(t)
            engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        }

        engine.resetCurrentLine(lineIndex = 1)
        val st = engine.state.value
        assertTrue(st.lines[0].words.all { it.isSynced })
        assertEquals(1000L, st.lines[0].words[0].startMs)
        assertTrue(st.lines[1].words.none { it.isSynced })
        assertEquals(WordCursor(1, 0), st.cursor)
    }

    @Test
    fun `06 continue from intermediate point resumes from first unsynced word`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 2, wordsPerLine = 3))
        engine.activateManualSyncPro(startPlayback = true)

        clock.seekToMs(1000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        clock.seekToMs(2500L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()

        // Move cursor arbitrarily back to start and test continueFromLastSynced()
        engine.selectCursor(0, 0)
        val resumed = engine.continueFromLastSynced()
        assertEquals(WordCursor(0, 2), resumed)
        assertEquals(1900L, clock.currentPositionMs()) // 2500 - 600ms lead-in
    }

    @Test
    fun `07 synchronization response delay default 150ms configurable and clamped at zero`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        assertEquals(150, engine.state.value.responseDelayMs)
        assertTrue(engine.state.value.compensationEnabled)

        engine.loadProjectLyrics(buildSampleLines(lineCount = 1, wordsPerLine = 4))
        engine.activateManualSyncPro(startPlayback = true)

        // Press at 100ms with 150ms delay -> clamped to 0ms
        clock.seekToMs(100L)
        engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        assertEquals(0L, engine.state.value.lines[0].words[0].startMs)

        // Change to 300ms and stamp at 1500ms -> 1200ms
        engine.setResponseDelay(300, enabled = true)
        clock.seekToMs(1500L)
        engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        assertEquals(1200L, engine.state.value.lines[0].words[1].startMs)

        // Disable compensation -> exact raw timestamp 2400ms
        engine.setCompensationEnabled(false)
        clock.seekToMs(2400L)
        engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        assertEquals(2400L, engine.state.value.lines[0].words[2].startMs)
    }

    @Test
    fun `08 playback at 0_5x speed records original song timeline milliseconds`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 1, wordsPerLine = 2))
        engine.activateManualSyncPro(startPlayback = true)

        clock.setSpeed(0.5f)
        // Wait 4000ms wall clock at 0.5x -> song time is 2000ms!
        clock.advanceWallClockMs(4000L)
        engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()

        assertEquals(2000L, engine.state.value.lines[0].words[0].startMs)
    }

    @Test
    fun `09 manual word timing adjustment and isolated waveform marker drag do not shift other words`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 1, wordsPerLine = 3))
        engine.activateManualSyncPro(startPlayback = true)

        clock.seekToMs(1000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        clock.seekToMs(2000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        clock.seekToMs(3000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()

        // Adjust word 1 manually + nudge
        engine.adjustWordTiming(0, 1, 2120L, 2650L)
        engine.nudgeWord(0, 1, deltaMs = -20L)
        assertEquals(2100L, engine.state.value.lines[0].words[1].startMs)
        assertEquals(2630L, engine.state.value.lines[0].words[1].endMs)

        // Move word 1 marker from waveform -> words 0 and 2 remain completely unchanged
        val beforeW0Start = engine.state.value.lines[0].words[0].startMs
        val beforeW2Start = engine.state.value.lines[0].words[2].startMs
        engine.moveWordMarkerFromWaveform(0, 1, newStartMs = 2400L)

        val words = engine.state.value.lines[0].words
        assertEquals(beforeW0Start, words[0].startMs)
        assertEquals(2400L, words[1].startMs)
        assertEquals(beforeW2Start, words[2].startMs)
    }

    @Test
    fun `10 loop word fragment playback computes context window 2 before 1 after and wraps cleanly`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 1, wordsPerLine = 5))
        engine.activateManualSyncPro(startPlayback = true)

        listOf(1000L, 2000L, 3000L, 4000L, 5000L).forEach { t ->
            clock.seekToMs(t)
            engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        }

        // Default preview window = 2 before, 1 after around word index 2 -> starts at word 0 (1000ms), ends at word 3 end (word 4's start 5000ms)
        val (fragStart, fragEnd) = engine.computeWordPreviewWindow(0, 2)
        assertEquals(1000L, fragStart)
        assertEquals(5000L, fragEnd)

        clock.playFragment(fragStart, fragEnd, loop = true)
        assertEquals(fragStart, clock.currentPositionMs())
        clock.advanceWallClockMs(fragEnd - fragStart + 250L)
        assertEquals(fragStart + 250L, clock.currentPositionMs())
        assertTrue(clock.isPlaying())
    }



    @Test
    fun `12 zero temporal drift across 60 seconds at 1_0x 0_75x and 0_5x`() {
        val clock = ManualAudioClock(300_000L)
        clock.play()

        // 20s at 1.0x -> 20_000ms
        clock.setSpeed(1.0f)
        repeat(200) { clock.advanceWallClockMs(100L) }
        assertEquals(20_000L, clock.currentPositionMs())

        // 20s wall clock at 0.75x -> +15_000ms song time = 35_000ms
        clock.setSpeed(0.75f)
        repeat(200) { clock.advanceWallClockMs(100L) }
        assertEquals(35_000L, clock.currentPositionMs())

        // 20s wall clock at 0.5x -> +10_000ms song time = 45_000ms
        clock.setSpeed(0.5f)
        repeat(200) { clock.advanceWallClockMs(100L) }
        assertEquals(45_000L, clock.currentPositionMs())
    }

    @Test
    fun `13 keydown repeat suppression prevents duplicate word stamps and hold mode caps by next word`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 1, wordsPerLine = 4))
        engine.activateManualSyncPro(startPlayback = true)

        clock.seekToMs(1000L)
        engine.onSpaceKeyDown(isRepeat = false)
        clock.advanceWallClockMs(150L)
        // OS key-repeat events while Spacebar is held must NOT stamp extra words!
        engine.onSpaceKeyDown(isRepeat = true)
        engine.onSpaceKeyDown(isRepeat = true)
        engine.onSpaceKeyDown(isRepeat = false) // extra down while held must also be ignored
        assertEquals(1, engine.state.value.syncedWords)
        engine.onSpaceKeyUp()

        // Switch to DURATION_HOLD: down sets start, up sets end
        engine.setCaptureMode(SyncCaptureMode.DURATION_HOLD)
        clock.seekToMs(2000L)
        engine.onSpaceKeyDown(isRepeat = false)
        assertTrue(engine.state.value.holdingActiveWord)
        clock.advanceWallClockMs(700L)
        engine.onSpaceKeyUp()

        val w1 = engine.state.value.lines[0].words[1]
        assertFalse(engine.state.value.holdingActiveWord)
        assertEquals(2000L, w1.startMs)
        assertEquals(2700L, w1.endMs)
    }

    @Test
    fun `15 resetAllTimestamps clears all timestamps while preserving lyrics and supports undo`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 2, wordsPerLine = 3))
        engine.activateManualSyncPro(startPlayback = true)

        listOf(1000L, 1800L, 2600L, 3500L).forEach { t ->
            clock.seekToMs(t)
            engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        }
        assertEquals(4, engine.state.value.syncedWords)

        engine.resetAllTimestamps()
        val afterReset = engine.state.value
        assertEquals(SyncEngineState.IDLE, afterReset.engineState)
        assertEquals(WordCursor(0, 0), afterReset.cursor)
        assertEquals(2, afterReset.lines.size)
        assertEquals(6, afterReset.totalWords)
        assertEquals(0, afterReset.syncedWords)
        assertTrue(afterReset.lines.all { l -> l.startMs == 0L && l.endMs == 0L })
        assertTrue(afterReset.lines.flatMap { it.words }.all { w -> !w.isSynced && w.startMs == 0L && w.endMs == 0L })
        assertEquals("L1W1", afterReset.lines[0].words[0].text)
        assertEquals("L2W3", afterReset.lines[1].words[2].text)

        assertTrue(engine.undo())
        assertEquals(4, engine.state.value.syncedWords)
        assertEquals(1000L, engine.state.value.lines[0].words[0].startMs)
    }

    @Test
    fun `16 markEndOfCurrentWord locks endMs so next phrase does not stretch it and keeps cursor ready`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        engine.loadProjectLyrics(buildSampleLines(lineCount = 2, wordsPerLine = 2))
        engine.activateManualSyncPro(startPlayback = true)

        // Phrase 1: L1W1 @ 1000ms, L1W2 @ 2000ms
        clock.seekToMs(1000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        clock.seekToMs(2000L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        assertEquals(WordCursor(1, 0), engine.state.value.cursor)
        assertEquals("L1W2", engine.state.value.lastMarkedWordLabel)

        // User taps FIN MARCA at 2700ms before a 5-second instrumental pause
        clock.seekToMs(2700L)
        assertTrue(engine.markEndOfCurrentWord())
        assertEquals(WordCursor(1, 0), engine.state.value.cursor)
        assertEquals(2700L, engine.state.value.lines[0].words[1].endMs)
        assertTrue(engine.state.value.lines[0].words[1].endLocked)
        assertEquals(2700L, engine.state.value.lines[0].endMs)

        // Next phrase starts at 8000ms -> L1W2 must stay locked at 2700ms (no slow sweep over pause!)
        clock.seekToMs(8000L)
        engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        assertEquals(2700L, engine.state.value.lines[0].words[1].endMs)
        assertTrue(engine.state.value.lines[0].words[1].endLocked)
        assertEquals(8000L, engine.state.value.lines[1].words[0].startMs)

        // Undo reverts L2W1, then second undo reverts FIN MARCA lock
        assertTrue(engine.undo())
        assertTrue(engine.undo())
        assertFalse(engine.state.value.lines[0].words[1].endLocked)
    }

    @Test
    fun `17 resolveIntroWindow handles lead time before first lyric and fixed duration accurately`() {
        val lyrics = listOf(
            LyricLine(startMs = 12_000L, endMs = 16_000L, text = "Primera linea")
        )
        val project4s = KaraokeProject(
            name = "Mi Cancion",
            artist = "Mi Artista",
            lyrics = lyrics,
            videoConfig = VideoComposerConfig(
                showCoverIntro = true,
                introTimingMode = IntroTimingMode.BEFORE_FIRST_LYRIC,
                introLeadBeforeLyricsMs = 4_000L
            )
        )

        val beforeSwitch = LyricParsers.resolveIntroWindow(project4s, 7_999L)
        assertTrue(beforeSwitch.shouldShowCover)
        assertEquals(8_000L, beforeSwitch.coverEndMs)
        assertEquals(0, beforeSwitch.preRollSecondsLeft)

        val atSwitch = LyricParsers.resolveIntroWindow(project4s, 8_000L)
        assertFalse(atSwitch.shouldShowCover)
        assertEquals(4, atSwitch.preRollSecondsLeft)

        val midCountdown = LyricParsers.resolveIntroWindow(project4s, 10_500L)
        assertFalse(midCountdown.shouldShowCover)
        assertEquals(2, midCountdown.preRollSecondsLeft)

        val atFirstLyric = LyricParsers.resolveIntroWindow(project4s, 12_000L)
        assertFalse(atFirstLyric.shouldShowCover)
        assertEquals(0, atFirstLyric.preRollSecondsLeft)

        // 3s and 5s lead presets
        val project3s = project4s.copy(videoConfig = project4s.videoConfig.copy(introLeadBeforeLyricsMs = 3_000L))
        assertEquals(9_000L, LyricParsers.resolveIntroWindow(project3s, 0L).coverEndMs)

        val project5s = project4s.copy(videoConfig = project4s.videoConfig.copy(introLeadBeforeLyricsMs = 5_000L))
        assertEquals(7_000L, LyricParsers.resolveIntroWindow(project5s, 0L).coverEndMs)

        // Fixed duration mode
        val fixedProj = project4s.copy(
            videoConfig = project4s.videoConfig.copy(
                introTimingMode = IntroTimingMode.FIXED_DURATION,
                coverDurationMs = 5_000L
            )
        )
        assertEquals(5_000L, LyricParsers.resolveIntroWindow(fixedProj, 0L).coverEndMs)
        assertTrue(LyricParsers.resolveIntroWindow(fixedProj, 4_500L).shouldShowCover)
        assertFalse(LyricParsers.resolveIntroWindow(fixedProj, 5_000L).shouldShowCover)

        // Disabled cover intro
        val hiddenProj = project4s.copy(videoConfig = project4s.videoConfig.copy(showCoverIntro = false))
        assertFalse(LyricParsers.resolveIntroWindow(hiddenProj, 0L).shouldShowCover)
    }
}
