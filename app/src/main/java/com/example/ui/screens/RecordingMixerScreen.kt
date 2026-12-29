package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.audio.AudioEngineState
import com.example.audio.RecorderState
import com.example.lyrics.LyricParsers
import com.example.model.KaraokeProject
import com.example.model.VocalPreset
import com.example.ui.components.StudioSliderRow
import com.example.ui.components.VuLevelMeter
import com.example.ui.theme.*
import com.example.ui.viewmodel.StudioUiState
import com.example.ui.viewmodel.StudioViewModel

private enum class RecordStudioSubTab(val label: String) {
    RECORD("Grabación"),
    EFFECTS("Efectos DSP"),
    MIXER("Mezclador")
}

@Composable
fun RecordingMixerScreen(
    uiState: StudioUiState,
    audioState: AudioEngineState,
    recorderState: RecorderState,
    viewModel: StudioViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var subTab by remember { mutableStateOf(RecordStudioSubTab.RECORD) }
    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var micDeniedPermanently by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                hasMicPermission = granted
                if (granted) {
                    micDeniedPermanently = false
                }
                viewModel.recorderEngine.refreshInputDevices()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted) {
            micDeniedPermanently = false
            viewModel.recorderEngine.refreshInputDevices()
            viewModel.startRecordingWithCountdown()
        } else {
            val activity = context as? Activity
            val canShowRationale = activity != null &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
            micDeniedPermanently = !canShowRationale
            viewModel.showMessage(
                if (micDeniedPermanently) {
                    "Permiso de micrófono bloqueado. Ábrelo desde Ajustes de Android."
                } else {
                    "Permiso de micrófono denegado. Habilítalo para grabar tu voz."
                }
            )
        }
    }

    val project = uiState.activeProject

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(StudioBackground)
    ) {
        Surface(color = StudioSurface, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text("Estudio Vocal y Mezcla", style = MaterialTheme.typography.headlineMedium)
                Text(
                    project?.name ?: "Sin proyecto seleccionado",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ElectricCyan
                )
                Spacer(Modifier.height(8.dp))
                TabRow(
                    selectedTabIndex = RecordStudioSubTab.entries.indexOf(subTab),
                    containerColor = StudioSurface
                ) {
                    RecordStudioSubTab.entries.forEach { tab ->
                        Tab(
                            selected = subTab == tab,
                            onClick = { subTab = tab },
                            text = { Text(tab.label) },
                            modifier = Modifier.testTag("record_subtab_${tab.name.lowercase()}")
                        )
                    }
                }
            }
        }

        if (project == null) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.Mic, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(48.dp))
                    Text("Crea o abre un proyecto para grabar y mezclar", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { viewModel.createNewProject("Sesión Vocal") }) {
                        Text("Crear proyecto vocal")
                    }
                }
            }
        } else {
            when (subTab) {
                RecordStudioSubTab.RECORD -> RecordingConsoleTab(
                    project = project,
                    uiState = uiState,
                    audioState = audioState,
                    recorderState = recorderState,
                    hasMicPermission = hasMicPermission,
                    micDeniedPermanently = micDeniedPermanently,
                    onRequestMicAndRecord = {
                        if (hasMicPermission) {
                            viewModel.startRecordingWithCountdown()
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onOpenAppSettings = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)
                        )
                        context.startActivity(intent)
                    },
                    viewModel = viewModel
                )
                RecordStudioSubTab.EFFECTS -> VocalEffectsRackTab(
                    project = project,
                    audioState = audioState,
                    viewModel = viewModel
                )
                RecordStudioSubTab.MIXER -> ThreeTrackMixerTab(
                    project = project,
                    audioState = audioState,
                    viewModel = viewModel
                )
            }
        }
    }
}

