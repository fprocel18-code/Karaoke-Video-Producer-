package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.lyrics.LyricParsers
import com.example.model.ExportRecord
import com.example.model.KaraokeProject
import com.example.ui.components.StudioQuickTile
import com.example.ui.components.formatFileSize
import com.example.ui.components.formatShortDate
import com.example.ui.theme.*
import com.example.ui.viewmodel.StudioUiState
import java.io.File

@Composable
fun HomeScreen(
    uiState: StudioUiState,
    onNewProjectClick: () -> Unit,
    onImportAudioClick: () -> Unit,
    onImportLyricsClick: () -> Unit,
    onImportVideoClick: () -> Unit,
    onOpenRecentProject: (KaraokeProject) -> Unit,
    onPlayKaraokeProject: (KaraokeProject) -> Unit,
    onNavigateToProjects: () -> Unit,
    onNavigateToRecordings: () -> Unit,
    onSaveExportToUri: (ExportRecord) -> Unit,
    onShareExport: (ExportRecord) -> Unit,
    onDeleteExport: (ExportRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    var showExportsDialog by remember { mutableStateOf(false) }

    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_studio_hero_1798556038712)
    } else null

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBackground),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Studio Hero Banner
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .border(1.dp, StudioOutline, RoundedCornerShape(22.dp))
            ) {
                AsyncImage(
                    model = R.drawable.img_studio_hero_1798556038712,
                    contentDescription = "Estudio de producción Karaoke Studio Pro",
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0x660A0B10),
                                    Color(0xEE0A0B10)
                                )
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            color = ElectricBlue.copy(alpha = 0.25f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "100% SIN ANUNCIOS • OFFLINE",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Text(
                        text = "Karaoke Studio Pro",
                        style = MaterialTheme.typography.headlineMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = "Sincroniza letras, graba tu voz con DSP y exporta vídeo MP4",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        }

        // Primary Quick Actions Grid (2 columns)
        item {
            Text(
                text = "Acciones rápidas",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioQuickTile(
                        title = "Nuevo proyecto",
                        subtitle = "Estudio desde cero",
                        icon = Icons.Default.AddCircle,
                        accent = ElectricBlue,
                        testTag = "home_new_project",
                        onClick = onNewProjectClick,
                        modifier = Modifier.weight(1f)
                    )
                    StudioQuickTile(
                        title = "Importar canción",
                        subtitle = "MP3, WAV, M4A, FLAC",
                        icon = Icons.Default.LibraryMusic,
                        accent = ElectricCyan,
                        testTag = "home_import_song",
                        onClick = onImportAudioClick,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioQuickTile(
                        title = "Importar letras",
                        subtitle = "LRC, ELRC, SRT, TXT",
                        icon = Icons.Default.Subtitles,
                        accent = VividViolet,
                        testTag = "home_import_lyrics",
                        onClick = onImportLyricsClick,
                        modifier = Modifier.weight(1f)
                    )
                    StudioQuickTile(
                        title = "Importar vídeo",
                        subtitle = "Fondo en bucle MP4",
                        icon = Icons.Default.VideoLibrary,
                        accent = NeonViolet,
                        testTag = "home_import_video",
                        onClick = onImportVideoClick,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StudioQuickTile(
                        title = "Mis canciones",
                        subtitle = "${uiState.projects.size} proyectos",
                        icon = Icons.Outlined.QueueMusic,
                        accent = StudioEmerald,
                        testTag = "home_my_songs",
                        onClick = onNavigateToProjects,
                        modifier = Modifier.weight(1f)
                    )
                    StudioQuickTile(
                        title = "Mis grabaciones",
                        subtitle = "${uiState.allRecordings.size} tomas vocales",
                        icon = Icons.Outlined.Mic,
                        accent = StudioAmber,
                        testTag = "home_my_recordings",
                        onClick = onNavigateToRecordings,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val latest = uiState.projects.firstOrNull()
                    StudioQuickTile(
                        title = "Abrir reciente",
                        subtitle = latest?.name ?: "Sin proyectos aún",
                        icon = Icons.Default.History,
                        accent = ElectricBlue,
                        testTag = "home_open_recent",
                        onClick = {
                            if (latest != null) onOpenRecentProject(latest) else onNewProjectClick()
                        },
                        modifier = Modifier.weight(1f)
                    )
                    StudioQuickTile(
                        title = "Exportaciones",
                        subtitle = "${uiState.exports.size} archivos",
                        icon = Icons.Outlined.SaveAlt,
                        accent = StudioEmerald,
                        testTag = "home_exports",
                        onClick = { showExportsDialog = true },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Recent Projects Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Proyectos recientes",
                    style = MaterialTheme.typography.titleLarge
                )
                TextButton(
                    onClick = onNavigateToProjects,
                    modifier = Modifier.testTag("home_see_all_projects")
                ) {
                    Text("Ver todos")
                }
            }
        }

        if (uiState.projects.isEmpty()) {
            item {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = StudioSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, StudioOutline, RoundedCornerShape(18.dp))
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Default.GraphicEq,
                            contentDescription = null,
                            tint = ElectricCyan,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = "Tu estudio está listo",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Crea un proyecto nuevo o importa una canción desde tu teléfono para empezar a sincronizar letras.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                        Button(
                            onClick = onNewProjectClick,
                            modifier = Modifier.testTag("home_empty_create_btn")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text("Crear primer proyecto")
                        }
                    }
                }
            }
        } else {
            items(uiState.projects.take(6), key = { it.id }) { project ->
                RecentProjectCard(
                    project = project,
                    isActive = uiState.activeProject?.id == project.id,
                    onOpen = { onOpenRecentProject(project) },
                    onPlayKaraoke = { onPlayKaraokeProject(project) }
                )
            }
        }
    }

    if (showExportsDialog) {
        ExportsHistoryDialog(
            exports = uiState.exports,
            onDismiss = { showExportsDialog = false },
            onSaveToUri = onSaveExportToUri,
            onShare = onShareExport,
            onDelete = onDeleteExport
        )
    }
}

