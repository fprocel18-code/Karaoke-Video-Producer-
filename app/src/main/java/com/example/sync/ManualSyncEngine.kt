package com.example.sync

import com.example.lyrics.LyricParsers
import com.example.model.LyricLine
import com.example.model.LyricWord
import com.example.model.SyncCaptureMode
import com.example.model.SyncEngineState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.max
import kotlin.math.min

data class WordCursor(
    val lineIndex: Int = 0,
    val wordIndex: Int = 0
)

data class WordIssue(
    val lineIndex: Int,
    val wordIndex: Int,
    val wordText: String,
    val reason: String
)

data class SyncDiagnosticReport(
    val totalWords: Int = 0,
    val syncedWords: Int = 0,
    val unsyncedWords: List<WordIssue> = emptyList(),
    val invertedTimings: List<WordIssue> = emptyList(),
    val anomalousOverlaps: List<WordIssue> = emptyList()
) {
    val hasIssues: Boolean
        get() = unsyncedWords.isNotEmpty() || invertedTimings.isNotEmpty() || anomalousOverlaps.isNotEmpty()
}

data class ManualSyncState(
    val isActive: Boolean = false,
    val engineState: SyncEngineState = SyncEngineState.IDLE,
    val lastTransitionNote: String = "",
    val captureMode: SyncCaptureMode = SyncCaptureMode.CLASSIC,
    val responseDelayMs: Int = 150,
    val compensationEnabled: Boolean = true,
    val lines: List<LyricLine> = emptyList(),
    val cursor: WordCursor = WordCursor(0, 0),
    val holdingActiveWord: Boolean = false,
    val totalWords: Int = 0,
    val syncedWords: Int = 0,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoDepth: Int = 0,
    val redoDepth: Int = 0,
    val previewWordsBefore: Int = 2,
    val previewWordsAfter: Int = 1,
    val adjustStepMs: Long = 50L,
    val lastMarkedWordLabel: String? = null,
    val diagnostics: SyncDiagnosticReport = SyncDiagnosticReport()
) {
    val progressFraction: Float
        get() = if (totalWords <= 0) 0f else (syncedWords.toFloat() / totalWords.toFloat()).coerceIn(0f, 1f)
}

private data class SyncSnapshot(
    val lines: List<LyricLine>,
    val cursor: WordCursor,
    val engineState: SyncEngineState
)

/**
 * Manual Sync Pro Engine inspired by PowerKaraoke Karaoke Video Creator Pro.
 * Pure temporal state machine backed strictly by [AudioClock] with multi-step Undo/Redo,
 * keydown/keyup deduplication, human reaction compensation, and zero-drift timestamps.
 */
