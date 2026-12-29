package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.audio.AudioEngineState
import com.example.lyrics.LyricParsers
import com.example.model.*
import com.example.ui.components.KaraokeStageCanvas
import com.example.ui.components.StudioSliderRow
import com.example.ui.components.YouTubeEmbedDialog
import com.example.ui.theme.*
import com.example.ui.viewmodel.StudioUiState
import com.example.ui.viewmodel.StudioViewModel

@Composable
fun WordByWordSyncTab(
    project: KaraokeProject,
    uiState: StudioUiState,
    audioState: AudioEngineState,
    viewModel: StudioViewModel
) {
    val lines = project.lyrics
    val selectedLine = lines.getOrNull(uiState.liveSyncLineIndex)
    var editingWord by remember { mutableStateOf<Pair<String, LyricWord>?>(null) }
    var showResetTimestampsConfirm by remember { mutableStateOf(false) }
    val lineChipsListState = remember { androidx.compose.foundation.lazy.LazyListState() }
    val wordsListState = remember { androidx.compose.foundation.lazy.LazyListState() }

    LaunchedEffect(uiState.liveSyncLineIndex, lines.size) {
        if (uiState.liveSyncLineIndex in lines.indices) {
            runCatching { lineChipsListState.animateScrollToItem(uiState.liveSyncLineIndex) }
        }
    }
    LaunchedEffect(uiState.liveSyncWordIndex, selectedLine?.id) {
        val wordCount = selectedLine?.let {
            if (it.words.isNotEmpty()) it.words.size else LyricParsers.splitLineIntoWords(it).size
        } ?: 0
        val wIdx = uiState.liveSyncWordIndex
        if (wIdx in 0 until wordCount) {
            val info = wordsListState.layoutInfo
            val itemInfo = info.visibleItemsInfo.firstOrNull { it.index == wIdx }
            val threshold = if (info.viewportEndOffset > 0) (info.viewportEndOffset * 0.75f).toInt() else Int.MAX_VALUE
            val inComfortZone = itemInfo != null && itemInfo.offset >= 0 && (itemInfo.offset + itemInfo.size) <= threshold
            if (!inComfortZone) {
                runCatching { wordsListState.animateScrollToItem((wIdx - 1).coerceAtLeast(0)) }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Real-time word-by-word interpolation monitor
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(145.dp)
                .clip(RoundedCornerShape(16.dp))
                .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
        ) {
            KaraokeStageCanvas(project = project, positionMs = audioState.positionMs)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { viewModel.autoDistributeAllWords() },
                modifier = Modifier.weight(1f).testTag("words_auto_distribute_btn")
            ) {
                Icon(Icons.Default.AutoFixHigh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Auto-distribuir", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = { showResetTimestampsConfirm = true },
                enabled = lines.isNotEmpty(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCoral),
                modifier = Modifier.testTag("words_reset_all_timestamps_btn")
            ) {
                Icon(Icons.Default.DeleteSweep, contentDescription = "Borrar marcas de tiempo", modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Borrar marcas", maxLines = 1)
            }
        }

        if (selectedLine == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Añade líneas de letra en la pestaña Letras primero.", color = TextSecondary)
            }
        } else {
            val words = if (selectedLine.words.isNotEmpty()) {
                selectedLine.words
            } else {
                LyricParsers.splitLineIntoWords(selectedLine)
            }

            // Line selector strip
            LazyRow(
                state = lineChipsListState,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(lines, key = { _, l -> l.id }) { idx, l ->
                    FilterChip(
                        selected = idx == uiState.liveSyncLineIndex,
                        onClick = {
                            viewModel.setLiveSyncLineIndex(idx, resetWordIndex = true)
                            viewModel.ensureLineHasWords(l.id)
                            viewModel.audioEngine.seekToMs(l.startMs + project.globalLyricOffsetMs)
                        },
                        label = { Text("#${idx + 1}: ${l.text.take(18)}") }
                    )
                }
            }

            // Live Word Stamp button
            Button(
                onClick = {
                    viewModel.stampCurrentWordInLiveMode(selectedLine.id)
                },
                colors = ButtonDefaults.buttonColors(containerColor = VividViolet),
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("stamp_word_live_btn")
            ) {
                val curWord = words.getOrNull(uiState.liveSyncWordIndex)?.text ?: "Siguiente"
                Icon(Icons.Default.TouchApp, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("MARCAR PALABRA: \"$curWord\" (${LyricParsers.formatLrcTime(audioState.positionMs)})")
            }

            // Words list for fine-tuning
            LazyColumn(
                state = wordsListState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                itemsIndexed(words, key = { idx, w -> "${w.id}_$idx" }) { wIdx, word ->
                    val progress = LyricParsers.computeWordProgress(
                        selectedLine, wIdx, audioState.positionMs, project.globalLyricOffsetMs
                    )
                    val isWordCursor = wIdx == uiState.liveSyncWordIndex
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isWordCursor) VividViolet.copy(alpha = 0.22f) else StudioSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                if (isWordCursor) NeonViolet else StudioOutline,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                viewModel.ensureLineHasWords(selectedLine.id)
                                viewModel.setLiveSyncWordIndex(wIdx)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    word.text,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = if (progress > 0f && progress < 1f) ElectricCyan else TextPrimary
                                )
                                Text(
                                    "[${LyricParsers.formatLrcTime(word.startMs)} → ${LyricParsers.formatLrcTime(word.endMs)}]",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary
                                )
                            }
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.width(72.dp).height(6.dp)
                            )
                            IconButton(onClick = {
                                viewModel.ensureLineHasWords(selectedLine.id)
                                editingWord = selectedLine.id to word
                            }) {
                                Icon(Icons.Default.Edit, contentDescription = "Editar tiempo palabra")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showResetTimestampsConfirm) {
        ResetSyncTimestampsDialog(
            onConfirm = { viewModel.resetAllSyncTimestamps() },
            onDismiss = { showResetTimestampsConfirm = false }
        )
    }

    editingWord?.let { (lineId, word) ->
        var textVal by remember(word) { mutableStateOf(word.text) }
        var startVal by remember(word) { mutableStateOf(word.startMs.toString()) }
        var endVal by remember(word) { mutableStateOf(word.endMs.toString()) }
        AlertDialog(
            onDismissRequest = { editingWord = null },
            title = { Text("Editar palabra") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = textVal, onValueChange = { textVal = it }, label = { Text("Palabra") })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = startVal,
                            onValueChange = { startVal = it.filter { c -> c.isDigit() } },
                            label = { Text("Inicio ms") },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = endVal,
                            onValueChange = { endVal = it.filter { c -> c.isDigit() } },
                            label = { Text("Fin ms") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateWordTiming(
                        lineId,
                        word.id,
                        textVal,
                        startVal.toLongOrNull() ?: word.startMs,
                        endVal.toLongOrNull() ?: word.endMs
                    )
                    editingWord = null
                }) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = { editingWord = null }) { Text("Cancelar") }
            }
        )
    }
}

