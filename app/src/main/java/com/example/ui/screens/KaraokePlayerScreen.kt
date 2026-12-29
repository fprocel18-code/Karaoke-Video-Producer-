package com.example.ui.screens

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.audio.AudioEngineState
import com.example.lyrics.LyricParsers
import com.example.model.*
import com.example.ui.components.KaraokeStageCanvas
import com.example.ui.components.StudioSliderRow
import com.example.ui.components.YouTubeEmbedDialog
import com.example.ui.theme.*
import com.example.ui.viewmodel.StudioUiState
import com.example.ui.viewmodel.StudioViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KaraokePlayerScreen(
    uiState: StudioUiState,
    audioState: AudioEngineState,
    viewModel: StudioViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val project = uiState.activeProject
    var isFullscreen by remember { mutableStateOf(false) }
    var showStyleSheet by remember { mutableStateOf(false) }
    var showYoutube by remember { mutableStateOf(false) }
    val view = LocalView.current

    // Handle system bars cleanly in fullscreen mode
    DisposableEffect(isFullscreen) {
        val window = (view.context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        if (isFullscreen && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    BackHandler {
        if (isFullscreen) {
            isFullscreen = false
        } else {
            onBack()
        }
    }

    if (project == null) {
        Box(modifier.fillMaxSize().background(StudioBackground), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("No hay proyecto activo")
                Button(onClick = onBack) { Text("Volver") }
            }
        }
        return
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Stage Canvas (Full-bleed background + word-by-word synced lyrics)
        KaraokeStageCanvas(
            project = project,
            positionMs = audioState.positionMs,
            modifier = Modifier
                .fillMaxSize()
                .clickable { if (isFullscreen) isFullscreen = false }
        )

        // Top Bar overlay (hidden in fullscreen)
        if (!isFullscreen) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .testTag("player_back_btn")
                ) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver", tint = Color.White)
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(project.name, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (project.artist.isNotBlank()) {
                        Text(project.artist, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.75f), maxLines = 1)
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (!project.youtubeUrl.isNullOrBlank()) {
                        IconButton(
                            onClick = { showYoutube = true },
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.55f))
                        ) {
                            Icon(Icons.Default.OndemandVideo, contentDescription = "Ver en YouTube", tint = Color.White)
                        }
                    }
                    IconButton(
                        onClick = { showStyleSheet = true },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .testTag("player_customize_btn")
                    ) {
                        Icon(Icons.Default.Tune, contentDescription = "Personalizar letras", tint = ElectricCyan)
                    }
                    IconButton(
                        onClick = { isFullscreen = true },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .testTag("player_fullscreen_btn")
                    ) {
                        Icon(Icons.Default.Fullscreen, contentDescription = "Pantalla completa", tint = Color.White)
                    }
                }
            }
        }

        // Bottom Controls Overlay (hidden in fullscreen)
        if (!isFullscreen) {
            Surface(
                color = StudioBackground.copy(alpha = 0.88f),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
            ) {
                Column(
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Progress slider
                    val maxDur = audioState.durationMs.coerceAtLeast(1000L).toFloat()
                    Slider(
                        value = audioState.positionMs.toFloat().coerceIn(0f, maxDur),
                        onValueChange = { viewModel.audioEngine.seekToMs(it.toLong()) },
                        valueRange = 0f..maxDur
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(LyricParsers.formatClock(audioState.positionMs), style = MaterialTheme.typography.labelSmall, color = ElectricCyan)
                        Text(
                            "Sync: ${if (project.globalLyricOffsetMs >= 0) "+" else ""}${project.globalLyricOffsetMs}ms • ${String.format("%.2fx", audioState.playbackSpeed)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary
                        )
                        Text(LyricParsers.formatClock(audioState.durationMs), style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }

                    // Main Transport Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { viewModel.openProjectAndPlayNext(-1) },
                            enabled = uiState.projects.size > 1
                        ) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Canción anterior", tint = Color.White)
                        }
                        IconButton(onClick = { viewModel.seekRelative(-5000L) }) {
                            Icon(Icons.Default.Replay5, contentDescription = "Retroceder 5s", tint = Color.White)
                        }
                        FilledIconButton(
                            onClick = {
                                if (audioState.isPlaying) viewModel.audioEngine.pause() else viewModel.audioEngine.play()
                            },
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = ElectricBlue),
                            modifier = Modifier.size(58.dp).testTag("player_play_pause_btn")
                        ) {
                            Icon(
                                if (audioState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Reproducir o pausar",
                                modifier = Modifier.size(32.dp)
                            )
                        }
                        IconButton(onClick = { viewModel.seekRelative(5000L) }) {
                            Icon(Icons.Default.Forward5, contentDescription = "Avanzar 5s", tint = Color.White)
                        }
                        IconButton(
                            onClick = { viewModel.openProjectAndPlayNext(1) },
                            enabled = uiState.projects.size > 1
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Siguiente canción", tint = Color.White)
                        }
                    }

                    // Quick Speed + Sync Nudge + Volume Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            listOf(0.75f, 1.0f, 1.25f).forEach { spd ->
                                FilterChip(
                                    selected = kotlin.math.abs(audioState.playbackSpeed - spd) < 0.05f,
                                    onClick = { viewModel.audioEngine.setSpeed(spd) },
                                    label = { Text("${spd}x") }
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.shiftGlobalOffset(-50L) },
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) { Text("-50ms") }
                            OutlinedButton(
                                onClick = { viewModel.shiftGlobalOffset(50L) },
                                contentPadding = PaddingValues(horizontal = 8.dp)
                            ) { Text("+50ms") }
                        }
                    }
                }
            }
        }
    }

    // Visual & Typography Customizer Bottom Sheet
    if (showStyleSheet) {
        val style = project.playerStyle
        val baseSwatches = listOf(0xFFE2E8F0, 0xFFFFFFFF, 0xFFFDE047, 0xFFCBD5E1)
        val highlightSwatches = listOf(0xFF38BDF8, 0xFFA855F7, 0xFF10B981, 0xFFF43F5E, 0xFFF59E0B)

        ModalBottomSheet(
            onDismissRequest = { showStyleSheet = false },
            containerColor = StudioSurface
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { Text("Personalizar reproductor karaoke", style = MaterialTheme.typography.titleLarge) }

                item {
                    Text("Modo de visualización", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LyricDisplayMode.entries.forEach { m ->
                            FilterChip(
                                selected = style.displayMode == m,
                                onClick = { viewModel.updatePlayerStyle { it.copy(displayMode = m) } },
                                label = { Text(m.displayName) }
                            )
                        }
                    }
                }

                item {
                    Text("Fuente", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(LyricFontChoice.entries) { font ->
                            FilterChip(
                                selected = style.fontChoice == font,
                                onClick = { viewModel.updatePlayerStyle { it.copy(fontChoice = font) } },
                                label = { Text(font.displayName) }
                            )
                        }
                    }
                }

                item {
                    Text("Alineación", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LyricAlignment.entries.forEach { al ->
                            FilterChip(
                                selected = style.alignment == al,
                                onClick = { viewModel.updatePlayerStyle { it.copy(alignment = al) } },
                                label = { Text(al.displayName) }
                            )
                        }
                    }
                }

                item {
                    StudioSliderRow(
                        label = "Tamaño de letra",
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
                    StudioSliderRow(
                        label = "Espaciado entre líneas",
                        valueText = "${style.lineSpacingDp.toInt()} dp",
                        value = style.lineSpacingDp,
                        valueRange = 4f..32f,
                        onValueChange = { sp -> viewModel.updatePlayerStyle { it.copy(lineSpacingDp = sp) } }
                    )
                    StudioSliderRow(
                        label = "Transparencia del fondo",
                        valueText = "${(style.backgroundDimAlpha * 100).toInt()}%",
                        value = style.backgroundDimAlpha,
                        valueRange = 0f..0.85f,
                        onValueChange = { dim -> viewModel.updatePlayerStyle { it.copy(backgroundDimAlpha = dim) } }
                    )
                }

                item {
                    Text("Color base y color de resaltado", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp)) {
                        baseSwatches.forEach { hex ->
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(hex))
                                    .border(
                                        if (style.baseColorHex == hex) 2.5.dp else 1.dp,
                                        if (style.baseColorHex == hex) ElectricBlue else StudioOutline,
                                        CircleShape
                                    )
                                    .clickable { viewModel.updatePlayerStyle { it.copy(baseColorHex = hex) } }
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        highlightSwatches.forEach { hex ->
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(hex))
                                    .border(
                                        if (style.highlightColorHex == hex) 2.5.dp else 1.dp,
                                        if (style.highlightColorHex == hex) Color.White else StudioOutline,
                                        CircleShape
                                    )
                                    .clickable { viewModel.updatePlayerStyle { it.copy(highlightColorHex = hex) } }
                            )
                        }
                    }
                }

                item {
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

    if (showYoutube && !project.youtubeUrl.isNullOrBlank()) {
        YouTubeEmbedDialog(
            youtubeUrl = project.youtubeUrl,
            onDismiss = { showYoutube = false }
        )
    }
}
