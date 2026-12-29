package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.VideoResolutionPreset
import com.example.ui.components.StudioSliderRow
import com.example.ui.components.formatFileSize
import com.example.ui.theme.*
import com.example.ui.viewmodel.StudioUiState

@Composable
fun SettingsScreen(
    uiState: StudioUiState,
    onToggleOfflineMode: (Boolean) -> Unit,
    onLatencyChange: (Int) -> Unit,
    onCountInChange: (Int) -> Unit,
    onDefaultResolutionChange: (VideoResolutionPreset) -> Unit,
    onKeepScreenOnChange: (Boolean) -> Unit,
    onClearPcmCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    val settings = uiState.settings
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBackground),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Ajustes del estudio", style = MaterialTheme.typography.headlineMedium)
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Audio y Grabación", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)

                    StudioSliderRow(
                        label = "Calibración de latencia de micrófono",
                        valueText = "${settings.micLatencyCalibrationMs} ms",
                        value = settings.micLatencyCalibrationMs.toFloat(),
                        valueRange = 0f..300f,
                        onValueChange = { onLatencyChange(it.toInt()) }
                    )

                    StudioSliderRow(
                        label = "Cuenta regresiva antes de grabar",
                        valueText = "${settings.countInSeconds} s",
                        value = settings.countInSeconds.toFloat(),
                        valueRange = 0f..5f,
                        onValueChange = { onCountInChange(it.toInt()) }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Mantener pantalla encendida", style = MaterialTheme.typography.bodyLarge)
                            Text("Evita el bloqueo automático durante el karaoke", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        }
                        Switch(
                            checked = settings.keepScreenOn,
                            onCheckedChange = onKeepScreenOnChange,
                            modifier = Modifier.testTag("settings_keep_screen_switch")
                        )
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Exportación de vídeo por defecto", style = MaterialTheme.typography.titleMedium, color = VividViolet)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoResolutionPreset.entries.forEach { res ->
                            FilterChip(
                                selected = settings.defaultResolution == res,
                                onClick = { onDefaultResolutionChange(res) },
                                label = { Text(res.label) }
                            )
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Privacidad y Funcionamiento Offline", style = MaterialTheme.typography.titleMedium, color = StudioEmerald)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Modo estricto sin conexión", style = MaterialTheme.typography.bodyLarge)
                            Text("Desactiva búsquedas externas en LRCLIB y Deezer", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        }
                        Switch(
                            checked = settings.offlineOnlyMode,
                            onCheckedChange = onToggleOfflineMode,
                            modifier = Modifier.testTag("settings_offline_switch")
                        )
                    }

                    HorizontalDivider(color = StudioOutline)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Almacenamiento local privado", style = MaterialTheme.typography.bodyLarge)
                            Text("Uso total: ${formatFileSize(uiState.storageBytesUsed)}", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                        }
                        OutlinedButton(
                            onClick = onClearPcmCache,
                            modifier = Modifier.testTag("settings_clear_cache_btn")
                        ) {
                            Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Limpiar caché")
                        }
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = StudioEmerald)
                        Text("Compromiso Cero Publicidad y Privacidad", style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        "• Sin anuncios, sin rastreadores y sin límites de exportación.\n" +
                            "• Todas tus canciones, grabaciones vocales, proyectos y vídeos se procesan y guardan exclusivamente en tu dispositivo.\n" +
                            "• Las búsquedas opcionales en LRCLIB y Deezer solo envían el texto de búsqueda cuando tú las solicitas.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}
