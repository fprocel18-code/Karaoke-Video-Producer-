package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.audio.AudioEngineState
import com.example.lyrics.LyricParsers
import com.example.model.KaraokeProject
import com.example.model.LyricLine
import com.example.ui.components.InteractiveWaveformView
import com.example.ui.components.StudioSliderRow
import com.example.ui.theme.*
import com.example.ui.viewmodel.StudioTab
import com.example.ui.viewmodel.StudioUiState
import com.example.ui.viewmodel.StudioViewModel

@Composable
fun CreateStudioScreen(
    uiState: StudioUiState,
    audioState: AudioEngineState,
    viewModel: StudioViewModel,
    onImportAudio: () -> Unit,
    onImportLyrics: () -> Unit,
    onImportPhoto: () -> Unit,
    onImportVideo: () -> Unit,
    onOpenPlayer: () -> Unit,
    onSaveLyricsToUri: (com.example.model.ExportFormat) -> Unit,
    onSaveHeavyExportToUri: (com.example.model.ExportFormat) -> Unit,
    onShareFile: (String, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val project = uiState.activeProject
    val syncFocusRequester = remember { FocusRequester() }

    LaunchedEffect(uiState.activeStudioTab) {
        if (uiState.activeStudioTab == StudioTab.SYNC_PRO) {
            runCatching { syncFocusRequester.requestFocus() }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBackground)
            .focusRequester(syncFocusRequester)
            .focusable()
            .onPreviewKeyEvent { keyEvent ->
                when (uiState.activeStudioTab) {
                    StudioTab.SYNC_PRO -> {
                        when (keyEvent.key) {
                            Key.Spacebar -> {
                                when (keyEvent.type) {
                                    KeyEventType.KeyDown -> {
                                        val isRepeat = keyEvent.nativeKeyEvent.repeatCount > 0
                                        viewModel.manualSyncEngine.onSpaceKeyDown(isRepeat)
                                        true
                                    }
                                    KeyEventType.KeyUp -> {
                                        viewModel.manualSyncEngine.onSpaceKeyUp()
                                        true
                                    }
                                    else -> true
                                }
                            }
                            Key.Backspace -> {
                                if (keyEvent.type == KeyEventType.KeyDown && keyEvent.nativeKeyEvent.repeatCount == 0) {
                                    viewModel.manualSyncEngine.undo()
                                } else false
                            }
                            Key.E -> {
                                if (keyEvent.type == KeyEventType.KeyDown && keyEvent.nativeKeyEvent.repeatCount == 0) {
                                    viewModel.manualSyncEngine.markEndOfCurrentWord()
                                } else false
                            }
                            else -> false
                        }
                    }
                    StudioTab.LYRICS -> {
                        if (keyEvent.type == KeyEventType.KeyDown) {
                            when (keyEvent.key) {
                                Key.S, Key.Enter -> {
                                    viewModel.markLiveLineStart()
                                    true
                                }
                                Key.E -> {
                                    viewModel.markLiveLineEnd()
                                    true
                                }
                                Key.Spacebar -> {
                                    if (audioState.isPlaying) viewModel.audioEngine.pause() else viewModel.audioEngine.play()
                                    true
                                }
                                else -> false
                            }
                        } else false
                    }
                    else -> false
                }
            }
    ) {
        // Studio Project Header
        Surface(
            color = StudioSurface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = project?.name ?: "Ningún proyecto activo",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (project != null) {
                                "${project.artist.ifBlank { "Artista sin definir" }} • ${LyricParsers.formatClock(audioState.positionMs)} / ${LyricParsers.formatClock(audioState.durationMs)}"
                            } else {
                                "Crea un proyecto o importa una canción para empezar"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                    if (project != null) {
                        FilledTonalButton(
                            onClick = onOpenPlayer,
                            modifier = Modifier.testTag("studio_open_player_btn")
                        ) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Karaoke")
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))

                // 6-Tab Minimalist Studio Bar
                PrimaryScrollableTabRow(
                    selectedTabIndex = StudioTab.entries.indexOf(uiState.activeStudioTab).coerceAtLeast(0),
                    containerColor = StudioSurface,
                    edgePadding = 0.dp,
                    divider = {}
                ) {
                    StudioTab.entries.forEach { tab ->
                        Tab(
                            selected = uiState.activeStudioTab == tab,
                            onClick = { viewModel.setStudioTab(tab) },
                            text = { Text(tab.label, maxLines = 1) },
                            modifier = Modifier.testTag("studio_tab_${tab.name.lowercase()}")
                        )
                    }
                }
            }
        }

        if (project == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(Icons.Default.GraphicEq, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(52.dp))
                    Text("No hay proyecto seleccionado", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Importa una canción desde tu dispositivo o crea un proyecto nuevo.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = { viewModel.createNewProject("Nuevo Karaoke") }) {
                            Text("Nuevo proyecto")
                        }
                        OutlinedButton(onClick = onImportAudio) {
                            Text("Importar audio")
                        }
                    }
                }
            }
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (uiState.activeStudioTab) {
                    StudioTab.AUDIO -> AudioWaveformTab(
                        project = project,
                        uiState = uiState,
                        audioState = audioState,
                        viewModel = viewModel,
                        onImportAudio = onImportAudio
                    )
                    StudioTab.LYRICS -> LyricsSyncEditorTab(
                        project = project,
                        uiState = uiState,
                        audioState = audioState,
                        viewModel = viewModel,
                        onImportLyrics = onImportLyrics
                    )
                    StudioTab.SYNC_PRO -> ManualSyncProScreen(
                        project = project,
                        uiState = uiState,
                        audioState = audioState,
                        viewModel = viewModel,
                        onImportLyrics = onImportLyrics
                    )
                    StudioTab.WORDS -> WordByWordSyncTab(
                        project = project,
                        uiState = uiState,
                        audioState = audioState,
                        viewModel = viewModel
                    )
                    StudioTab.VIDEO -> VideoComposerTab(
                        project = project,
                        audioState = audioState,
                        viewModel = viewModel,
                        onImportPhoto = onImportPhoto,
                        onImportVideo = onImportVideo
                    )
                    StudioTab.EXPORT -> ExportStudioTab(
                        project = project,
                        uiState = uiState,
                        viewModel = viewModel,
                        onSaveLyricsToUri = onSaveLyricsToUri,
                        onSaveHeavyExportToUri = onSaveHeavyExportToUri,
                        onShareFile = onShareFile,
                        onConfigureVideo = { viewModel.setStudioTab(StudioTab.VIDEO) }
                    )
                }
            }

            if (uiState.activeStudioTab != StudioTab.AUDIO) {
                StudioMiniPlayerBar(
                    audioState = audioState,
                    isDecodingAudio = uiState.isDecodingAudio,
                    trackTitle = project.name,
                    onPlayPause = {
                        if (audioState.isPlaying) viewModel.audioEngine.pause() else viewModel.audioEngine.play()
                    },
                    onSeekMs = { viewModel.audioEngine.seekToMs(it) },
                    onSeekRelative = { viewModel.seekRelative(it) }
                )
            }
        }
    }
}