class ManualSyncEngine(
    private val clock: AudioClock,
    private val onLyricsCommitted: (List<LyricLine>) -> Unit = {},
    private val onCursorChanged: (WordCursor) -> Unit = {}
) {
    private val _state = MutableStateFlow(ManualSyncState())
    val state: StateFlow<ManualSyncState> = _state.asStateFlow()

    private val undoStack = ArrayDeque<SyncSnapshot>()
    private val redoStack = ArrayDeque<SyncSnapshot>()
    private val maxHistory = 600

    private var isSpaceKeyHeld = false
    private var holdStartCursor: WordCursor? = null
    private var holdStartTimestampMs: Long = 0L
    private var lastStampedCursor: WordCursor? = null

    fun loadProjectLyrics(rawLines: List<LyricLine>, savedCursor: WordCursor? = null) {
        val tokenized = normalizeLinesWithWords(rawLines)
        undoStack.clear()
        redoStack.clear()
        isSpaceKeyHeld = false
        holdStartCursor = null
        lastStampedCursor = null

        val initialCursor = clampCursor(tokenized, savedCursor ?: findFirstUnsyncedOrStart(tokenized))
        val report = computeDiagnostics(tokenized)
        val initialEngineState = when {
            report.totalWords > 0 && report.syncedWords == report.totalWords -> SyncEngineState.COMPLETED
            clock.isPlaying() -> SyncEngineState.PLAYING
            else -> SyncEngineState.IDLE
        }

        _state.value = _state.value.copy(
            lines = tokenized,
            cursor = initialCursor,
            engineState = initialEngineState,
            holdingActiveWord = false,
            totalWords = report.totalWords,
            syncedWords = report.syncedWords,
            canUndo = false,
            canRedo = false,
            undoDepth = 0,
            redoDepth = 0,
            lastMarkedWordLabel = resolveClosableWordText(tokenized, initialCursor),
            diagnostics = report
        )
    }

    fun activateManualSyncPro(startPlayback: Boolean = true) {
        val cur = _state.value
        val tokenized = normalizeLinesWithWords(cur.lines)
        val firstPending = findFirstUnsyncedOrStart(tokenized)
        val nextCursor = if (tokenized.isEmpty()) WordCursor(0, 0) else firstPending
        if (startPlayback && clock.durationMs() > 0L && !clock.isPlaying()) {
            clock.play()
        }
        val nextState = when {
            tokenized.isNotEmpty() && isAllSynced(tokenized) -> SyncEngineState.COMPLETED
            clock.isPlaying() -> SyncEngineState.SYNCING
            else -> SyncEngineState.IDLE
        }
        _state.value = cur.copy(
            isActive = true,
            lines = tokenized,
            cursor = nextCursor,
            engineState = nextState,
            lastTransitionNote = "Manual Sync Pro activado"
        )
        onCursorChanged(nextCursor)
    }

    fun deactivateManualSyncPro() {
        isSpaceKeyHeld = false
        holdStartCursor = null
        clock.clearFragmentLoop()
        _state.value = _state.value.copy(
            isActive = false,
            holdingActiveWord = false,
            engineState = if (clock.isPlaying()) SyncEngineState.PLAYING else SyncEngineState.IDLE
        )
    }

    fun setCaptureMode(mode: SyncCaptureMode) {
        isSpaceKeyHeld = false
        holdStartCursor = null
        _state.value = _state.value.copy(captureMode = mode, holdingActiveWord = false)
    }

    fun setResponseDelay(delayMs: Int, enabled: Boolean = _state.value.compensationEnabled) {
        _state.value = _state.value.copy(
            responseDelayMs = delayMs.coerceIn(0, 600),
            compensationEnabled = enabled
        )
    }

    fun setCompensationEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(compensationEnabled = enabled)
    }

    fun setPreviewWindow(wordsBefore: Int, wordsAfter: Int) {
        _state.value = _state.value.copy(
            previewWordsBefore = wordsBefore.coerceIn(0, 6),
            previewWordsAfter = wordsAfter.coerceIn(0, 6)
        )
    }

    fun setAdjustStepMs(stepMs: Long) {
        _state.value = _state.value.copy(adjustStepMs = stepMs.coerceIn(5L, 500L))
    }

    fun enterReviewMode() {
        isSpaceKeyHeld = false
        holdStartCursor = null
        _state.value = _state.value.copy(
            engineState = SyncEngineState.REVIEW,
            holdingActiveWord = false,
            diagnostics = computeDiagnostics(_state.value.lines),
            lastTransitionNote = "Modo Revisión activo"
        )
    }

    fun exitReviewMode() {
        clock.clearFragmentLoop()
        val s = _state.value
        val next = when {
            isAllSynced(s.lines) -> SyncEngineState.COMPLETED
            s.isActive && clock.isPlaying() -> SyncEngineState.SYNCING
            clock.isPlaying() -> SyncEngineState.PLAYING
            else -> SyncEngineState.PAUSED
        }
        _state.value = s.copy(engineState = next)
    }

    fun onPlaybackStateChanged(isPlaying: Boolean) {
        val cur = _state.value
        if (!isPlaying) {
            if (cur.holdingActiveWord && holdStartCursor != null) {
                finalizeHeldWord(clock.currentPositionMs())
            }
            isSpaceKeyHeld = false
            holdStartCursor = null
            val next = when (cur.engineState) {
                SyncEngineState.REVIEW -> SyncEngineState.REVIEW
                SyncEngineState.COMPLETED -> SyncEngineState.COMPLETED
                SyncEngineState.SYNCING, SyncEngineState.PLAYING -> SyncEngineState.PAUSED
                else -> cur.engineState
            }
            if (next != cur.engineState || cur.holdingActiveWord) {
                _state.value = cur.copy(
                    engineState = next,
                    holdingActiveWord = false,
                    lastTransitionNote = "Reproducción pausada/detenida sin pérdida de datos"
                )
            }
        } else {
            val next = when {
                cur.engineState == SyncEngineState.REVIEW -> SyncEngineState.REVIEW
                cur.isActive -> SyncEngineState.SYNCING
                else -> SyncEngineState.PLAYING
            }
            _state.value = cur.copy(engineState = next)
        }
    }

    fun selectCursor(lineIndex: Int, wordIndex: Int) {
        val lines = _state.value.lines
        val clamped = clampCursor(lines, WordCursor(lineIndex, wordIndex))
        lastStampedCursor = null
        _state.value = _state.value.copy(
            cursor = clamped,
            lastMarkedWordLabel = resolveClosableWordText(lines, clamped)
        )
        onCursorChanged(clamped)
    }

    fun computeCorrectedTime(rawClockMs: Long = clock.currentPositionMs()): Long {
        val s = _state.value
        val offset = if (s.compensationEnabled) s.responseDelayMs.toLong() else 0L
        return max(0L, rawClockMs - offset)
    }

    // ---- PRIMARY INPUT: HARDWARE KEYBOARD & TOUCH EQUIVALENT ----

    /**
     * Handles physical Spacebar KeyDown with strict anti-repeat / deduplication guard.
     * Returns true if consumed so Compose will NOT trigger Play/Pause or scroll.
     */
    fun onSpaceKeyDown(isRepeat: Boolean): Boolean {
        if (isRepeat || isSpaceKeyHeld) return true
        isSpaceKeyHeld = true
        return onPrimarySyncDown()
    }

    fun onSpaceKeyUp(): Boolean {
        if (!isSpaceKeyHeld) return false
        isSpaceKeyHeld = false
        onPrimarySyncUp()
        return true
    }

    fun onPrimarySyncDown(): Boolean {
        val cur = _state.value
        if (cur.lines.isEmpty()) return false
        if (cur.engineState == SyncEngineState.REVIEW) {
            _state.value = cur.copy(isActive = true, engineState = SyncEngineState.SYNCING)
        }
        if (!clock.isPlaying() && clock.durationMs() > 0L) {
            clock.play()
        }
        val rawNow = clock.currentPositionMs()
        val corrected = computeCorrectedTime(rawNow)

        return when (cur.captureMode) {
            SyncCaptureMode.CLASSIC, SyncCaptureMode.HYBRID -> {
                stampCurrentWordAndAdvance(corrected)
                true
            }
            SyncCaptureMode.DURATION_HOLD -> {
                startHoldForCurrentWord(corrected)
                true
            }
        }
    }

    fun onPrimarySyncUp(): Boolean {
        val cur = _state.value
        if (cur.captureMode != SyncCaptureMode.DURATION_HOLD || !cur.holdingActiveWord) {
            return false
        }
        finalizeHeldWord(computeCorrectedTime(clock.currentPositionMs()))
        return true
    }

    private fun stampCurrentWordAndAdvance(correctedStartMs: Long) {
        val cur = _state.value
        val lines = cur.lines.map { it.copy(words = it.words.toList()) }.toMutableList()
        val target = clampCursor(lines, cur.cursor)
        val line = lines.getOrNull(target.lineIndex) ?: return
        val words = line.words.toMutableList()
        if (target.wordIndex !in words.indices) return

        pushUndoSnapshot()

        // Close previous synced word seamlessly unless user explicitly locked its end via FIN DE MARCA
        val prevRef = previousWordRef(lines, target)
        if (prevRef != null) {
            val prevLine = lines[prevRef.lineIndex]
            val prevWords = prevLine.words.toMutableList()
            val pw = prevWords[prevRef.wordIndex]
            if (pw.isSynced) {
                val safeTargetEnd = max(pw.startMs + 60L, correctedStartMs)
                val closedEnd = if (pw.endLocked) min(pw.endMs, safeTargetEnd) else safeTargetEnd
                prevWords[prevRef.wordIndex] = pw.copy(endMs = closedEnd)
                lines[prevRef.lineIndex] = recomputeLineBounds(prevLine.copy(words = prevWords))
            }
        }

        val currentWord = words[target.wordIndex]
        val nextWordStart = nextWordRef(lines, target)?.let { nr ->
            lines[nr.lineIndex].words[nr.wordIndex].takeIf { it.isSynced }?.startMs
        }
        val defaultEnd = if (cur.captureMode == SyncCaptureMode.HYBRID) {
            if (nextWordStart != null && nextWordStart > correctedStartMs + 80L) nextWordStart
            else correctedStartMs + 420L
        } else {
            if (nextWordStart != null && nextWordStart > correctedStartMs + 80L) nextWordStart
            else max(correctedStartMs + 380L, currentWord.endMs.takeIf { it > correctedStartMs } ?: (correctedStartMs + 380L))
        }

        val updatedLineWords = lines[target.lineIndex].words.toMutableList()
        updatedLineWords[target.wordIndex] = currentWord.copy(
            startMs = correctedStartMs,
            endMs = defaultEnd,
            isSynced = true,
            endLocked = false
        )
        lines[target.lineIndex] = recomputeLineBounds(lines[target.lineIndex].copy(words = updatedLineWords))
        lastStampedCursor = target

        val nextCursor = nextWordRef(lines, target) ?: target
        val allDone = isAllSynced(lines)
        val nextEngineState = if (allDone) SyncEngineState.COMPLETED else SyncEngineState.SYNCING

        commitState(
            lines = lines,
            cursor = nextCursor,
            engineState = nextEngineState,
            holding = false,
            note = "Palabra \"${currentWord.text}\" -> ${LyricParsers.formatLrcTime(correctedStartMs)}"
        )
    }

    /**
     * Stamps an explicit end timestamp ([endMs]) on the most recently marked word (typically the last word
     * of a phrase before a musical pause) and locks it so the next phrase's start tap won't stretch it.
     * Does NOT advance the cursor so the next MARCAR tap cleanly marks the upcoming word.
     */
    fun markEndOfCurrentWord(): Boolean {
        val cur = _state.value
        if (cur.lines.isEmpty()) return false
        if (cur.holdingActiveWord) {
            finalizeHeldWord(computeCorrectedTime(clock.currentPositionMs()))
            return true
        }
        val targetRef = resolveTargetWordToClose(cur.lines, cur.cursor) ?: return false
        val targetLine = cur.lines.getOrNull(targetRef.lineIndex) ?: return false
        val targetWord = targetLine.words.getOrNull(targetRef.wordIndex) ?: return false

        val correctedEndMs = computeCorrectedTime(clock.currentPositionMs())
        val safeEnd = max(targetWord.startMs + 60L, correctedEndMs)
        val nextRef = nextWordRef(cur.lines, targetRef)
        val nextSyncedStart = nextRef?.let { nr ->
            cur.lines[nr.lineIndex].words[nr.wordIndex].takeIf { it.isSynced }?.startMs
        }
        val finalEnd = if (nextSyncedStart != null && nextSyncedStart > targetWord.startMs + 60L) {
            min(safeEnd, nextSyncedStart)
        } else {
            safeEnd
        }

        pushUndoSnapshot()
        val newLines = cur.lines.map { it.copy(words = it.words.toList()) }.toMutableList()
        val updatedWords = targetLine.words.toMutableList()
        updatedWords[targetRef.wordIndex] = targetWord.copy(
            endMs = finalEnd,
            isSynced = true,
            endLocked = true
        )
        newLines[targetRef.lineIndex] = recomputeLineBounds(targetLine.copy(words = updatedWords))
        lastStampedCursor = targetRef

        commitState(
            lines = newLines,
            cursor = cur.cursor,
            engineState = if (isAllSynced(newLines)) SyncEngineState.COMPLETED else cur.engineState,
            holding = false,
            note = "Fin de \"${targetWord.text}\" -> ${LyricParsers.formatLrcTime(finalEnd)}"
        )
        return true
    }

    private fun startHoldForCurrentWord(correctedStartMs: Long) {
        val cur = _state.value
        val lines = cur.lines.map { it.copy(words = it.words.toList()) }.toMutableList()
        val target = clampCursor(lines, cur.cursor)
        val line = lines.getOrNull(target.lineIndex) ?: return
        val words = line.words.toMutableList()
        if (target.wordIndex !in words.indices) return

        pushUndoSnapshot()

        // Cap previous word end if needed
        val prevRef = previousWordRef(lines, target)
        if (prevRef != null) {
            val pl = lines[prevRef.lineIndex]
            val pws = pl.words.toMutableList()
            val pw = pws[prevRef.wordIndex]
            if (pw.isSynced && pw.endMs > correctedStartMs) {
                pws[prevRef.wordIndex] = pw.copy(endMs = max(pw.startMs + 60L, correctedStartMs))
                lines[prevRef.lineIndex] = recomputeLineBounds(pl.copy(words = pws))
            }
        }

        val w = words[target.wordIndex]
        val lineWords = lines[target.lineIndex].words.toMutableList()
        lineWords[target.wordIndex] = w.copy(
            startMs = correctedStartMs,
            endMs = correctedStartMs + 120L,
            isSynced = true
        )
        lines[target.lineIndex] = recomputeLineBounds(lines[target.lineIndex].copy(words = lineWords))

        holdStartCursor = target
        holdStartTimestampMs = correctedStartMs

        commitState(
            lines = lines,
            cursor = target,
            engineState = SyncEngineState.SYNCING,
            holding = true,
            note = "Inicio mantenido \"${w.text}\" @ ${LyricParsers.formatLrcTime(correctedStartMs)}"
        )
    }

    private fun finalizeHeldWord(correctedEndMs: Long) {
        val cur = _state.value
        val target = holdStartCursor ?: cur.cursor
        holdStartCursor = null
        val lines = cur.lines.map { it.copy(words = it.words.toList()) }.toMutableList()
        val line = lines.getOrNull(target.lineIndex)
        if (line == null || target.wordIndex !in line.words.indices) {
            _state.value = cur.copy(holdingActiveWord = false)
            return
        }
        val words = line.words.toMutableList()
        val w = words[target.wordIndex]

        // Cap end by next word's start if already synced and conflicting
        val nextRef = nextWordRef(lines, target)
        val nextSyncedStart = nextRef?.let { nr ->
            lines[nr.lineIndex].words[nr.wordIndex].takeIf { it.isSynced }?.startMs
        }
        val rawEnd = max(w.startMs + 60L, correctedEndMs)
        val cappedEnd = if (nextSyncedStart != null && nextSyncedStart > w.startMs + 60L) {
            min(rawEnd, nextSyncedStart)
        } else {
            rawEnd
        }

        words[target.wordIndex] = w.copy(endMs = cappedEnd, isSynced = true, endLocked = true)
        lines[target.lineIndex] = recomputeLineBounds(line.copy(words = words))
        lastStampedCursor = target

        val nextCursor = nextRef ?: target
        val allDone = isAllSynced(lines)
        commitState(
            lines = lines,
            cursor = nextCursor,
            engineState = if (allDone) SyncEngineState.COMPLETED else SyncEngineState.SYNCING,
            holding = false,
            note = "Fin mantenido \"${w.text}\" -> ${LyricParsers.formatLrcTime(cappedEnd)}"
        )
    }

    // ---- UNDO / REDO / REWIND / RECOVERY OPERATIONS ----

    fun undo(): Boolean {
        val snap = undoStack.removeLastOrNull() ?: return false
        val cur = _state.value
        redoStack.addLast(SyncSnapshot(cur.lines, cur.cursor, cur.engineState))
        isSpaceKeyHeld = false
        holdStartCursor = null
        lastStampedCursor = null

        val report = computeDiagnostics(snap.lines)
        val restoredState = if (clock.isPlaying() && cur.isActive) {
            SyncEngineState.SYNCING
        } else {
            SyncEngineState.UNDO
        }
        _state.value = cur.copy(
            lines = snap.lines,
            cursor = snap.cursor,
            engineState = restoredState,
            holdingActiveWord = false,
            totalWords = report.totalWords,
            syncedWords = report.syncedWords,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            undoDepth = undoStack.size,
            redoDepth = redoStack.size,
            lastMarkedWordLabel = resolveClosableWordText(snap.lines, snap.cursor),
            diagnostics = report,
            lastTransitionNote = "Deshecha última operación"
        )
        onLyricsCommitted(snap.lines)
        onCursorChanged(snap.cursor)
        return true
    }

    fun redo(): Boolean {
        val snap = redoStack.removeLastOrNull() ?: return false
        val cur = _state.value
        undoStack.addLast(SyncSnapshot(cur.lines, cur.cursor, cur.engineState))
        isSpaceKeyHeld = false
        holdStartCursor = null
        lastStampedCursor = null

        val report = computeDiagnostics(snap.lines)
        val nextState = when {
            report.totalWords > 0 && report.syncedWords == report.totalWords -> SyncEngineState.COMPLETED
            else -> SyncEngineState.REDO
        }
        _state.value = cur.copy(
            lines = snap.lines,
            cursor = snap.cursor,
            engineState = nextState,
            holdingActiveWord = false,
            totalWords = report.totalWords,
            syncedWords = report.syncedWords,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            undoDepth = undoStack.size,
            redoDepth = redoStack.size,
            lastMarkedWordLabel = resolveClosableWordText(snap.lines, snap.cursor),
            diagnostics = report,
            lastTransitionNote = "Rehecha operación"
        )
        onLyricsCommitted(snap.lines)
        onCursorChanged(snap.cursor)
        return true
    }

    /**
     * Rewinds playback by 10 seconds and clears synchronization for any words
     * whose start timestamp lies within [targetMs, beforeMs], placing the cursor
     * at the first cleared word (or before the interval) so the user can re-sync smoothly.
     */
    fun rewindTenSecondsAndClearInterval(): Long {
        val cur = _state.value
        val beforeMs = clock.currentPositionMs()
        val targetMs = max(0L, beforeMs - 10_000L)
        clock.seekToMs(targetMs)

        var firstCleared: WordCursor? = null
        lastStampedCursor = null
        val newLines = cur.lines.mapIndexed { lIdx, line ->
            val updatedWords = line.words.mapIndexed { wIdx, word ->
                if (word.isSynced && word.startMs in targetMs..beforeMs) {
                    if (firstCleared == null) firstCleared = WordCursor(lIdx, wIdx)
                    word.copy(startMs = 0L, endMs = 0L, isSynced = false, endLocked = false)
                } else word
            }
            recomputeLineBounds(line.copy(words = updatedWords))
        }

        val targetCursor = firstCleared ?: findCursorAfterTimestamp(newLines, targetMs) ?: cur.cursor
        pushUndoSnapshot()
        commitState(
            lines = newLines,
            cursor = targetCursor,
            engineState = if (clock.isPlaying() && cur.isActive) SyncEngineState.SYNCING else SyncEngineState.PAUSED,
            holding = false,
            note = "Retroceso -10s (${LyricParsers.formatLrcTime(targetMs)}) e intervalo limpiado"
        )
        return targetMs
    }

    fun continueFromLastSynced(): WordCursor {
        val cur = _state.value
        val lines = cur.lines
        var lastSynced: WordCursor? = null
        var lastSyncedMs = 0L
        lines.forEachIndexed { lIdx, line ->
            line.words.forEachIndexed { wIdx, w ->
                if (w.isSynced) {
                    lastSynced = WordCursor(lIdx, wIdx)
                    lastSyncedMs = w.startMs
                }
            }
        }
        lastStampedCursor = lastSynced
        val resumeCursor = if (lastSynced == null) {
            WordCursor(0, 0)
        } else {
            nextWordRef(lines, lastSynced!!) ?: lastSynced!!
        }
        val seekTarget = max(0L, lastSyncedMs - 600L)
        clock.seekToMs(seekTarget)
        _state.value = cur.copy(
            cursor = resumeCursor,
            isActive = true,
            engineState = if (clock.isPlaying()) SyncEngineState.SYNCING else SyncEngineState.IDLE,
            lastMarkedWordLabel = resolveClosableWordText(lines, resumeCursor),
            lastTransitionNote = "Continuando desde última palabra sincronizada"
        )
        onCursorChanged(resumeCursor)
        return resumeCursor
    }

    fun resetFromSelectedWord(lineIndex: Int, wordIndex: Int) {
        val cur = _state.value
        val anchor = clampCursor(cur.lines, WordCursor(lineIndex, wordIndex))
        lastStampedCursor = null
        pushUndoSnapshot()
        val newLines = cur.lines.mapIndexed { lIdx, line ->
            val updatedWords = line.words.mapIndexed { wIdx, word ->
                val shouldReset = lIdx > anchor.lineIndex || (lIdx == anchor.lineIndex && wIdx >= anchor.wordIndex)
                if (shouldReset) word.copy(startMs = 0L, endMs = 0L, isSynced = false, endLocked = false) else word
            }
            recomputeLineBounds(line.copy(words = updatedWords))
        }
        commitState(
            lines = newLines,
            cursor = anchor,
            engineState = if (cur.isActive && clock.isPlaying()) SyncEngineState.SYNCING else SyncEngineState.PAUSED,
            holding = false,
            note = "Reiniciado desde palabra seleccionada"
        )
    }

    fun resetCurrentLine(lineIndex: Int = _state.value.cursor.lineIndex) {
        val cur = _state.value
        if (lineIndex !in cur.lines.indices) return
        lastStampedCursor = null
        pushUndoSnapshot()
        val newLines = cur.lines.mapIndexed { lIdx, line ->
            if (lIdx != lineIndex) line
            else {
                val cleared = line.words.map { it.copy(startMs = 0L, endMs = 0L, isSynced = false, endLocked = false) }
                recomputeLineBounds(line.copy(words = cleared))
            }
        }
        val nextCursor = WordCursor(lineIndex, 0)
        commitState(
            lines = newLines,
            cursor = nextCursor,
            engineState = if (cur.isActive && clock.isPlaying()) SyncEngineState.SYNCING else SyncEngineState.PAUSED,
            holding = false,
            note = "Línea #${lineIndex + 1} reiniciada (tiempos anteriores intactos)"
        )
    }

    fun resetFromCursorToEnd() {
        val c = _state.value.cursor
        resetFromSelectedWord(c.lineIndex, c.wordIndex)
    }

    fun resetAllTimestamps() {
        val cur = _state.value
        if (cur.lines.isEmpty()) return
        lastStampedCursor = null
        pushUndoSnapshot()
        val clearedLines = cur.lines.map { line ->
            val clearedWords = line.words.map { w ->
                w.copy(startMs = 0L, endMs = 0L, isSynced = false, endLocked = false)
            }
            line.copy(startMs = 0L, endMs = 0L, words = clearedWords)
        }
        val startCursor = WordCursor(0, 0)
        commitState(
            lines = clearedLines,
            cursor = startCursor,
            engineState = SyncEngineState.IDLE,
            holding = false,
            note = "Marcas de tiempo borradas (empezar desde cero)"
        )
    }

    // ---- ADJUST CURRENT WORD & WAVEFORM MARKER EDITING ----

    fun adjustWordTiming(
        lineIndex: Int,
        wordIndex: Int,
        newStartMs: Long,
        newEndMs: Long,
        pushHistory: Boolean = true
    ) {
        val cur = _state.value
        val line = cur.lines.getOrNull(lineIndex) ?: return
        if (wordIndex !in line.words.indices) return
        if (pushHistory) pushUndoSnapshot()

        val safeStart = max(0L, newStartMs)
        val safeEnd = max(safeStart + 60L, newEndMs)
        val newLines = cur.lines.toMutableList()
        val updatedWords = line.words.toMutableList()
        updatedWords[wordIndex] = updatedWords[wordIndex].copy(
            startMs = safeStart,
            endMs = safeEnd,
            isSynced = true
        )
        newLines[lineIndex] = recomputeLineBounds(line.copy(words = updatedWords))

        commitState(
            lines = newLines,
            cursor = WordCursor(lineIndex, wordIndex),
            engineState = if (isAllSynced(newLines)) SyncEngineState.COMPLETED else cur.engineState,
            holding = false,
            note = "Ajustada palabra \"${updatedWords[wordIndex].text}\""
        )
    }

    fun nudgeWord(
        lineIndex: Int,
        wordIndex: Int,
        deltaMs: Long,
        adjustStart: Boolean = true,
        adjustEnd: Boolean = true
    ) {
        val line = _state.value.lines.getOrNull(lineIndex) ?: return
        val word = line.words.getOrNull(wordIndex) ?: return
        val nextStart = if (adjustStart) max(0L, word.startMs + deltaMs) else word.startMs
        val rawEnd = if (adjustEnd) max(0L, word.endMs + deltaMs) else word.endMs
        val nextEnd = max(nextStart + 60L, rawEnd)
        adjustWordTiming(lineIndex, wordIndex, nextStart, nextEnd)
    }

    /**
     * Moves ONLY the targeted word marker from the waveform timeline without shifting any other word.
     */
    fun moveWordMarkerFromWaveform(lineIndex: Int, wordIndex: Int, newStartMs: Long, pushHistory: Boolean = true) {
        val cur = _state.value
        val line = cur.lines.getOrNull(lineIndex) ?: return
        val word = line.words.getOrNull(wordIndex) ?: return
        val dur = if (word.isSynced && word.endMs > word.startMs) word.endMs - word.startMs else 350L
        val safeStart = max(0L, newStartMs).let { s ->
            val maxDur = clock.durationMs()
            if (maxDur > 0L) min(s, maxDur) else s
        }
        val safeEnd = safeStart + max(80L, dur)
        adjustWordTiming(lineIndex, wordIndex, safeStart, safeEnd, pushHistory = pushHistory)
    }

    fun computeWordPreviewWindow(
        lineIndex: Int,
        wordIndex: Int,
        wordsBefore: Int = _state.value.previewWordsBefore,
        wordsAfter: Int = _state.value.previewWordsAfter
    ): Pair<Long, Long> {
        val lines = _state.value.lines
        val flat = flattenWords(lines)
        val flatIdx = flat.indexOfFirst { it.first.lineIndex == lineIndex && it.first.wordIndex == wordIndex }
        if (flatIdx < 0) return 0L to min(3000L, clock.durationMs().coerceAtLeast(3000L))

        val targetWord = flat[flatIdx].second
        var startIdx = max(0, flatIdx - wordsBefore.coerceAtLeast(0))
        while (startIdx < flatIdx && !flat[startIdx].second.isSynced) startIdx++

        var endIdx = min(flat.lastIndex, flatIdx + wordsAfter.coerceAtLeast(0))
        while (endIdx > flatIdx && !flat[endIdx].second.isSynced) endIdx--

        val startMs = if (flat[startIdx].second.isSynced) {
            flat[startIdx].second.startMs
        } else {
            max(0L, targetWord.startMs - 800L)
        }
        val endMs = if (flat[endIdx].second.isSynced) {
            max(startMs + 200L, flat[endIdx].second.endMs)
        } else {
            max(startMs + 600L, targetWord.endMs + 400L)
        }
        return startMs to endMs
    }

    fun stepWordCursor(delta: Int): WordCursor {
        val lines = _state.value.lines
        val flat = flattenWords(lines)
        if (flat.isEmpty()) return WordCursor(0, 0)
        val cur = _state.value.cursor
        val idx = flat.indexOfFirst { it.first == cur }.coerceAtLeast(0)
        val next = (idx + delta).coerceIn(0, flat.lastIndex)
        val target = flat[next].first
        _state.value = _state.value.copy(cursor = target)
        onCursorChanged(target)
        return target
    }

    fun highlightSweepCharsPerSec(lineIndex: Int, wordIndex: Int): Float {
        val w = _state.value.lines.getOrNull(lineIndex)?.words?.getOrNull(wordIndex) ?: return 0f
        if (!w.isSynced || w.endMs <= w.startMs) return 0f
        val sec = (w.endMs - w.startMs) / 1000f
        return w.text.length / max(0.05f, sec)
    }

    fun analyzeDiagnostics(): SyncDiagnosticReport = computeDiagnostics(_state.value.lines)

    // ---- INTERNAL HELPERS ----

    private fun pushUndoSnapshot() {
        val cur = _state.value
        undoStack.addLast(SyncSnapshot(cur.lines, cur.cursor, cur.engineState))
        while (undoStack.size > maxHistory) {
            undoStack.removeFirst()
        }
        redoStack.clear()
    }

    private fun commitState(
        lines: List<LyricLine>,
        cursor: WordCursor,
        engineState: SyncEngineState,
        holding: Boolean,
        note: String
    ) {
        val report = computeDiagnostics(lines)
        _state.value = _state.value.copy(
            lines = lines,
            cursor = cursor,
            engineState = engineState,
            holdingActiveWord = holding,
            totalWords = report.totalWords,
            syncedWords = report.syncedWords,
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            undoDepth = undoStack.size,
            redoDepth = redoStack.size,
            lastMarkedWordLabel = resolveClosableWordText(lines, cursor),
            diagnostics = report,
            lastTransitionNote = note
        )
        onLyricsCommitted(lines)
        onCursorChanged(cursor)
    }

    private fun resolveTargetWordToClose(lines: List<LyricLine>, curCursor: WordCursor): WordCursor? {
        lastStampedCursor?.let { ref ->
            if (lines.getOrNull(ref.lineIndex)?.words?.getOrNull(ref.wordIndex)?.isSynced == true) {
                return ref
            }
        }
        val prevRef = previousWordRef(lines, curCursor)
        val prevWord = prevRef?.let { lines.getOrNull(it.lineIndex)?.words?.getOrNull(it.wordIndex) }
        val curWord = lines.getOrNull(curCursor.lineIndex)?.words?.getOrNull(curCursor.wordIndex)
        if (prevRef != null && prevWord?.isSynced == true && curWord?.isSynced != true) {
            return prevRef
        }
        if (curWord?.isSynced == true) {
            return curCursor
        }
        if (prevRef != null && prevWord?.isSynced == true) {
            return prevRef
        }
        return null
    }

    private fun resolveClosableWordText(lines: List<LyricLine>, curCursor: WordCursor): String? {
        val ref = resolveTargetWordToClose(lines, curCursor) ?: return null
        return lines.getOrNull(ref.lineIndex)?.words?.getOrNull(ref.wordIndex)?.text
    }

    private fun normalizeLinesWithWords(lines: List<LyricLine>): List<LyricLine> {
        return lines.map { line ->
            if (line.words.isNotEmpty()) line
            else line.copy(words = LyricParsers.tokenizeUnsyncedWords(line.text))
        }
    }

    private fun recomputeLineBounds(line: LyricLine): LyricLine {
        val synced = line.words.filter { it.isSynced }
        if (synced.isEmpty()) return line
        val minStart = synced.minOf { it.startMs }
        val maxEnd = synced.maxOf { max(it.startMs + 80L, it.endMs) }
        return line.copy(startMs = minStart, endMs = maxEnd)
    }

    private fun computeDiagnostics(lines: List<LyricLine>): SyncDiagnosticReport {
        val flat = flattenWords(lines)
        val unsynced = mutableListOf<WordIssue>()
        val inverted = mutableListOf<WordIssue>()
        val overlaps = mutableListOf<WordIssue>()
        var syncedCount = 0

        flat.forEachIndexed { i, (ref, word) ->
            if (!word.isSynced) {
                unsynced.add(WordIssue(ref.lineIndex, ref.wordIndex, word.text, "Sin tiempo asignado"))
            } else {
                syncedCount++
                if (word.endMs <= word.startMs) {
                    inverted.add(WordIssue(ref.lineIndex, ref.wordIndex, word.text, "Fin (${word.endMs}ms) <= Inicio (${word.startMs}ms)"))
                }
                val next = flat.getOrNull(i + 1)
                if (next != null && next.second.isSynced) {
                    if (word.startMs > next.second.startMs) {
                        overlaps.add(WordIssue(ref.lineIndex, ref.wordIndex, word.text, "Inicio posterior a la siguiente palabra"))
                    } else if (word.endMs > next.second.startMs + 25L) {
                        overlaps.add(WordIssue(ref.lineIndex, ref.wordIndex, word.text, "Solapamiento (${word.endMs - next.second.startMs}ms) con \"${next.second.text}\""))
                    }
                }
            }
        }
        return SyncDiagnosticReport(
            totalWords = flat.size,
            syncedWords = syncedCount,
            unsyncedWords = unsynced,
            invertedTimings = inverted,
            anomalousOverlaps = overlaps
        )
    }

    private fun flattenWords(lines: List<LyricLine>): List<Pair<WordCursor, LyricWord>> {
        val out = ArrayList<Pair<WordCursor, LyricWord>>()
        lines.forEachIndexed { lIdx, line ->
            line.words.forEachIndexed { wIdx, word ->
                out.add(WordCursor(lIdx, wIdx) to word)
            }
        }
        return out
    }

    private fun isAllSynced(lines: List<LyricLine>): Boolean {
        val flat = flattenWords(lines)
        return flat.isNotEmpty() && flat.all { it.second.isSynced }
    }

    private fun findFirstUnsyncedOrStart(lines: List<LyricLine>): WordCursor {
        lines.forEachIndexed { lIdx, line ->
            line.words.forEachIndexed { wIdx, word ->
                if (!word.isSynced) return WordCursor(lIdx, wIdx)
            }
        }
        return WordCursor(0, 0)
    }

    private fun findCursorAfterTimestamp(lines: List<LyricLine>, tsMs: Long): WordCursor? {
        lines.forEachIndexed { lIdx, line ->
            line.words.forEachIndexed { wIdx, word ->
                if (!word.isSynced || word.startMs >= tsMs) return WordCursor(lIdx, wIdx)
            }
        }
        return null
    }

    private fun previousWordRef(lines: List<LyricLine>, cur: WordCursor): WordCursor? {
        val flat = flattenWords(lines)
        val idx = flat.indexOfFirst { it.first == cur }
        return if (idx > 0) flat[idx - 1].first else null
    }

    private fun nextWordRef(lines: List<LyricLine>, cur: WordCursor): WordCursor? {
        val flat = flattenWords(lines)
        val idx = flat.indexOfFirst { it.first == cur }
        return if (idx >= 0 && idx < flat.lastIndex) flat[idx + 1].first else null
    }

    private fun clampCursor(lines: List<LyricLine>, raw: WordCursor): WordCursor {
        if (lines.isEmpty()) return WordCursor(0, 0)
        val lIdx = raw.lineIndex.coerceIn(0, lines.lastIndex)
        val words = lines[lIdx].words
        if (words.isEmpty()) {
            val nonEmpty = lines.indexOfFirst { it.words.isNotEmpty() }
            return if (nonEmpty >= 0) WordCursor(nonEmpty, 0) else WordCursor(lIdx, 0)
        }
        return WordCursor(lIdx, raw.wordIndex.coerceIn(0, words.lastIndex))
    }
}