@Composable
private fun RecordingConsoleTab(
    project: KaraokeProject,
    uiState: StudioUiState,
    audioState: AudioEngineState,
    recorderState: RecorderState,
    hasMicPermission: Boolean,
    micDeniedPermanently: Boolean,
    onRequestMicAndRecord: () -> Unit,
    onOpenAppSettings: () -> Unit,
    viewModel: StudioViewModel
) {
    var deviceMenuExpanded by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Input Device & Permission Status
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Entrada de micrófono", style = MaterialTheme.typography.titleMedium)
                        IconButton(onClick = { viewModel.recorderEngine.refreshInputDevices() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Actualizar entradas de audio")
                        }
                    }

                    val selectedDevice = recorderState.availableDevices
                        .firstOrNull { it.id == recorderState.selectedDeviceId }

                    Box {
                        OutlinedButton(
                            onClick = { deviceMenuExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.SettingsInputComponent, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(selectedDevice?.label ?: "Micrófono predeterminado")
                        }
                        DropdownMenu(
                            expanded = deviceMenuExpanded,
                            onDismissRequest = { deviceMenuExpanded = false }
                        ) {
                            recorderState.availableDevices.forEach { dev ->
                                DropdownMenuItem(
                                    text = { Text(dev.label) },
                                    onClick = {
                                        viewModel.recorderEngine.selectDevice(dev.id)
                                        deviceMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    if (recorderState.isBluetoothMicSelected) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = StudioAmber.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth().border(1.dp, StudioAmber.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.BluetoothAudio, contentDescription = null, tint = StudioAmber)
                                Text(
                                    "Micrófono Bluetooth seleccionado: presenta mayor latencia y ancho de banda limitado. Usa micrófono integrado, USB o auriculares con cable para máxima fidelidad.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = StudioAmber
                                )
                            }
                        }
                    }

                    if (!hasMicPermission) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                if (micDeniedPermanently) {
                                    "El permiso de micrófono fue rechazado permanentemente. Ábrelo desde Ajustes del sistema para grabar."
                                } else {
                                    "Se requiere permiso de micrófono para capturar tu voz mientras escuchas la pista."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = StudioAmber
                            )
                            if (micDeniedPermanently) {
                                OutlinedButton(
                                    onClick = onOpenAppSettings,
                                    modifier = Modifier.testTag("open_mic_settings_btn")
                                ) {
                                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Abrir Ajustes de permisos")
                                }
                            }
                        }
                    }
                }
            }
        }

        // Main Recording Transport Console
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = StudioSurfaceHigh,
                modifier = Modifier.fillMaxWidth().border(
                    1.5.dp,
                    if (recorderState.isRecording) StudioCoral else StudioOutline,
                    RoundedCornerShape(18.dp)
                )
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (uiState.countdownSecondsLeft > 0) {
                        Text(
                            text = "${uiState.countdownSecondsLeft}",
                            style = MaterialTheme.typography.displayLarge,
                            color = ElectricCyan
                        )
                        Text("Prepárate para cantar...", color = TextSecondary)
                        OutlinedButton(onClick = { viewModel.cancelCountdown() }) {
                            Text("Cancelar cuenta")
                        }
                    } else {
                        Text(
                            text = if (recorderState.isRecording) {
                                if (recorderState.isPaused) "EN PAUSA" else "GRABANDO VOZ"
                            } else "LISTO PARA GRABAR",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (recorderState.isRecording) StudioCoral else StudioEmerald
                        )

                        Text(
                            text = LyricParsers.formatShortDisplay(recorderState.recordedMs),
                            style = MaterialTheme.typography.displayLarge
                        )

                        VuLevelMeter(
                            label = "Nivel de micrófono",
                            level = recorderState.micLevel,
                            accent = if (recorderState.isRecording) StudioCoral else StudioEmerald
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!recorderState.isRecording) {
                                FilledIconButton(
                                    onClick = onRequestMicAndRecord,
                                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = StudioCoral),
                                    modifier = Modifier.size(64.dp).testTag("record_start_btn")
                                ) {
                                    Icon(Icons.Default.FiberManualRecord, contentDescription = "Iniciar grabación", modifier = Modifier.size(32.dp))
                                }
                            } else {
                                FilledTonalIconButton(
                                    onClick = { viewModel.recorderEngine.togglePause() },
                                    modifier = Modifier.size(52.dp).testTag("record_pause_btn")
                                ) {
                                    Icon(
                                        if (recorderState.isPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                        contentDescription = if (recorderState.isPaused) "Reanudar grabación" else "Pausar grabación"
                                    )
                                }
                                FilledIconButton(
                                    onClick = { viewModel.stopAndSaveRecording() },
                                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = ElectricBlue),
                                    modifier = Modifier.size(64.dp).testTag("record_stop_save_btn")
                                ) {
                                    Icon(Icons.Default.Stop, contentDescription = "Detener y guardar", modifier = Modifier.size(30.dp))
                                }
                            }
                        }

                        Text(
                            text = if (audioState.hasMusicLoaded) {
                                "La música sonará automáticamente sincronizada al grabar (usa auriculares)."
                            } else {
                                "Sin música de fondo cargada: grabará solo tu voz."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        // Recorded Takes List
        item {
            Text(
                "Tomas guardadas (${uiState.projectRecordings.size})",
                style = MaterialTheme.typography.titleMedium
            )
        }

        if (uiState.projectRecordings.isEmpty()) {
            item {
                Text(
                    "Aún no hay tomas vocales en este proyecto.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
        } else {
            items(uiState.projectRecordings, key = { it.id }) { take ->
                val isSelected = project.activeRecordingId == take.id
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (isSelected) ElectricBlue.copy(alpha = 0.18f) else StudioSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, if (isSelected) ElectricCyan else StudioOutline, RoundedCornerShape(14.dp))
                        .clickable { viewModel.selectActiveRecording(take) }
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            if (isSelected) Icons.Default.CheckCircle else Icons.Default.MicNone,
                            contentDescription = null,
                            tint = if (isSelected) ElectricCyan else TextSecondary
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(take.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${LyricParsers.formatClock(take.durationMs)} • Offset: ${take.songOffsetMs}ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary
                            )
                        }
                        IconButton(onClick = {
                            viewModel.selectActiveRecording(take)
                            if (audioState.isPlaying) viewModel.audioEngine.pause() else viewModel.audioEngine.play()
                        }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Reproducir mezcla con esta toma")
                        }
                        IconButton(onClick = { viewModel.deleteRecording(take) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Eliminar toma", tint = StudioCoral)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VocalEffectsRackTab(
    project: KaraokeProject,
    audioState: AudioEngineState,
    viewModel: StudioViewModel
) {
    val fx = project.vocalEffects
    val presets = VocalPreset.entries.filter { it != VocalPreset.CUSTOM }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Procesador DSP vocal en tiempo real", style = MaterialTheme.typography.titleMedium)
                        Switch(
                            checked = fx.enabled,
                            onCheckedChange = { on -> viewModel.updateVocalEffects { it.copy(enabled = on) } }
                        )
                    }

                    Text("Preajustes", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(presets, key = { it.name }) { preset ->
                            FilterChip(
                                selected = fx.preset == preset,
                                onClick = { viewModel.applyVocalPreset(preset) },
                                label = { Text(preset.displayName) },
                                modifier = Modifier.testTag("fx_preset_${preset.name.lowercase()}")
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (audioState.isPlaying) viewModel.audioEngine.pause() else viewModel.audioEngine.play()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(if (audioState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(if (audioState.isPlaying) "Pausar escucha de efectos" else "Escuchar mezcla con efectos")
                    }
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Dinámica, Limpieza y Tono", style = MaterialTheme.typography.titleMedium, color = ElectricCyan)
                    StudioSliderRow(
                        label = "Ganancia de entrada",
                        valueText = String.format("%.1f dB", fx.gainDb),
                        value = fx.gainDb,
                        valueRange = -12f..12f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, gainDb = v) } }
                    )
                    StudioSliderRow(
                        label = "Reducción de ruido (Puerta)",
                        valueText = "${(fx.noiseReduction * 100).toInt()}%",
                        value = fx.noiseReduction,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, noiseReduction = v) } }
                    )
                    StudioSliderRow(
                        label = "Compresor vocal",
                        valueText = "${(fx.compressorAmount * 100).toInt()}%",
                        value = fx.compressorAmount,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, compressorAmount = v) } }
                    )
                    StudioSliderRow(
                        label = "Cambio de tono (Semitonos)",
                        valueText = String.format("%+.1f st", fx.pitchSemitones),
                        value = fx.pitchSemitones,
                        valueRange = -6f..6f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, pitchSemitones = v) } }
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Ecualizador y Filtros", style = MaterialTheme.typography.titleMedium, color = VividViolet)
                    StudioSliderRow(
                        label = "Filtro de graves",
                        valueText = String.format("%+.1f dB", fx.bassFilterDb),
                        value = fx.bassFilterDb,
                        valueRange = -10f..10f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, bassFilterDb = v) } }
                    )
                    StudioSliderRow(
                        label = "Filtro de agudos",
                        valueText = String.format("%+.1f dB", fx.trebleFilterDb),
                        value = fx.trebleFilterDb,
                        valueRange = -10f..10f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, trebleFilterDb = v) } }
                    )
                    StudioSliderRow(
                        label = "EQ Graves (Low)",
                        valueText = String.format("%+.1f dB", fx.eqLowDb),
                        value = fx.eqLowDb,
                        valueRange = -10f..10f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, eqLowDb = v) } }
                    )
                    StudioSliderRow(
                        label = "EQ Medios (Mid)",
                        valueText = String.format("%+.1f dB", fx.eqMidDb),
                        value = fx.eqMidDb,
                        valueRange = -10f..10f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, eqMidDb = v) } }
                    )
                    StudioSliderRow(
                        label = "EQ Agudos (High)",
                        valueText = String.format("%+.1f dB", fx.eqHighDb),
                        value = fx.eqHighDb,
                        valueRange = -10f..10f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, eqHighDb = v) } }
                    )
                }
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Espacio: Eco, Delay y Reverberación", style = MaterialTheme.typography.titleMedium, color = StudioEmerald)
                    StudioSliderRow(
                        label = "Eco (Mezcla)",
                        valueText = "${(fx.echoMix * 100).toInt()}%",
                        value = fx.echoMix,
                        valueRange = 0f..0.75f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, echoMix = v) } }
                    )
                    StudioSliderRow(
                        label = "Tiempo de Delay",
                        valueText = "${fx.delayMs} ms",
                        value = fx.delayMs.toFloat(),
                        valueRange = 60f..800f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, delayMs = v.toInt()) } }
                    )
                    StudioSliderRow(
                        label = "Realimentación Delay",
                        valueText = "${(fx.delayFeedback * 100).toInt()}%",
                        value = fx.delayFeedback,
                        valueRange = 0f..0.75f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, delayFeedback = v) } }
                    )
                    StudioSliderRow(
                        label = "Reverberación",
                        valueText = "${(fx.reverbMix * 100).toInt()}%",
                        value = fx.reverbMix,
                        valueRange = 0f..0.8f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, reverbMix = v) } }
                    )
                    StudioSliderRow(
                        label = "Tamaño de sala (Reverb)",
                        valueText = "${(fx.reverbRoomSize * 100).toInt()}%",
                        value = fx.reverbRoomSize,
                        valueRange = 0f..1f,
                        onValueChange = { v -> viewModel.updateVocalEffects { it.copy(preset = VocalPreset.CUSTOM, reverbRoomSize = v) } }
                    )
                }
            }
        }
    }
}

