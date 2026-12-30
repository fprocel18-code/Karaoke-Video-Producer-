package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.audio.AudioEngineState
import com.example.lyrics.LyricParsers
import com.example.model.*
import com.example.sync.ManualSyncState
import com.example.sync.WordCursor
import com.example.ui.components.AdjustCurrentWordDialog
import com.example.ui.components.KaraokeStageCanvas
import com.example.ui.components.SyncWaveformTimeline
import com.example.ui.theme.*
import com.example.ui.viewmodel.StudioUiState
import com.example.ui.viewmodel.StudioViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ManualSyncProScreen(
    project: KaraokeProject,
    uiState: StudioUiState,
    audioState: AudioEngineState,
    viewModel: StudioViewModel,
    onImportLyrics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val syncState by viewModel.manualSyncState.collectAsStateWithLifecycle()
    val haptic = LocalHapticFeedback.current

    var showAdjustDialog by remember { mutableStateOf(false) }
    var showCustomDelayDialog by remember { mutableStateOf(false) }
    var showResetMenu by remember { mutableStateOf(false) }
    var showResetAllConfirm by remember { mutableStateOf(false) }
    var showLivePreviewStage by remember { mutableStateOf(false) }
    var showToolsAccordion by rememberSaveable { mutableStateOf(false) }
    var addBelowTarget by remember { mutableStateOf<Pair<Int, LyricLine>?>(null) }

    // High-frequency AudioClock visual sampling during playback/review (timestamps themselves always read AudioClock directly)
    var liveClockMs by remember(audioState.positionMs) { mutableLongStateOf(audioState.positionMs) }
    LaunchedEffect(audioState.isPlaying) {
        if (audioState.isPlaying) {
            while (true) {
                withFrameNanos {
                    liveClockMs = viewModel.audioEngine.currentPositionMs()
                }
            }
        } else {
            liveClockMs = viewModel.audioEngine.currentPositionMs()
        }
    }

    val effectivePosMs = if (audioState.isPlaying) liveClockMs else audioState.positionMs

    if (syncState.lines.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Default.Lyrics, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(48.dp))
                Text("Importa una letra para Manual Sync Pro", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Carga un archivo TXT, LRC o SRT desde el botón inferior o la pestaña Letras para dividir automáticamente las palabras.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Button(
                    onClick = onImportLyrics,
                    modifier = Modifier.testTag("sync_pro_import_lyrics_btn")
                ) {
                    Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Importar letra")
                }
            }
        }
        return
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isWide = maxWidth >= 720.dp

        if (isWide) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                LazyColumn(
                    modifier = Modifier.weight(0.95f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    item {
                        SyncProHeaderConsole(
                            syncState = syncState,
                            audioState = audioState,
                            project = project,
                            effectivePosMs = effectivePosMs,
                            showLivePreviewStage = showLivePreviewStage,
                            onToggleLivePreview = { showLivePreviewStage = !showLivePreviewStage },
                            viewModel = viewModel
                        )
                    }
                    item {
                        SyncCompensationAndModeCard(
                            syncState = syncState,
                            onOpenCustomDelay = { showCustomDelayDialog = true },
                            viewModel = viewModel
                        )
                    }
                    item {
                        SyncWaveformTimeline(
                            peaks = uiState.waveformPeaks,
                            lines = syncState.lines,
                            selectedCursor = syncState.cursor,
                            positionMs = effectivePosMs,
                            durationMs = audioState.durationMs,
                            onSeekMs = { viewModel.audioEngine.seekToMs(it) },
                            onSelectWord = { l, w ->
                                viewModel.manualSyncEngine.selectCursor(l, w)
                            },
                            onDragWordMarker = { l, w, newMs, push ->
                                viewModel.manualSyncEngine.moveWordMarkerFromWaveform(l, w, newMs, push)
                            }
                        )
                    }
                    if (syncState.engineState == SyncEngineState.REVIEW) {
                        item {
                            SyncReviewDiagnosticsCard(
                                syncState = syncState,
                                effectivePosMs = effectivePosMs,
                                viewModel = viewModel
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier.weight(1.05f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (showLivePreviewStage) {
                        KaraokeStageCanvas(
                            project = project.copy(lyrics = syncState.lines),
                            positionMs = effectivePosMs,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(170.dp)
                        )
                    }
                    LyricsWordGridPanel(
                        syncState = syncState,
                        effectivePosMs = effectivePosMs,
                        onSelectWord = { l, w ->
                            viewModel.manualSyncEngine.selectCursor(l, w)
                            val word = syncState.lines.getOrNull(l)?.words?.getOrNull(w)
                            if (word != null && word.isSynced) {
                                viewModel.audioEngine.seekToMs(word.startMs)
                            }
                        },
                        onAddLineBelow = { l, line -> addBelowTarget = l to line },
                        onDeleteLine = { line -> viewModel.deleteLyricLine(line.id) },
                        modifier = Modifier.weight(1f)
                    )
                    SyncToolsAccordion(
                        expanded = showToolsAccordion,
                        onToggleExpanded = { showToolsAccordion = !showToolsAccordion },
                        syncState = syncState,
                        showResetMenu = showResetMenu,
                        onToggleResetMenu = { showResetMenu = it },
                        onOpenAdjustWord = { showAdjustDialog = true },
                        onRequestResetAll = { showResetAllConfirm = true },
                        viewModel = viewModel
                    )
                    PrimarySpaceSyncTouchPad(
                        syncState = syncState,
                        onSyncDown = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            viewModel.manualSyncEngine.onPrimarySyncDown()
                        },
                        onSyncUp = {
                            viewModel.manualSyncEngine.onPrimarySyncUp()
                        },
                        onMarkEnd = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            viewModel.manualSyncEngine.markEndOfCurrentWord()
                        }
                    )
                }
            }
        } else {
            // Compact portrait Android layout: header + immediately visible auto-scrolling lyrics + timeline + anchored Touch Sync Pad
            val portraitListState = rememberLazyListState()
            val gridFirstLineIdx = if (showLivePreviewStage) 3 else 2
            LaunchedEffect(syncState.cursor.lineIndex, syncState.engineState, syncState.lines.size, showLivePreviewStage) {
                val lineIdx = syncState.cursor.lineIndex
                if (lineIdx !in syncState.lines.indices) return@LaunchedEffect
                if (lineIdx == 0) {
                    if (syncState.engineState == SyncEngineState.IDLE &&
                        (portraitListState.firstVisibleItemIndex > 0 || portraitListState.firstVisibleItemScrollOffset > 0)
                    ) {
                        runCatching { portraitListState.animateScrollToItem(0) }
                    }
                    return@LaunchedEffect
                }
                val itemIdx = gridFirstLineIdx + lineIdx
                val layoutInfo = portraitListState.layoutInfo
                val viewportEnd = layoutInfo.viewportEndOffset
                val limit = if (viewportEnd <= 0) Int.MAX_VALUE else (viewportEnd * 0.80f).toInt()
                val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.index == itemIdx }
                val comfortablyVisible = itemInfo != null &&
                    itemInfo.offset >= 0 &&
                    (itemInfo.offset + itemInfo.size) <= limit
                if (!comfortablyVisible) {
                    runCatching {
                        portraitListState.animateScrollToItem((itemIdx - 1).coerceAtLeast(gridFirstLineIdx))
                    }
                }
            }

            Column(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = portraitListState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("sync_pro_portrait_list"),
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "header_console") {
                        SyncProHeaderConsole(
                            syncState = syncState,
                            audioState = audioState,
                            project = project,
                            effectivePosMs = effectivePosMs,
                            showLivePreviewStage = showLivePreviewStage,
                            onToggleLivePreview = { showLivePreviewStage = !showLivePreviewStage },
                            viewModel = viewModel
                        )
                    }
                    if (showLivePreviewStage) {
                        item(key = "live_preview_stage") {
                            KaraokeStageCanvas(
                                project = project.copy(lyrics = syncState.lines),
                                positionMs = effectivePosMs,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp)
                            )
                        }
                    }
                    item(key = "word_grid_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Palabras sincronizables", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                            Text(
                                text = "Verde: Listo • Blanco: Actual • Gris: Pendiente",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                    }
                    itemsIndexed(syncState.lines, key = { idx, line -> "sp_line_${line.id}_$idx" }) { lIdx, line ->
                        SyncLineWordsRow(
                            lineIndex = lIdx,
                            line = line,
                            selectedCursor = syncState.cursor,
                            isReviewing = syncState.engineState == SyncEngineState.REVIEW,
                            effectivePosMs = effectivePosMs,
                            onSelectWord = { l, w ->
                                viewModel.manualSyncEngine.selectCursor(l, w)
                                val word = syncState.lines.getOrNull(l)?.words?.getOrNull(w)
                                if (word != null && word.isSynced) {
                                    viewModel.audioEngine.seekToMs(word.startMs)
                                }
                            },
                            onAddLineBelow = { l, targetLine -> addBelowTarget = l to targetLine },
                            onDeleteLine = { targetLine -> viewModel.deleteLyricLine(targetLine.id) }
                        )
                    }
                    item(key = "waveform_timeline") {
                        SyncWaveformTimeline(
                            peaks = uiState.waveformPeaks,
                            lines = syncState.lines,
                            selectedCursor = syncState.cursor,
                            positionMs = effectivePosMs,
                            durationMs = audioState.durationMs,
                            onSeekMs = { viewModel.audioEngine.seekToMs(it) },
                            onSelectWord = { l, w ->
                                viewModel.manualSyncEngine.selectCursor(l, w)
                            },
                            onDragWordMarker = { l, w, newMs, push ->
                                viewModel.manualSyncEngine.moveWordMarkerFromWaveform(l, w, newMs, push)
                            }
                        )
                    }
                    if (syncState.engineState == SyncEngineState.REVIEW) {
                        item(key = "review_diagnostics") {
                            SyncReviewDiagnosticsCard(
                                syncState = syncState,
                                effectivePosMs = effectivePosMs,
                                viewModel = viewModel
                            )
                        }
                    }
                    item(key = "compensation_mode_card") {
                        SyncCompensationAndModeCard(
                            syncState = syncState,
                            onOpenCustomDelay = { showCustomDelayDialog = true },
                            viewModel = viewModel
                        )
                    }
                }

                // Pinned bottom control dock
                Surface(
                    color = StudioSurface,
                    tonalElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StudioOutline)
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SyncToolsAccordion(
                            expanded = showToolsAccordion,
                            onToggleExpanded = { showToolsAccordion = !showToolsAccordion },
                            syncState = syncState,
                            showResetMenu = showResetMenu,
                            onToggleResetMenu = { showResetMenu = it },
                            onOpenAdjustWord = { showAdjustDialog = true },
                            onRequestResetAll = { showResetAllConfirm = true },
                            viewModel = viewModel
                        )
                        PrimarySpaceSyncTouchPad(
                            syncState = syncState,
                            onSyncDown = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                viewModel.manualSyncEngine.onPrimarySyncDown()
                            },
                            onSyncUp = {
                                viewModel.manualSyncEngine.onPrimarySyncUp()
                            },
                            onMarkEnd = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                viewModel.manualSyncEngine.markEndOfCurrentWord()
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAdjustDialog) {
        val c = syncState.cursor
        val curWord = syncState.lines.getOrNull(c.lineIndex)?.words?.getOrNull(c.wordIndex)
        if (curWord != null) {
            AdjustCurrentWordDialog(
                word = curWord,
                cursor = c,
                stepMs = syncState.adjustStepMs,
                wordsBefore = syncState.previewWordsBefore,
                wordsAfter = syncState.previewWordsAfter,
                onStepChange = { viewModel.manualSyncEngine.setAdjustStepMs(it) },
                onPreviewWindowChange = { b, a -> viewModel.setSyncPreviewWindow(b, a) },
                onApplyTiming = { s, e -> viewModel.manualSyncEngine.adjustWordTiming(c.lineIndex, c.wordIndex, s, e) },
                onPlayContext = { loop -> viewModel.playWordPreview(c.lineIndex, c.wordIndex, loop) },
                onStopPreview = { viewModel.stopFragmentPlayback() },
                onPrevWord = { viewModel.manualSyncEngine.stepWordCursor(-1) },
                onNextWord = { viewModel.manualSyncEngine.stepWordCursor(1) },
                onDismiss = { showAdjustDialog = false }
            )
        } else {
            showAdjustDialog = false
        }
    }

    addBelowTarget?.let { (lineIdx, refLine) ->
        AddLineBelowDialog(
            lineNumber = lineIdx + 1,
            referenceText = refLine.text,
            onConfirm = { newText ->
                viewModel.insertLyricLineAfter(refLine.id, newText)
                addBelowTarget = null
            },
            onDismiss = { addBelowTarget = null }
        )
    }

    if (showResetAllConfirm) {
        ResetSyncTimestampsDialog(
            onConfirm = { viewModel.resetAllSyncTimestamps() },
            onDismiss = { showResetAllConfirm = false }
        )
    }

    if (showCustomDelayDialog) {
        var customInput by remember(syncState.responseDelayMs) { mutableStateOf(syncState.responseDelayMs.toString()) }
        AlertDialog(
            onDismissRequest = { showCustomDelayDialog = false },
            containerColor = StudioSurface,
            title = { Text("Synchronization Response Delay") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Compensación humana en milisegundos (0–600 ms). Independiente de la calibración de micrófono.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    OutlinedTextField(
                        value = customInput,
                        onValueChange = { customInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Milisegundos") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sync_pro_custom_delay_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val ms = customInput.toIntOrNull()?.coerceIn(0, 600) ?: 150
                        viewModel.setSyncResponseDelay(ms)
                        showCustomDelayDialog = false
                    },
                    modifier = Modifier.testTag("sync_pro_custom_delay_confirm")
                ) { Text("Aplicar") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDelayDialog = false }) { Text("Cancelar") }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncProHeaderConsole(
    syncState: ManualSyncState,
    audioState: AudioEngineState,
    project: KaraokeProject,
    effectivePosMs: Long,
    showLivePreviewStage: Boolean,
    onToggleLivePreview: () -> Unit,
    viewModel: StudioViewModel
) {
    val activeWord = syncState.lines.getOrNull(syncState.cursor.lineIndex)
        ?.words?.getOrNull(syncState.cursor.wordIndex)
    val stateColor = when (syncState.engineState) {
        SyncEngineState.SYNCING -> ElectricCyan
        SyncEngineState.COMPLETED -> StudioEmerald
        SyncEngineState.REVIEW -> VividViolet
        SyncEngineState.PAUSED -> StudioAmber
        SyncEngineState.UNDO, SyncEngineState.REDO -> NeonViolet
        else -> TextSecondary
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = stateColor.copy(alpha = 0.18f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.border(1.dp, stateColor, RoundedCornerShape(8.dp))
                    ) {
                        Text(
                            text = syncState.engineState.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = stateColor,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("sync_pro_state_badge")
                        )
                    }
                    Text(
                        text = "${syncState.syncedWords}/${syncState.totalWords} palabras (${(syncState.progressFraction * 100).toInt()}%)",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextPrimary,
                        modifier = Modifier.testTag("sync_pro_progress_text")
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(
                        onClick = {
                            if (audioState.isPlaying) viewModel.audioEngine.pause()
                            else viewModel.audioEngine.play()
                        },
                        modifier = Modifier.testTag("sync_pro_play_pause_btn")
                    ) {
                        Icon(
                            if (audioState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (audioState.isPlaying) "Pausar" else "Reproducir"
                        )
                    }
                    IconButton(
                        onClick = onToggleLivePreview,
                        modifier = Modifier.testTag("sync_pro_stage_toggle_btn")
                    ) {
                        Icon(
                            Icons.Default.Tv,
                            contentDescription = "Alternar vista de escenario",
                            tint = if (showLivePreviewStage) ElectricCyan else TextSecondary
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { syncState.progressFraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
                color = if (syncState.engineState == SyncEngineState.COMPLETED) StudioEmerald else ElectricCyan,
                trackColor = StudioSurfaceHigh
            )

            // Action & Speed Row
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = {
                        if (syncState.isActive && syncState.engineState != SyncEngineState.REVIEW) {
                            viewModel.manualSyncEngine.deactivateManualSyncPro()
                        } else {
                            viewModel.manualSyncEngine.activateManualSyncPro(startPlayback = true)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (syncState.isActive) ElectricBlue else VividViolet
                    ),
                    modifier = Modifier.testTag("sync_pro_activate_btn")
                ) {
                    Icon(Icons.Default.FlashOn, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (syncState.isActive) "Sync Pro Activo" else "Activar Manual Sync Pro")
                }

                FilledTonalButton(
                    onClick = {
                        if (syncState.engineState == SyncEngineState.REVIEW) {
                            viewModel.manualSyncEngine.exitReviewMode()
                        } else {
                            viewModel.manualSyncEngine.enterReviewMode()
                        }
                    },
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (syncState.engineState == SyncEngineState.REVIEW) VividViolet else StudioSurfaceHigh
                    ),
                    modifier = Modifier.testTag("sync_pro_review_btn")
                ) {
                    Icon(Icons.Default.RateReview, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(if (syncState.engineState == SyncEngineState.REVIEW) "Salir Revisión" else "Revisar")
                }

                // Slow preview speeds (1.0x, 0.75x, 0.5x)
                listOf(1.0f to "1.0x", 0.75f to "0.75x", 0.5f to "0.5x").forEach { (spd, label) ->
                    val selected = kotlin.math.abs(audioState.playbackSpeed - spd) < 0.04f
                    FilterChip(
                        selected = selected,
                        onClick = { viewModel.audioEngine.setSpeed(spd) },
                        label = { Text(label) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("sync_pro_speed_${label.replace(".", "")}")
                    )
                }
            }

            // 4 Presentation Modes sharing the exact same timing model
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Presentación:", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                LyricDisplayMode.entries.forEach { mode ->
                    FilterChip(
                        selected = project.playerStyle.displayMode == mode,
                        onClick = {
                            viewModel.updatePlayerStyle { it.copy(displayMode = mode) }
                        },
                        label = { Text(mode.displayName, maxLines = 1) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("sync_pro_display_${mode.name.lowercase()}")
                    )
                }
            }

            val nextText = activeWord?.let {
                "Cursor -> Línea #${syncState.cursor.lineIndex + 1}: \"${it.text}\" (${LyricParsers.formatLrcTime(effectivePosMs)})"
            } ?: "Sin palabras pendientes"
            Text(
                text = syncState.lastTransitionNote.ifBlank { nextText },
                style = MaterialTheme.typography.labelSmall,
                color = ElectricCyan,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncCompensationAndModeCard(
    syncState: ManualSyncState,
    onOpenCustomDelay: () -> Unit,
    viewModel: StudioViewModel
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Synchronization Response Delay: ${if (syncState.compensationEnabled) "${syncState.responseDelayMs} ms" else "Desactivado (${syncState.responseDelayMs} ms)"}",
                        style = MaterialTheme.typography.labelLarge,
                        color = TextPrimary,
                        modifier = Modifier.testTag("sync_pro_delay_label")
                    )
                    Text(
                        text = "Compensa el tiempo de reacción humano (predeterminado 150 ms). Independiente de la latencia del micrófono.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
                Switch(
                    checked = syncState.compensationEnabled,
                    onCheckedChange = { viewModel.setSyncCompensationEnabled(it) },
                    modifier = Modifier.testTag("sync_pro_delay_switch")
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(0, 50, 100, 150, 200, 250, 300).forEach { preset ->
                    FilterChip(
                        selected = syncState.responseDelayMs == preset && syncState.compensationEnabled,
                        onClick = {
                            viewModel.setSyncCompensationEnabled(true)
                            viewModel.setSyncResponseDelay(preset)
                        },
                        label = { Text("${preset}ms") },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("sync_pro_delay_preset_$preset")
                    )
                }
                OutlinedButton(
                    onClick = onOpenCustomDelay,
                    modifier = Modifier.testTag("sync_pro_delay_custom_btn")
                ) {
                    Text("Personalizado")
                }
            }

            HorizontalDivider(color = StudioOutline)

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Modo de captura", style = MaterialTheme.typography.labelLarge, color = TextPrimary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SyncCaptureMode.entries.forEach { mode ->
                        FilterChip(
                            selected = syncState.captureMode == mode,
                            onClick = { viewModel.setSyncCaptureMode(mode) },
                            label = { Text(mode.displayName) },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("sync_pro_capture_${mode.name.lowercase()}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsWordGridPanel(
    syncState: ManualSyncState,
    effectivePosMs: Long,
    onSelectWord: (lineIndex: Int, wordIndex: Int) -> Unit,
    onAddLineBelow: (lineIndex: Int, line: LyricLine) -> Unit,
    onDeleteLine: (line: LyricLine) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    LaunchedEffect(syncState.cursor.lineIndex) {
        if (syncState.cursor.lineIndex in syncState.lines.indices) {
            listState.animateScrollToItem(syncState.cursor.lineIndex)
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
    ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            itemsIndexed(syncState.lines, key = { idx, line -> "${line.id}_$idx" }) { lIdx, line ->
                SyncLineWordsRow(
                    lineIndex = lIdx,
                    line = line,
                    selectedCursor = syncState.cursor,
                    isReviewing = syncState.engineState == SyncEngineState.REVIEW,
                    effectivePosMs = effectivePosMs,
                    onSelectWord = onSelectWord,
                    onAddLineBelow = onAddLineBelow,
                    onDeleteLine = onDeleteLine
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncLineWordsRow(
    lineIndex: Int,
    line: LyricLine,
    selectedCursor: WordCursor,
    isReviewing: Boolean,
    effectivePosMs: Long,
    onSelectWord: (lineIndex: Int, wordIndex: Int) -> Unit,
    onAddLineBelow: (lineIndex: Int, line: LyricLine) -> Unit,
    onDeleteLine: (line: LyricLine) -> Unit
) {
    val isCurrentLine = lineIndex == selectedCursor.lineIndex
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isCurrentLine) StudioSurfaceHigh.copy(alpha = 0.65f) else StudioBackground.copy(alpha = 0.55f))
            .border(
                width = if (isCurrentLine) 1.dp else 0.5.dp,
                color = if (isCurrentLine) VividViolet else StudioOutline,
                shape = RoundedCornerShape(10.dp)
            )
            .padding(start = 8.dp, end = 2.dp, top = 2.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "#${lineIndex + 1} [${LyricParsers.formatLrcTime(line.startMs)} → ${LyricParsers.formatLrcTime(line.endMs)}]",
                style = MaterialTheme.typography.labelSmall,
                color = if (isCurrentLine) ElectricCyan else TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { onAddLineBelow(lineIndex, line) },
                    modifier = Modifier.testTag("sync_pro_add_below_btn_$lineIndex")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Agregar línea debajo",
                        tint = ElectricCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = { onDeleteLine(line) },
                    modifier = Modifier.testTag("sync_pro_delete_line_btn_$lineIndex")
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Eliminar línea",
                        tint = StudioCoral,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            line.words.forEachIndexed { wIdx, word ->
                val isSelected = isCurrentLine && selectedCursor.wordIndex == wIdx
                val sweepProgress = if (isReviewing && word.isSynced) {
                    LyricParsers.computeWordProgress(line, wIdx, effectivePosMs, 0L)
                } else 0f

                val bgColor = when {
                    isSelected -> ElectricBlue.copy(alpha = 0.35f)
                    word.isSynced -> StudioEmerald.copy(alpha = 0.22f)
                    else -> StudioSurfaceHigh
                }
                val borderColor = when {
                    isSelected -> Color.White
                    word.isSynced -> StudioEmerald.copy(alpha = 0.7f)
                    else -> StudioOutline
                }
                val textColor = when {
                    isSelected -> Color.White
                    word.isSynced -> StudioEmerald
                    else -> TextSecondary
                }

                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .background(bgColor)
                        .border(if (isSelected) 2.dp else 1.dp, borderColor, RoundedCornerShape(8.dp))
                        .clickable { onSelectWord(lineIndex, wIdx) }
                        .testTag("sync_pro_word_${lineIndex}_${wIdx}")
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = word.text,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isSelected || sweepProgress in 0.05f..0.99f) FontWeight.Bold else FontWeight.Medium,
                            color = if (sweepProgress in 0.05f..1f) ElectricCyan else textColor
                        )
                        if (word.isSynced) {
                            Text(
                                text = LyricParsers.formatLrcTime(word.startMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) Color.White.copy(alpha = 0.9f) else TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SyncReviewDiagnosticsCard(
    syncState: ManualSyncState,
    effectivePosMs: Long,
    viewModel: StudioViewModel
) {
    val c = syncState.cursor
    val sweepSpeed = remember(syncState.lines, c) {
        viewModel.manualSyncEngine.highlightSweepCharsPerSec(c.lineIndex, c.wordIndex)
    }
    val report = syncState.diagnostics

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StudioSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, VividViolet, RoundedCornerShape(14.dp))
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Modo Revisión y Diagnóstico", style = MaterialTheme.typography.titleMedium, color = VividViolet)
                Text(
                    text = "Barrido: ${"%.1f".format(sweepSpeed)} chars/s",
                    style = MaterialTheme.typography.labelMedium,
                    color = ElectricCyan
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(
                    onClick = { viewModel.playLinePreview(c.lineIndex, loop = false) },
                    modifier = Modifier.weight(1f).testTag("sync_pro_review_play_line")
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Línea #${c.lineIndex + 1}")
                }
                FilledTonalButton(
                    onClick = { viewModel.playLinePreview(c.lineIndex, loop = true) },
                    modifier = Modifier.weight(1f).testTag("sync_pro_review_loop_line")
                ) {
                    Icon(Icons.Default.Loop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Bucle línea")
                }
                OutlinedButton(
                    onClick = { viewModel.stopFragmentPlayback() },
                    modifier = Modifier.testTag("sync_pro_review_stop")
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "Detener fragmento", modifier = Modifier.size(18.dp))
                }
            }

            if (!report.hasIssues) {
                Text(
                    text = "Sin anomalías detectadas (${report.syncedWords}/${report.totalWords} palabras correctas).",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioEmerald
                )
            } else {
                Text(
                    text = "Pendientes: ${report.unsyncedWords.size} • Invertidas: ${report.invertedTimings.size} • Solapamientos: ${report.anomalousOverlaps.size}",
                    style = MaterialTheme.typography.labelSmall,
                    color = StudioAmber
                )
                val firstIssues = (report.invertedTimings + report.anomalousOverlaps + report.unsyncedWords).take(6)
                firstIssues.forEach { issue ->
                    Surface(
                        color = StudioBackground,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, StudioOutline, RoundedCornerShape(8.dp))
                            .clickable {
                                viewModel.manualSyncEngine.selectCursor(issue.lineIndex, issue.wordIndex)
                                val w = syncState.lines.getOrNull(issue.lineIndex)?.words?.getOrNull(issue.wordIndex)
                                if (w != null && w.isSynced) viewModel.audioEngine.seekToMs(w.startMs)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "L${issue.lineIndex + 1} \"${issue.wordText}\"",
                                style = MaterialTheme.typography.labelMedium,
                                color = TextPrimary
                            )
                            Text(
                                text = issue.reason,
                                style = MaterialTheme.typography.labelSmall,
                                color = StudioCoral
                            )
                        }
                    }
                }
            }

            // Live clock readout during review
            Text(
                text = "AudioClock: ${LyricParsers.formatLrcTime(effectivePosMs)}",
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted
            )
        }
    }
}

@Composable
private fun SyncToolsAccordion(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    syncState: ManualSyncState,
    showResetMenu: Boolean,
    onToggleResetMenu: (Boolean) -> Unit,
    onOpenAdjustWord: () -> Unit,
    onRequestResetAll: () -> Unit,
    viewModel: StudioViewModel
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(
            color = if (expanded) StudioSurfaceHigh else StudioSurfaceVariant,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .border(1.dp, if (expanded) ElectricCyan.copy(alpha = 0.55f) else StudioOutline, RoundedCornerShape(10.dp))
                .clickable(onClick = onToggleExpanded)
                .testTag("sync_pro_tools_accordion_btn")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = if (expanded) ElectricCyan else TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (expanded) "Ocultar herramientas" else "Herramientas de edición",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (expanded) ElectricCyan else TextPrimary
                    )
                    if (!expanded && syncState.undoDepth > 0) {
                        Surface(
                            color = VividViolet.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "${syncState.undoDepth} hist.",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextPrimary,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Contraer herramientas" else "Expandir herramientas",
                    tint = TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Box(modifier = Modifier.padding(top = 8.dp)) {
                SyncRecoveryToolbar(
                    syncState = syncState,
                    showResetMenu = showResetMenu,
                    onToggleResetMenu = onToggleResetMenu,
                    onOpenAdjustWord = onOpenAdjustWord,
                    onRequestResetAll = onRequestResetAll,
                    viewModel = viewModel
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncRecoveryToolbar(
    syncState: ManualSyncState,
    showResetMenu: Boolean,
    onToggleResetMenu: (Boolean) -> Unit,
    onOpenAdjustWord: () -> Unit,
    onRequestResetAll: () -> Unit,
    viewModel: StudioViewModel
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        FilledTonalButton(
            onClick = { viewModel.manualSyncEngine.undo() },
            enabled = syncState.canUndo,
            modifier = Modifier.testTag("sync_pro_undo_btn")
        ) {
            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Deshacer (${syncState.undoDepth})")
        }
        FilledTonalButton(
            onClick = { viewModel.manualSyncEngine.redo() },
            enabled = syncState.canRedo,
            modifier = Modifier.testTag("sync_pro_redo_btn")
        ) {
            Icon(Icons.AutoMirrored.Filled.Redo, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Rehacer")
        }
        FilledTonalButton(
            onClick = { viewModel.manualSyncEngine.rewindTenSecondsAndClearInterval() },
            modifier = Modifier.testTag("sync_pro_rewind_10s_btn")
        ) {
            Icon(Icons.Default.Replay10, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("-10s")
        }
        OutlinedButton(
            onClick = { viewModel.manualSyncEngine.continueFromLastSynced() },
            modifier = Modifier.testTag("sync_pro_continue_btn")
        ) {
            Text("Continuar última")
        }
        OutlinedButton(
            onClick = onOpenAdjustWord,
            modifier = Modifier.testTag("sync_pro_adjust_word_btn")
        ) {
            Icon(Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(4.dp))
            Text("Ajustar palabra")
        }

        Box {
            OutlinedButton(
                onClick = { onToggleResetMenu(true) },
                modifier = Modifier.testTag("sync_pro_reset_menu_btn")
            ) {
                Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Reiniciar")
            }
            DropdownMenu(
                expanded = showResetMenu,
                onDismissRequest = { onToggleResetMenu(false) }
            ) {
                DropdownMenuItem(
                    text = { Text("Reiniciar línea actual") },
                    onClick = {
                        viewModel.manualSyncEngine.resetCurrentLine()
                        onToggleResetMenu(false)
                    }
                )
                DropdownMenuItem(
                    text = { Text("Reiniciar desde palabra seleccionada") },
                    onClick = {
                        val c = syncState.cursor
                        viewModel.manualSyncEngine.resetFromSelectedWord(c.lineIndex, c.wordIndex)
                        onToggleResetMenu(false)
                    }
                )
                DropdownMenuItem(
                    text = { Text("Reiniciar desde cursor hasta el final") },
                    onClick = {
                        viewModel.manualSyncEngine.resetFromCursorToEnd()
                        onToggleResetMenu(false)
                    }
                )
                HorizontalDivider(color = StudioOutline)
                DropdownMenuItem(
                    text = { Text("Borrar todas las marcas (desde cero)", color = StudioCoral) },
                    modifier = Modifier.testTag("sync_pro_reset_all_timestamps_item"),
                    onClick = {
                        onToggleResetMenu(false)
                        onRequestResetAll()
                    }
                )
            }
        }
    }
}

@Composable
private fun PrimarySpaceSyncTouchPad(
    syncState: ManualSyncState,
    onSyncDown: () -> Unit,
    onSyncUp: () -> Unit,
    onMarkEnd: () -> Unit
) {
    val activeWord = syncState.lines.getOrNull(syncState.cursor.lineIndex)
        ?.words?.getOrNull(syncState.cursor.wordIndex)
    val canCloseMark = syncState.holdingActiveWord || syncState.lastMarkedWordLabel != null

    val markContainerColor = when {
        syncState.holdingActiveWord -> StudioEmerald
        syncState.engineState == SyncEngineState.COMPLETED -> StudioEmerald.copy(alpha = 0.85f)
        else -> ElectricBlue
    }
    val endContainerColor = when {
        syncState.holdingActiveWord -> StudioCoral
        canCloseMark -> VividViolet
        else -> StudioSurfaceHigh
    }
    val endBorderColor = when {
        syncState.holdingActiveWord -> Color.White
        canCloseMark -> NeonViolet
        else -> StudioOutline
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left half: Mark start of current word & advance
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = markContainerColor,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 64.dp)
                .border(
                    width = 2.dp,
                    color = if (syncState.holdingActiveWord) Color.White else ElectricCyan,
                    shape = RoundedCornerShape(16.dp)
                )
                .testTag("sync_pro_space_btn")
                .pointerInput(syncState.captureMode) {
                    detectTapGestures(
                        onPress = {
                            onSyncDown()
                            try {
                                awaitRelease()
                            } finally {
                                onSyncUp()
                            }
                        }
                    )
                }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            syncState.holdingActiveWord -> "SOLTAR"
                            syncState.captureMode == SyncCaptureMode.DURATION_HOLD -> "MANTENER"
                            syncState.engineState == SyncEngineState.COMPLETED -> "RESINCRONIZAR"
                            else -> "MARCAR"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = activeWord?.let { "\"${it.text}\"" } ?: "Completado",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.92f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Default.SpaceBar,
                    contentDescription = "Marcar inicio de palabra",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        // Right half: Stamp explicit end timestamp on the last marked word & lock it
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = endContainerColor,
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 64.dp)
                .border(
                    width = 2.dp,
                    color = endBorderColor,
                    shape = RoundedCornerShape(16.dp)
                )
                .clip(RoundedCornerShape(16.dp))
                .clickable(enabled = canCloseMark, onClick = onMarkEnd)
                .testTag("sync_pro_end_mark_btn")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "FIN MARCA",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (canCloseMark) Color.White else TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = syncState.lastMarkedWordLabel?.let { "Cerrar \"$it\"" } ?: "Sin palabra",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (canCloseMark) Color.White.copy(alpha = 0.92f) else TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Default.Stop,
                    contentDescription = "Finalizar marca de tiempo actual",
                    tint = if (canCloseMark) Color.White else TextMuted,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddLineBelowDialog(
    lineNumber: Int,
    referenceText: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var lineText by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Agregar línea debajo de #$lineNumber",
                style = MaterialTheme.typography.titleLarge,
                color = TextPrimary
            )
            Text(
                text = "Después de: \"$referenceText\"",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            OutlinedTextField(
                value = lineText,
                onValueChange = { lineText = it },
                placeholder = { Text("Escribe la nueva línea de letra...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("add_line_below_input")
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) {
                    Text("Cancelar")
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { onConfirm(lineText) },
                    enabled = lineText.isNotBlank(),
                    modifier = Modifier.testTag("confirm_add_line_below_btn")
                ) {
                    Text("Agregar")
                }
            }
        }
    }
}