@Composable
private fun StudioMiniPlayerBar(
    audioState: AudioEngineState,
    isDecodingAudio: Boolean,
    trackTitle: String,
    onPlayPause: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onSeekRelative: (Long) -> Unit
) {
    val maxDur = audioState.durationMs.coerceAtLeast(1000L)
    var isDragging by remember { mutableStateOf(false) }
    var dragPosMs by remember { mutableFloatStateOf(audioState.positionMs.toFloat()) }
    val displayMs = if (isDragging) dragPosMs.toLong() else audioState.positionMs
    val canControlAudio = audioState.hasMusicLoaded || audioState.hasVoiceLoaded || audioState.durationMs > 0L

    Surface(
        color = StudioSurface,
        tonalElevation = 6.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("studio_mini_player_bar")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = StudioOutline)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    FilledIconButton(
                        onClick = onPlayPause,
                        enabled = !isDecodingAudio && canControlAudio,
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = ElectricBlue),
                        modifier = Modifier.size(48.dp).testTag("mini_player_play_pause_btn")
                    ) {
                        if (isDecodingAudio) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = if (audioState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (audioState.isPlaying) "Pausar reproducción" else "Reproducir canción",
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = { onSeekRelative(-5000L) },
                        enabled = canControlAudio,
                        modifier = Modifier.testTag("mini_player_rewind_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Replay5,
                            contentDescription = "Retroceder 5 segundos",
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Slider(
                        value = (if (isDragging) dragPosMs else audioState.positionMs.toFloat()).coerceIn(0f, maxDur.toFloat()),
                        onValueChange = { nextVal ->
                            isDragging = true
                            dragPosMs = nextVal
                        },
                        onValueChangeFinished = {
                            onSeekMs(dragPosMs.toLong())
                            isDragging = false
                        },
                        valueRange = 0f..maxDur.toFloat(),
                        enabled = canControlAudio,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("mini_player_slider")
                    )

                    IconButton(
                        onClick = { onSeekRelative(5000L) },
                        enabled = canControlAudio,
                        modifier = Modifier.testTag("mini_player_forward_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Forward5,
                            contentDescription = "Avanzar 5 segundos",
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = LyricParsers.formatShortDisplay(displayMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricCyan
                    )
                    Text(
                        text = if (canControlAudio) trackTitle else "Sin audio cargado",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    Text(
                        text = LyricParsers.formatShortDisplay(audioState.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
internal fun ResetSyncTimestampsDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioSurface,
        title = { Text("¿Borrar todas las marcas de tiempo?") },
        text = {
            Text(
                "Se conservarán todas las líneas y palabras de la letra, pero todos los tiempos volverán a 00:00.00 para empezar a sincronizar desde cero.",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                colors = ButtonDefaults.buttonColors(containerColor = StudioCoral),
                modifier = Modifier.testTag("confirm_reset_all_timestamps_btn")
            ) {
                Text("Borrar marcas")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}

@Composable
private fun AudioWaveformTab(
    project: KaraokeProject,
    uiState: StudioUiState,
    audioState: AudioEngineState,
    viewModel: StudioViewModel,
    onImportAudio: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Fuente de audio", style = MaterialTheme.typography.titleMedium)
                            Text(
                                project.audioDisplayName ?: "Sin canción cargada",
                                style = MaterialTheme.typography.bodyMedium,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (uiState.isDecodingAudio) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onImportAudio,
                            modifier = Modifier.weight(1f).testTag("audio_tab_import_btn")
                        ) {
                            Icon(Icons.Default.AudioFile, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Importar canción")
                        }
                        OutlinedButton(
                            onClick = { viewModel.generatePracticeGuideTrack() },
                            modifier = Modifier.weight(1f).testTag("audio_tab_guide_btn")
                        ) {
                            Icon(Icons.Default.Piano, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pista guía (24s)")
                        }
                    }
                    Text(
                        "Formatos: MP3, WAV, M4A, AAC, FLAC y OGG. Procesamiento 100% local sin subir archivos.",
                        style = MaterialTheme.typography.labelSmall,
                        color = TextMuted
                    )
                }
            }
        }

        // Waveform + Transport
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(LyricParsers.formatShortDisplay(audioState.positionMs), style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                        Text("Forma de onda interactiva", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        Text(LyricParsers.formatShortDisplay(audioState.durationMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }

                    InteractiveWaveformView(
                        peaks = uiState.waveformPeaks,
                        positionMs = audioState.positionMs,
                        durationMs = audioState.durationMs,
                        trimStartMs = project.trimStartMs,
                        trimEndMs = project.trimEndMs,
                        onSeekMs = { viewModel.audioEngine.seekToMs(it) }
                    )

                    // Transport Controls
                    if (uiState.isDecodingAudio) {
                        Text(
                            text = "Preparando audio para reproducción instantánea...",
                            style = MaterialTheme.typography.labelSmall,
                            color = StudioAmber
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { viewModel.seekRelative(-5000L) },
                            enabled = !uiState.isDecodingAudio && audioState.durationMs > 0L,
                            modifier = Modifier.testTag("audio_rewind_btn")
                        ) {
                            Icon(Icons.Default.Replay5, contentDescription = "Retroceder 5 segundos")
                        }
                        FilledIconButton(
                            onClick = {
                                if (audioState.isPlaying) viewModel.audioEngine.pause()
                                else viewModel.audioEngine.play()
                            },
                            enabled = !uiState.isDecodingAudio && (audioState.hasMusicLoaded || audioState.hasVoiceLoaded),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = ElectricBlue),
                            modifier = Modifier.size(56.dp).testTag("audio_play_pause_btn")
                        ) {
                            Icon(
                                if (audioState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = if (audioState.isPlaying) "Pausar" else "Reproducir",
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        IconButton(
                            onClick = { viewModel.audioEngine.stop() },
                            modifier = Modifier.testTag("audio_stop_btn")
                        ) {
                            Icon(Icons.Default.Stop, contentDescription = "Detener")
                        }
                        IconButton(
                            onClick = { viewModel.seekRelative(5000L) },
                            modifier = Modifier.testTag("audio_forward_btn")
                        ) {
                            Icon(Icons.Default.Forward5, contentDescription = "Avanzar 5 segundos")
                        }
                    }

                    StudioSliderRow(
                        label = "Volumen maestro",
                        valueText = "${(audioState.masterVolume * 100).toInt()}%",
                        value = audioState.masterVolume,
                        valueRange = 0f..1.5f,
                        onValueChange = { viewModel.audioEngine.setMasterVolume(it) }
                    )
                }
            }
        }

        // Fragment Trim & Loop
        if (audioState.durationMs > 0L) {
            item {
                val dur = audioState.durationMs.toFloat().coerceAtLeast(1000f)
                val endVal = if (project.trimEndMs > project.trimStartMs) project.trimEndMs else audioState.durationMs
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StudioSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Selección de fragmento (A - B)", style = MaterialTheme.typography.titleMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Bucle", style = MaterialTheme.typography.bodyMedium)
                                Spacer(Modifier.width(6.dp))
                                Switch(
                                    checked = audioState.loopSegment,
                                    onCheckedChange = { viewModel.audioEngine.setLoopSegment(it) }
                                )
                            }
                        }

                        RangeSlider(
                            value = project.trimStartMs.toFloat().coerceIn(0f, dur)..endVal.toFloat().coerceIn(0f, dur),
                            onValueChange = { range ->
                                viewModel.updateTrimRange(range.start.toLong(), range.endInclusive.toLong())
                            },
                            valueRange = 0f..dur
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Inicio: ${LyricParsers.formatShortDisplay(project.trimStartMs)}", style = MaterialTheme.typography.labelSmall, color = StudioAmber)
                            Text("Fin: ${LyricParsers.formatShortDisplay(endVal)}", style = MaterialTheme.typography.labelSmall, color = StudioAmber)
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.updateTrimRange(audioState.positionMs, endVal) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Fijar inicio aquí") }
                            OutlinedButton(
                                onClick = { viewModel.updateTrimRange(project.trimStartMs, audioState.positionMs) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Fijar final aquí") }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LyricsSyncEditorTab(
    project: KaraokeProject,
    uiState: StudioUiState,
    audioState: AudioEngineState,
    viewModel: StudioViewModel,
    onImportLyrics: () -> Unit
) {
    var showPasteDialog by remember { mutableStateOf(false) }
    var showSearchSheet by remember { mutableStateOf(false) }
    var showResetTimestampsConfirm by remember { mutableStateOf(false) }
    var newLineText by remember { mutableStateOf("") }
    var editingLine by remember { mutableStateOf<LyricLine?>(null) }
    var addBelowTarget by remember { mutableStateOf<Pair<Int, LyricLine>?>(null) }
    val linesListState = rememberLazyListState()

    val activePlayIdx = remember(project.lyrics, audioState.positionMs, project.globalLyricOffsetMs) {
        LyricParsers.findActiveLineIndex(project.lyrics, audioState.positionMs, project.globalLyricOffsetMs)
    }

    LaunchedEffect(uiState.liveSyncLineIndex, project.lyrics.size) {
        val idx = uiState.liveSyncLineIndex
        if (idx in project.lyrics.indices) {
            val info = linesListState.layoutInfo
            val itemInfo = info.visibleItemsInfo.firstOrNull { it.index == idx }
            val threshold = if (info.viewportEndOffset > 0) (info.viewportEndOffset * 0.78f).toInt() else Int.MAX_VALUE
            val inComfortZone = itemInfo != null && itemInfo.offset >= 0 && (itemInfo.offset + itemInfo.size) <= threshold
            if (!inComfortZone) {
                runCatching { linesListState.animateScrollToItem((idx - 1).coerceAtLeast(0)) }
            }
        }
    }
    LaunchedEffect(activePlayIdx, audioState.isPlaying) {
        val currentTargetUnsynced = project.lyrics.getOrNull(uiState.liveSyncLineIndex)?.let {
            it.startMs == 0L && it.endMs == 0L
        } ?: false
        if (audioState.isPlaying && !currentTargetUnsynced && activePlayIdx in project.lyrics.indices && !linesListState.isScrollInProgress) {
            val info = linesListState.layoutInfo
            val itemInfo = info.visibleItemsInfo.firstOrNull { it.index == activePlayIdx }
            val threshold = if (info.viewportEndOffset > 0) (info.viewportEndOffset * 0.78f).toInt() else Int.MAX_VALUE
            val inComfortZone = itemInfo != null && itemInfo.offset >= 0 && (itemInfo.offset + itemInfo.size) <= threshold
            if (!inComfortZone) {
                runCatching { linesListState.animateScrollToItem((activePlayIdx - 1).coerceAtLeast(0)) }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Live Sync Control Console
        Surface(
            color = StudioSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .border(1.dp, StudioOutline, RoundedCornerShape(16.dp)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Sincronización en directo (${LyricParsers.formatShortDisplay(audioState.positionMs)})",
                        style = MaterialTheme.typography.titleMedium,
                        color = ElectricCyan
                    )
                    Row {
                        IconButton(onClick = {
                            if (audioState.isPlaying) viewModel.audioEngine.pause() else viewModel.audioEngine.play()
                        }) {
                            Icon(
                                if (audioState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Reproducir o pausar"
                            )
                        }
                    }
                }

                val targetLine = project.lyrics.getOrNull(uiState.liveSyncLineIndex)
                Text(
                    text = targetLine?.let { "Siguiente línea #${uiState.liveSyncLineIndex + 1}: \"${it.text}\"" }
                        ?: "Añade o importa letras para sincronizar",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { viewModel.markLiveLineStart() },
                        enabled = project.lyrics.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                        modifier = Modifier.weight(1.3f).height(50.dp).testTag("sync_mark_start_btn")
                    ) {
                        Icon(Icons.Default.Timer, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("MARCAR INICIO (S)")
                    }
                    FilledTonalButton(
                        onClick = { viewModel.markLiveLineEnd() },
                        enabled = project.lyrics.isNotEmpty(),
                        modifier = Modifier.weight(1f).height(50.dp).testTag("sync_mark_end_btn")
                    ) {
                        Text("FIN (E)")
                    }
                }

                // Global Offset & Import/Paste/Reset actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.shiftGlobalOffset(-100L) },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("-100ms") }
                        Text(
                            "${if (project.globalLyricOffsetMs >= 0) "+" else ""}${project.globalLyricOffsetMs}ms",
                            style = MaterialTheme.typography.labelSmall,
                            color = StudioAmber
                        )
                        OutlinedButton(
                            onClick = { viewModel.shiftGlobalOffset(100L) },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("+100ms") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        IconButton(
                            onClick = { showSearchSheet = true },
                            modifier = Modifier.testTag("lyrics_search_online_btn")
                        ) {
                            Icon(Icons.Default.Search, contentDescription = "Buscar letra online", tint = ElectricCyan)
                        }
                        IconButton(
                            onClick = { showResetTimestampsConfirm = true },
                            enabled = project.lyrics.isNotEmpty(),
                            modifier = Modifier.testTag("lyrics_reset_all_timestamps_btn")
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = "Borrar todas las marcas de tiempo", tint = StudioCoral)
                        }
                        IconButton(onClick = onImportLyrics, modifier = Modifier.testTag("lyrics_import_btn")) {
                            Icon(Icons.Default.FileOpen, contentDescription = "Importar LRC/SRT/TXT")
                        }
                        IconButton(onClick = { showPasteDialog = true }, modifier = Modifier.testTag("lyrics_paste_btn")) {
                            Icon(Icons.Default.ContentPaste, contentDescription = "Pegar letras")
                        }
                    }
                }
            }
        }

        // Quick Add Line bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = newLineText,
                onValueChange = { newLineText = it },
                placeholder = { Text("Escribir nueva línea de letra...") },
                singleLine = true,
                modifier = Modifier.weight(1f).testTag("lyrics_new_line_input")
            )
            FilledIconButton(
                onClick = {
                    viewModel.addLyricLine(newLineText)
                    newLineText = ""
                },
                modifier = Modifier.size(48.dp).testTag("lyrics_add_line_btn")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Añadir línea")
            }
        }

        Spacer(Modifier.height(8.dp))

        // Lines Timeline List
        LazyColumn(
            state = linesListState,
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(project.lyrics, key = { _, l -> l.id }) { index, line ->
                val isPlayingActive = index == activePlayIdx
                val isSyncCursor = index == uiState.liveSyncLineIndex
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = when {
                        isPlayingActive -> ElectricBlue.copy(alpha = 0.22f)
                        isSyncCursor -> VividViolet.copy(alpha = 0.16f)
                        else -> StudioSurfaceVariant
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            width = if (isPlayingActive || isSyncCursor) 1.5.dp else 1.dp,
                            color = when {
                                isPlayingActive -> ElectricCyan
                                isSyncCursor -> VividViolet
                                else -> StudioOutline
                            },
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable {
                            viewModel.setLiveSyncLineIndex(index)
                            viewModel.audioEngine.seekToMs(line.startMs + project.globalLyricOffsetMs)
                        }
                ) {
                    Column(modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "#${index + 1}  [${LyricParsers.formatLrcTime(line.startMs)} → ${LyricParsers.formatLrcTime(line.endMs)}]",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isPlayingActive) ElectricCyan else TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { addBelowTarget = index to line },
                                    modifier = Modifier.testTag("lyrics_add_below_btn_$index")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Add,
                                        contentDescription = "Agregar línea debajo",
                                        tint = ElectricCyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.deleteLyricLine(line.id) },
                                    modifier = Modifier.testTag("lyrics_delete_line_btn_$index")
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
                        Text(
                            text = line.text,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isPlayingActive) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.padding(end = 6.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Start,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { viewModel.moveLyricLine(line.id, -1) }) {
                                Icon(Icons.Default.ArrowUpward, contentDescription = "Subir línea", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { viewModel.moveLyricLine(line.id, 1) }) {
                                Icon(Icons.Default.ArrowDownward, contentDescription = "Bajar línea", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { editingLine = line }) {
                                Icon(Icons.Default.Edit, contentDescription = "Editar línea", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { viewModel.splitLyricLine(line.id) }) {
                                Icon(Icons.Default.CallSplit, contentDescription = "Dividir línea", modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { viewModel.joinWithNextLine(line.id) }) {
                                Icon(Icons.Default.MergeType, contentDescription = "Unir con siguiente", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSearchSheet) {
        ModalBottomSheet(
            onDismissRequest = { showSearchSheet = false },
            containerColor = StudioSurface,
            modifier = Modifier.testTag("lyrics_search_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.86f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Buscar letras online",
                        style = MaterialTheme.typography.titleMedium,
                        color = ElectricCyan
                    )
                    IconButton(
                        onClick = { showSearchSheet = false },
                        modifier = Modifier.testTag("lyrics_search_sheet_close_btn")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Cerrar búsqueda")
                    }
                }
                Box(modifier = Modifier.weight(1f)) {
                    SearchProvidersTab(
                        project = project,
                        uiState = uiState,
                        viewModel = viewModel
                    )
                }
            }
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

    if (showResetTimestampsConfirm) {
        ResetSyncTimestampsDialog(
            onConfirm = { viewModel.resetAllSyncTimestamps() },
            onDismiss = { showResetTimestampsConfirm = false }
        )
    }

    if (showPasteDialog) {
        var pasted by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            title = { Text("Pegar letras (TXT, LRC, Enhanced LRC o SRT)") },
            text = {
                OutlinedTextField(
                    value = pasted,
                    onValueChange = { pasted = it },
                    placeholder = { Text("Pega aquí la letra completa o marcas LRC...") },
                    minLines = 6,
                    maxLines = 12,
                    modifier = Modifier.fillMaxWidth().testTag("paste_lyrics_dialog_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.setLyricsFromRawText(pasted)
                        showPasteDialog = false
                    },
                    modifier = Modifier.testTag("confirm_paste_lyrics_btn")
                ) { Text("Cargar letras") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) { Text("Cancelar") }
            }
        )
    }

    editingLine?.let { line ->
        var textVal by remember(line) { mutableStateOf(line.text) }
        var startVal by remember(line) { mutableStateOf(line.startMs.toString()) }
        var endVal by remember(line) { mutableStateOf(line.endMs.toString()) }
        AlertDialog(
            onDismissRequest = { editingLine = null },
            title = { Text("Editar línea y milisegundos") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = textVal,
                        onValueChange = { textVal = it },
                        label = { Text("Texto") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = startVal,
                            onValueChange = { startVal = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Inicio (ms)") },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = endVal,
                            onValueChange = { endVal = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Fin (ms)") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            val v = (startVal.toLongOrNull() ?: line.startMs) - 100L
                            startVal = v.coerceAtLeast(0L).toString()
                        }) { Text("-100ms") }
                        OutlinedButton(onClick = {
                            val v = (startVal.toLongOrNull() ?: line.startMs) + 100L
                            startVal = v.toString()
                        }) { Text("+100ms") }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateLyricLine(
                        line.id,
                        textVal,
                        startVal.toLongOrNull() ?: line.startMs,
                        endVal.toLongOrNull() ?: line.endMs
                    )
                    editingLine = null
                }) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = { editingLine = null }) { Text("Cancelar") }
            }
        )
    }
}