@Composable
fun SearchProvidersTab(
    project: KaraokeProject,
    uiState: StudioUiState,
    viewModel: StudioViewModel
) {
    var songQuery by remember(project.id) { mutableStateOf(project.name.takeIf { it != "Nuevo Karaoke" } ?: "") }
    var artistQuery by remember(project.id) { mutableStateOf(project.artist) }
    var albumQuery by remember(project.id) { mutableStateOf(project.album) }
    var youtubeInput by remember(project.id, project.youtubeUrl) { mutableStateOf(project.youtubeUrl ?: "") }
    var showYoutubePlayer by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Privacy Note
        item {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(12.dp))
            ) {
                Text(
                    "Proveedores opcionales: LRCLIB y Deezer solo reciben tu consulta de búsqueda cuando pulsas Buscar. El editor funciona 100% sin Internet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        // YouTube URL Association
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Asociar vídeo oficial de YouTube", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = youtubeInput,
                        onValueChange = { youtubeInput = it },
                        placeholder = { Text("https://www.youtube.com/watch?v=...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("youtube_url_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.setYoutubeUrl(youtubeInput) },
                            modifier = Modifier.weight(1f).testTag("save_youtube_url_btn")
                        ) { Text("Asociar URL") }
                        if (!project.youtubeUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { showYoutubePlayer = true },
                                modifier = Modifier.weight(1f).testTag("open_youtube_embed_btn")
                            ) {
                                Icon(Icons.Default.OndemandVideo, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Ver embebido")
                            }
                        }
                    }
                }
            }
        }

        // Search inputs (LRCLIB + Deezer)
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Buscar letras (LRCLIB) y canciones (Deezer)", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = songQuery,
                        onValueChange = { songQuery = it },
                        label = { Text("Canción") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("search_song_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = artistQuery,
                            onValueChange = { artistQuery = it },
                            label = { Text("Artista") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = albumQuery,
                            onValueChange = { albumQuery = it },
                            label = { Text("Álbum") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.searchLrcLib(songQuery, artistQuery, albumQuery) },
                            modifier = Modifier.weight(1f).testTag("search_lrclib_btn")
                        ) { Text("Buscar LRCLIB") }
                        OutlinedButton(
                            onClick = {
                                val combined = "$songQuery $artistQuery".trim()
                                if (combined.isNotBlank()) viewModel.searchDeezer(combined)
                            },
                            modifier = Modifier.weight(1f).testTag("search_deezer_btn")
                        ) { Text("Buscar Deezer") }
                    }

                    if (uiState.isSearching) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    uiState.searchError?.let { err ->
                        Text(err, style = MaterialTheme.typography.bodyMedium, color = StudioAmber)
                    }
                }
            }
        }

        if (uiState.lrcResults.isNotEmpty()) {
            item { Text("Resultados LRCLIB", style = MaterialTheme.typography.titleMedium, color = ElectricCyan) }
            items(uiState.lrcResults, key = { "lrc_${it.id}" }) { res ->
                val hasSync = !res.syncedLyrics.isNullOrBlank()
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = StudioSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
                ) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(res.trackName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${res.artistName} • ${res.albumName}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary, maxLines = 1)
                            Surface(
                                color = (if (hasSync) StudioEmerald else StudioAmber).copy(alpha = 0.2f),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    if (hasSync) "SINCRONIZADA (LRC)" else "SOLO TEXTO (SINCRONIZAR MANUAL)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (hasSync) StudioEmerald else StudioAmber,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Button(onClick = { viewModel.importLrcLibResult(res) }) {
                            Text("Importar")
                        }
                    }
                }
            }
        }

        if (uiState.deezerResults.isNotEmpty()) {
            item { Text("Catálogo Deezer (metadatos)", style = MaterialTheme.typography.titleMedium, color = VividViolet) }
            items(uiState.deezerResults, key = { "dz_${it.id}" }) { song ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = StudioSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (song.coverUrl != null) {
                            AsyncImage(
                                model = song.coverUrl,
                                contentDescription = song.title,
                                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(8.dp))
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${song.artist} • ${song.album}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary, maxLines = 1)
                        }
                        OutlinedButton(onClick = { viewModel.applySongMetadata(song) }) {
                            Text("Usar datos")
                        }
                    }
                }
            }
        }
    }

    if (showYoutubePlayer && !project.youtubeUrl.isNullOrBlank()) {
        YouTubeEmbedDialog(
            youtubeUrl = project.youtubeUrl,
            onDismiss = { showYoutubePlayer = false }
        )
    }
}