@Composable
private fun RecentProjectCard(
    project: KaraokeProject,
    isActive: Boolean,
    onOpen: () -> Unit,
    onPlayKaraoke: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (isActive) StudioSurfaceHigh else StudioSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isActive) 1.5.dp else 1.dp,
                color = if (isActive) ElectricBlue else StudioOutline,
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onOpen)
            .testTag("recent_project_${project.id}")
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Thumbnail
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(listOf(ElectricBlue.copy(alpha = 0.35f), VividViolet.copy(alpha = 0.45f)))
                    ),
                contentAlignment = Alignment.Center
            ) {
                val artFile = project.coverArtworkPath?.let { File(it) }?.takeIf { it.exists() }
                if (artFile != null) {
                    AsyncImage(
                        model = artFile,
                        contentDescription = project.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = ElectricCyan,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val meta = buildString {
                    if (project.artist.isNotBlank()) append(project.artist).append(" • ")
                    append(if (project.durationMs > 0) LyricParsers.formatClock(project.durationMs) else "Sin audio")
                    append(" • ${project.lyrics.size} líneas")
                }
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatShortDate(project.updatedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
            }

            IconButton(
                onClick = onPlayKaraoke,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(ElectricBlue.copy(alpha = 0.18f))
                    .testTag("play_karaoke_${project.id}")
            ) {
                Icon(
                    Icons.Default.PlayArrow,
                    contentDescription = "Abrir reproductor karaoke",
                    tint = ElectricCyan
                )
            }
        }
    }
}

@Composable
private fun ExportsHistoryDialog(
    exports: List<ExportRecord>,
    onDismiss: () -> Unit,
    onSaveToUri: (ExportRecord) -> Unit,
    onShare: (ExportRecord) -> Unit,
    onDelete: (ExportRecord) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Exportaciones recientes") },
        text = {
            if (exports.isEmpty()) {
                Text(
                    "Aún no has exportado archivos. Crea letras, audio o vídeo karaoke desde la pestaña Exportar.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(exports, key = { it.id }) { rec ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = StudioSurfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(rec.projectTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${rec.formatLabel} • ${formatFileSize(rec.sizeBytes)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = TextSecondary
                                    )
                                }
                                IconButton(onClick = { onSaveToUri(rec) }) {
                                    Icon(Icons.Default.SaveAlt, contentDescription = "Guardar archivo")
                                }
                                IconButton(onClick = { onShare(rec) }) {
                                    Icon(Icons.Default.Share, contentDescription = "Compartir")
                                }
                                IconButton(onClick = { onDelete(rec) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Eliminar", tint = StudioCoral)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Cerrar") }
        }
    )
}
