package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.lyrics.LyricParsers
import com.example.model.KaraokeProject
import com.example.ui.components.formatShortDate
import com.example.ui.theme.*
import com.example.ui.viewmodel.StudioUiState

@Composable
fun ProjectsScreen(
    uiState: StudioUiState,
    onCreateProject: (String, String) -> Unit,
    onOpenProjectInStudio: (KaraokeProject) -> Unit,
    onPlayKaraoke: (KaraokeProject) -> Unit,
    onDuplicateProject: (KaraokeProject) -> Unit,
    onRenameProject: (KaraokeProject, String) -> Unit,
    onDeleteProject: (KaraokeProject) -> Unit,
    onExportProjectJson: (KaraokeProject) -> Unit,
    onImportProjectJson: () -> Unit,
    onImportMultipleAudio: () -> Unit,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var showCreateDialog by remember { mutableStateOf(false) }
    var projectToRename by remember { mutableStateOf<KaraokeProject?>(null) }
    var projectToDelete by remember { mutableStateOf<KaraokeProject?>(null) }

    val filtered = remember(uiState.projects, searchQuery) {
        if (searchQuery.isBlank()) uiState.projects
        else uiState.projects.filter {
            it.name.contains(searchQuery, ignoreCase = true) ||
                it.artist.contains(searchQuery, ignoreCase = true)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = StudioBackground,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showCreateDialog = true },
                containerColor = ElectricBlue,
                contentColor = TextPrimary,
                modifier = Modifier.testTag("projects_fab_new")
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Nuevo proyecto")
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Mis proyectos", style = MaterialTheme.typography.headlineMedium)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onImportMultipleAudio,
                        modifier = Modifier.weight(1f).testTag("import_multi_audio_btn")
                    ) {
                        Icon(Icons.Default.LibraryMusic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Importar pistas", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onImportProjectJson,
                        modifier = Modifier.weight(1f).testTag("import_project_json_btn")
                    ) {
                        Icon(Icons.Default.FileOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Importar JSON", maxLines = 1)
                    }
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Buscar por canción o artista...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("projects_search_input")
            )

            if (filtered.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, tint = TextMuted, modifier = Modifier.size(48.dp))
                        Text("No hay proyectos que coincidan", color = TextSecondary)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    items(filtered, key = { it.id }) { proj ->
                        val isActive = uiState.activeProject?.id == proj.id
                        var menuExpanded by remember { mutableStateOf(false) }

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
                                .clickable { onOpenProjectInStudio(proj) }
                                .testTag("project_card_${proj.id}")
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = proj.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = buildString {
                                                if (proj.artist.isNotBlank()) append(proj.artist).append(" • ")
                                                append(if (proj.durationMs > 0) LyricParsers.formatClock(proj.durationMs) else "Sin audio")
                                                append(" • ${proj.lyrics.size} líneas")
                                            },
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TextSecondary
                                        )
                                    }

                                    IconButton(
                                        onClick = { onPlayKaraoke(proj) },
                                        modifier = Modifier.testTag("project_play_${proj.id}")
                                    ) {
                                        Icon(Icons.Default.PlayCircle, contentDescription = "Modo Karaoke", tint = ElectricCyan)
                                    }

                                    Box {
                                        IconButton(
                                            onClick = { menuExpanded = true },
                                            modifier = Modifier.testTag("project_menu_${proj.id}")
                                        ) {
                                            Icon(Icons.Default.MoreVert, contentDescription = "Opciones del proyecto")
                                        }
                                        DropdownMenu(
                                            expanded = menuExpanded,
                                            onDismissRequest = { menuExpanded = false }
                                        ) {
                                            DropdownMenuItem(
                                                text = { Text("Editar en estudio") },
                                                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    onOpenProjectInStudio(proj)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Renombrar") },
                                                leadingIcon = { Icon(Icons.Default.DriveFileRenameOutline, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    projectToRename = proj
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Duplicar") },
                                                leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    onDuplicateProject(proj)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Exportar proyecto JSON") },
                                                leadingIcon = { Icon(Icons.Default.SaveAlt, contentDescription = null) },
                                                onClick = {
                                                    menuExpanded = false
                                                    onExportProjectJson(proj)
                                                }
                                            )
                                            DropdownMenuItem(
                                                text = { Text("Eliminar", color = StudioCoral) },
                                                leadingIcon = { Icon(Icons.Default.Delete, contentDescription = null, tint = StudioCoral) },
                                                onClick = {
                                                    menuExpanded = false
                                                    projectToDelete = proj
                                                }
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Actualizado: ${formatShortDate(proj.updatedAt)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextMuted
                                    )
                                    if (isActive) {
                                        Surface(
                                            color = ElectricBlue.copy(alpha = 0.2f),
                                            shape = RoundedCornerShape(6.dp)
                                        ) {
                                            Text(
                                                "ACTIVO",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ElectricCyan,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var title by remember { mutableStateOf("") }
        var artist by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Nuevo proyecto karaoke") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Nombre de la canción") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("new_project_title_input")
                    )
                    OutlinedTextField(
                        value = artist,
                        onValueChange = { artist = it },
                        label = { Text("Artista (opcional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("new_project_artist_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onCreateProject(title.ifBlank { "Proyecto Karaoke" }, artist)
                        showCreateDialog = false
                    },
                    modifier = Modifier.testTag("confirm_create_project_btn")
                ) { Text("Crear") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancelar") }
            }
        )
    }

    projectToRename?.let { proj ->
        var newName by remember(proj) { mutableStateOf(proj.name) }
        AlertDialog(
            onDismissRequest = { projectToRename = null },
            title = { Text("Renombrar proyecto") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("Nuevo nombre") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onRenameProject(proj, newName)
                    projectToRename = null
                }) { Text("Guardar") }
            },
            dismissButton = {
                TextButton(onClick = { projectToRename = null }) { Text("Cancelar") }
            }
        )
    }

    projectToDelete?.let { proj ->
        AlertDialog(
            onDismissRequest = { projectToDelete = null },
            title = { Text("Eliminar proyecto") },
            text = { Text("¿Seguro que quieres eliminar \"${proj.name}\" y todas sus grabaciones asociadas?") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = StudioCoral),
                    onClick = {
                        onDeleteProject(proj)
                        projectToDelete = null
                    }
                ) { Text("Eliminar") }
            },
            dismissButton = {
                TextButton(onClick = { projectToDelete = null }) { Text("Cancelar") }
            }
        )
    }
}