@Composable
fun VideoComposerTab(
    project: KaraokeProject,
    audioState: AudioEngineState,
    viewModel: StudioViewModel,
    onImportPhoto: () -> Unit,
    onImportVideo: () -> Unit
) {
    val videoCfg = project.videoConfig
    val style = project.playerStyle
    val colorSwatches = listOf(0xFF0F172A, 0xFF3B0764, 0xFF1E3A8A, 0xFF064E3B, 0xFF4C0519, 0xFF000000)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            KaraokeStageCanvas(
                project = project,
                positionMs = audioState.positionMs,
                enforceAspectRatio = true
            )
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Fondo visual del vídeo", style = MaterialTheme.typography.titleMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(VideoBackgroundMode.entries) { mode ->
                            FilterChip(
                                selected = videoCfg.backgroundMode == mode,
                                onClick = {
                                    viewModel.updateVideoConfig { it.copy(backgroundMode = mode) }
                                },
                                label = { Text(mode.displayName) }
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onImportPhoto, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Foto")
                        }
                        OutlinedButton(onClick = onImportVideo, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Vídeo fondo")
                        }
                    }

                    if (videoCfg.backgroundMode == VideoBackgroundMode.VIDEO_LOOP) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Repetir vídeo en bucle", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = videoCfg.loopVideo,
                                onCheckedChange = { loop ->
                                    viewModel.updateVideoConfig { it.copy(loopVideo = loop) }
                                }
                            )
                        }
                    }

                    Text("Colores de fondo / degradado", style = MaterialTheme.typography.bodyMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        colorSwatches.forEach { hex ->
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(hex))
                                    .border(
                                        width = if (videoCfg.primaryColorHex == hex) 2.5.dp else 1.dp,
                                        color = if (videoCfg.primaryColorHex == hex) ElectricCyan else StudioOutline,
                                        shape = RoundedCornerShape(8.dp)
                                    )
                                    .clickable {
                                        viewModel.updateVideoConfig { it.copy(primaryColorHex = hex) }
                                    }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Mostrar portada inicial", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = videoCfg.showCoverIntro,
                            onCheckedChange = { show -> viewModel.updateVideoConfig { it.copy(showCoverIntro = show) } }
                        )
                    }
                }
            }
        }

        // Aspect Ratio & Resolution
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Relación de aspecto y resolución", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AspectRatioPreset.entries.forEach { ar ->
                            FilterChip(
                                selected = videoCfg.aspectRatio == ar,
                                onClick = { viewModel.updateVideoConfig { it.copy(aspectRatio = ar) } },
                                label = { Text(ar.label) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoResolutionPreset.entries.forEach { res ->
                            FilterChip(
                                selected = videoCfg.resolution == res,
                                onClick = { viewModel.updateVideoConfig { it.copy(resolution = res) } },
                                label = { Text(res.label) }
                            )
                        }
                    }
                    val (w, h) = videoCfg.resolution.dimensionsFor(videoCfg.aspectRatio)
                    Text("Salida final: ${w}x${h} px @ ${videoCfg.fps} fps", style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                }
            }
        }

        // Typography & Overlay Styling
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Estilo de texto en vídeo", style = MaterialTheme.typography.titleMedium)
                    StudioSliderRow(
                        label = "Tamaño de fuente",
                        valueText = "${style.fontSizeSp.toInt()} sp",
                        value = style.fontSizeSp,
                        valueRange = 16f..42f,
                        onValueChange = { sz -> viewModel.updatePlayerStyle { it.copy(fontSizeSp = sz) } }
                    )
                    StudioSliderRow(
                        label = "Posición vertical",
                        valueText = "${(style.verticalPosition * 100).toInt()}%",
                        value = style.verticalPosition,
                        valueRange = 0.2f..0.82f,
                        onValueChange = { vp -> viewModel.updatePlayerStyle { it.copy(verticalPosition = vp) } }
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = style.shadowEnabled,
                            onClick = { viewModel.updatePlayerStyle { it.copy(shadowEnabled = !it.shadowEnabled) } },
                            label = { Text("Sombra") }
                        )
                        FilterChip(
                            selected = style.outlineEnabled,
                            onClick = { viewModel.updatePlayerStyle { it.copy(outlineEnabled = !it.outlineEnabled) } },
                            label = { Text("Contorno") }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ExportStudioTab(
    project: KaraokeProject,
    uiState: StudioUiState,
    viewModel: StudioViewModel,
    onSaveLyricsToUri: (ExportFormat) -> Unit,
    onSaveHeavyExportToUri: (ExportFormat) -> Unit,
    onShareFile: (String, String) -> Unit
) {
    val exp = uiState.exportProgress
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (exp.isRunning || exp.completedFilePath != null || exp.errorMessage != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StudioSurfaceHigh,
                    modifier = Modifier.fillMaxWidth().border(1.5.dp, ElectricBlue, RoundedCornerShape(16.dp))
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = exp.format?.title ?: "Proceso de exportación",
                            style = MaterialTheme.typography.titleMedium,
                            color = ElectricCyan
                        )
                        if (exp.isRunning) {
                            LinearProgressIndicator(
                                progress = { exp.progress },
                                modifier = Modifier.fillMaxWidth().height(8.dp)
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("${(exp.progress * 100).toInt()}% — ${exp.statusText}", style = MaterialTheme.typography.bodyMedium)
                                Text(LyricParsers.formatClock(exp.elapsedMs), style = MaterialTheme.typography.labelSmall, color = StudioAmber)
                            }
                            OutlinedButton(
                                onClick = { viewModel.cancelExport() },
                                modifier = Modifier.testTag("export_cancel_btn")
                            ) {
                                Icon(Icons.Default.Cancel, contentDescription = null, tint = StudioCoral)
                                Spacer(Modifier.width(6.dp))
                                Text("Cancelar exportación", color = StudioCoral)
                            }
                        }
                        exp.errorMessage?.let { err ->
                            Text("Error: $err (tu proyecto se ha conservado intacto)", color = StudioCoral)
                        }
                        exp.completedFilePath?.let { path ->
                            Text("Archivo generado en ${LyricParsers.formatClock(exp.elapsedMs)}", color = StudioEmerald)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { onShareFile(path, exp.format?.mimeType ?: "*/*") }) {
                                    Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Compartir / Abrir")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Lyrics Formats
        item {
            Text("Exportar letras sincronizadas", style = MaterialTheme.typography.titleMedium, color = VividViolet)
        }
        val lyricFormats = uiState.availableExportFormats.filter { !it.isHeavyProcessing }
        items(lyricFormats, key = { it.name }) { fmt ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(fmt.title, style = MaterialTheme.typography.titleMedium)
                        Text(".${fmt.extension} • ${project.lyrics.size} líneas", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                    Button(
                        onClick = { onSaveLyricsToUri(fmt) },
                        enabled = project.lyrics.isNotEmpty(),
                        modifier = Modifier.testTag("export_btn_${fmt.name.lowercase()}")
                    ) { Text("Guardar") }
                }
            }
        }

        // Audio & Video Heavy Formats (Filtered by device capabilities)
        item {
            Text("Exportar audio y vídeo karaoke", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
        }
        val mediaFormats = uiState.availableExportFormats.filter { it.isHeavyProcessing }
        items(mediaFormats, key = { it.name }) { fmt ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(14.dp))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(fmt.title, style = MaterialTheme.typography.titleMedium)
                        Text("Formato real compatible con el dispositivo (.${fmt.extension})", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(
                            onClick = { viewModel.startHeavyExport(fmt, saveToUri = null) },
                            enabled = !exp.isRunning
                        ) { Text("Generar") }
                        Button(
                            onClick = { onSaveHeavyExportToUri(fmt) },
                            enabled = !exp.isRunning,
                            modifier = Modifier.testTag("export_save_${fmt.name.lowercase()}")
                        ) { Text("Guardar") }
                    }
                }
            }
        }
    }
}