@Composable
private fun ThreeTrackMixerTab(
    project: KaraokeProject,
    audioState: AudioEngineState,
    viewModel: StudioViewModel
) {
    val mix = project.mixer

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Master Transport & Meters
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceHigh,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Mezcla sincronizada", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${LyricParsers.formatShortDisplay(audioState.positionMs)} / ${LyricParsers.formatShortDisplay(audioState.durationMs)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ElectricCyan
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledIconButton(
                                onClick = {
                                    if (audioState.isPlaying) viewModel.audioEngine.pause() else viewModel.audioEngine.play()
                                },
                                modifier = Modifier.testTag("mixer_play_btn")
                            ) {
                                Icon(if (audioState.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, contentDescription = "Reproducir mezcla")
                            }
                            OutlinedIconButton(onClick = { viewModel.audioEngine.stop() }) {
                                Icon(Icons.Default.Stop, contentDescription = "Detener mezcla")
                            }
                        }
                    }

                    VuLevelMeter("Pista 1: Música original", audioState.musicMeter, ElectricBlue)
                    VuLevelMeter("Pista 2: Voz grabada", audioState.voiceMeter, VividViolet)

                    StudioSliderRow(
                        label = "Balance de mezcla (Música ↔ Voz)",
                        valueText = "${((1f - mix.mixBalance) * 100).toInt()}% / ${(mix.mixBalance * 100).toInt()}%",
                        value = mix.mixBalance,
                        valueRange = 0f..1f,
                        onValueChange = { b -> viewModel.updateMixer { it.copy(mixBalance = b) } }
                    )
                }
            }
        }

        // Track 1: Music
        item {
            MixerTrackCard(
                title = "Pista 1 — Música original",
                accent = ElectricBlue,
                volume = mix.musicVolume,
                muted = mix.musicMuted,
                onVolumeChange = { v -> viewModel.updateMixer { it.copy(musicVolume = v) } },
                onToggleMute = { viewModel.updateMixer { it.copy(musicMuted = !it.musicMuted) } }
            )
        }

        // Track 2: Voice + Temporal Offset
        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StudioSurfaceVariant,
                modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Pista 2 — Voz grabada", style = MaterialTheme.typography.titleMedium, color = VividViolet)
                        FilterChip(
                            selected = mix.voiceMuted,
                            onClick = { viewModel.updateMixer { it.copy(voiceMuted = !it.voiceMuted) } },
                            label = { Text(if (mix.voiceMuted) "Silenciada" else "Activa") }
                        )
                    }
                    StudioSliderRow(
                        label = "Volumen de voz",
                        valueText = "${(mix.voiceVolume * 100).toInt()}%",
                        value = mix.voiceVolume,
                        valueRange = 0f..1.5f,
                        onValueChange = { v -> viewModel.updateMixer { it.copy(voiceVolume = v) } }
                    )
                    StudioSliderRow(
                        label = "Desplazamiento temporal de voz",
                        valueText = "${mix.voiceOffsetMs} ms",
                        value = mix.voiceOffsetMs.toFloat(),
                        valueRange = -1000f..1000f,
                        onValueChange = { ms -> viewModel.updateMixer { it.copy(voiceOffsetMs = ms.toLong()) } }
                    )
                }
            }
        }

        // Track 3: Effects Bus
        item {
            MixerTrackCard(
                title = "Pista 3 — Bus de efectos y procesamiento",
                accent = StudioEmerald,
                volume = mix.effectsBusLevel,
                muted = mix.effectsMuted,
                onVolumeChange = { v -> viewModel.updateMixer { it.copy(effectsBusLevel = v) } },
                onToggleMute = { viewModel.updateMixer { it.copy(effectsMuted = !it.effectsMuted) } }
            )
        }
    }
}

@Composable
private fun MixerTrackCard(
    title: String,
    accent: androidx.compose.ui.graphics.Color,
    volume: Float,
    muted: Boolean,
    onVolumeChange: (Float) -> Unit,
    onToggleMute: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = StudioSurfaceVariant,
        modifier = Modifier.fillMaxWidth().border(1.dp, StudioOutline, RoundedCornerShape(16.dp))
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = accent)
                FilterChip(
                    selected = muted,
                    onClick = onToggleMute,
                    label = { Text(if (muted) "Silenciada" else "Activa") }
                )
            }
            StudioSliderRow(
                label = "Nivel de pista",
                valueText = "${(volume * 100).toInt()}%",
                value = volume,
                valueRange = 0f..1.5f,
                onValueChange = onVolumeChange
            )
        }
    }
}
