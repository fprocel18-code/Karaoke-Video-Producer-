package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.model.ExportFormat
import com.example.model.ExportRecord
import com.example.model.KaraokeProject
import com.example.ui.screens.*
import com.example.ui.theme.KaraokeStudioTheme
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioSurface
import com.example.ui.viewmodel.StudioTab
import com.example.ui.viewmodel.StudioViewModel
import java.io.File

private object Routes {
    const val HOME = "home"
    const val PROJECTS = "projects"
    const val CREATE = "create"
    const val RECORD = "record"
    const val SETTINGS = "settings"
    const val PLAYER = "player"
}

private data class BottomNavDest(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

private val primaryDestinations = listOf(
    BottomNavDest(Routes.HOME, "Inicio", Icons.Filled.Home, Icons.Outlined.Home),
    BottomNavDest(Routes.PROJECTS, "Proyectos", Icons.Filled.Folder, Icons.Outlined.Folder),
    BottomNavDest(Routes.CREATE, "Crear", Icons.Filled.GraphicEq, Icons.Outlined.GraphicEq),
    BottomNavDest(Routes.RECORD, "Grabar", Icons.Filled.Mic, Icons.Outlined.MicNone),
    BottomNavDest(Routes.SETTINGS, "Ajustes", Icons.Filled.Settings, Icons.Outlined.Settings)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KaraokeStudioTheme {
                KaraokeStudioAppRoot()
            }
        }
    }
}

@Composable
fun KaraokeStudioAppRoot(viewModel: StudioViewModel = viewModel()) {
    val context = LocalContext.current
    val navController = rememberNavController()
    val navBackStack by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStack?.destination?.route ?: Routes.HOME

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val audioState by viewModel.audioState.collectAsStateWithLifecycle()
    val recorderState by viewModel.recorderState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.savePlaybackPositionSnapshot()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var askedNotifications by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(audioState.isPlaying, recorderState.isRecording, uiState.exportProgress.isRunning) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !askedNotifications &&
            (audioState.isPlaying || recorderState.isRecording || uiState.exportProgress.isRunning)
        ) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                askedNotifications = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Keep screen awake setting
    DisposableEffect(uiState.settings.keepScreenOn) {
        val window = (context as? ComponentActivity)?.window
        if (uiState.settings.keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {}
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    // ---- File & Media Pickers (Zero-Permission Photo Picker + SAF) ----

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importAudioUri(uri) {
                viewModel.setStudioTab(StudioTab.AUDIO)
                navController.navigate(Routes.CREATE) { launchSingleTop = true }
            }
        }
    }

    val multiAudioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importMultipleAudioUris(uris) {
                viewModel.setStudioTab(StudioTab.AUDIO)
                navController.navigate(Routes.CREATE) { launchSingleTop = true }
            }
        }
    }

    val lyricsPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLyricsFromUri(uri)
            viewModel.setStudioTab(StudioTab.LYRICS)
            navController.navigate(Routes.CREATE) { launchSingleTop = true }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importVideoBackgroundPhoto(uri)
            viewModel.setStudioTab(StudioTab.VIDEO)
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            viewModel.importVideoBackgroundClip(uri)
            viewModel.setStudioTab(StudioTab.VIDEO)
            navController.navigate(Routes.CREATE) { launchSingleTop = true }
        }
    }

    val projectJsonImportPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importProjectJsonFromUri(uri)
        }
    }

    var pendingProjectToExport by remember { mutableStateOf<KaraokeProject?>(null) }
    val projectJsonExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val proj = pendingProjectToExport
        pendingProjectToExport = null
        if (uri != null && proj != null) {
            viewModel.exportProjectJsonToUri(proj, uri)
        }
    }

    var pendingLyricsExportFormat by remember { mutableStateOf<ExportFormat?>(null) }
    val lyricsExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        val fmt = pendingLyricsExportFormat
        pendingLyricsExportFormat = null
        if (uri != null && fmt != null) {
            viewModel.exportTextLyricsToUri(fmt, uri)
        }
    }

    var pendingHeavyExportFormat by remember { mutableStateOf<ExportFormat?>(null) }
    val heavyExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val fmt = pendingHeavyExportFormat
        pendingHeavyExportFormat = null
        if (uri != null && fmt != null) {
            viewModel.startHeavyExport(fmt, saveToUri = uri)
        }
    }

    var pendingCopyRecord by remember { mutableStateOf<ExportRecord?>(null) }
    val copyExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val rec = pendingCopyRecord
        pendingCopyRecord = null
        if (uri != null && rec != null) {
            viewModel.copyExportedFileToUri(rec.filePath, uri)
        }
    }

    fun shareLocalFile(path: String, mimeType: String) {
        runCatching {
            val file = File(path)
            if (!file.exists()) {
                viewModel.showMessage("El archivo ya no existe")
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Compartir archivo karaoke"))
        }.onFailure {
            viewModel.showMessage("No se pudo compartir: ${it.message}")
        }
    }

    val isPlayerRoute = currentRoute == Routes.PLAYER

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp && !isPlayerRoute

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = StudioBackground,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useNavRail && !isPlayerRoute) {
                    NavigationBar(containerColor = StudioSurface) {
                        primaryDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(dest.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label, maxLines = 1) },
                                modifier = Modifier.testTag("nav_${dest.route}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(if (isPlayerRoute) PaddingValues(0.dp) else innerPadding)
            ) {
                if (useNavRail) {
                    NavigationRail(containerColor = StudioSurface) {
                        primaryDestinations.forEach { dest ->
                            val selected = currentRoute == dest.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    navController.navigate(dest.route) {
                                        popUpTo(Routes.HOME) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = {
                                    Icon(
                                        if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label) }
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = Routes.HOME,
                    modifier = Modifier.weight(1f).fillMaxHeight()
                ) {
                    composable(Routes.HOME) {
                        HomeScreen(
                            uiState = uiState,
                            onNewProjectClick = {
                                viewModel.createNewProject("Nuevo Karaoke") {
                                    viewModel.setStudioTab(StudioTab.AUDIO)
                                    navController.navigate(Routes.CREATE) { launchSingleTop = true }
                                }
                            },
                            onImportAudioClick = {
                                audioPicker.launch(arrayOf("audio/*"))
                            },
                            onImportLyricsClick = {
                                lyricsPicker.launch(arrayOf("text/*", "application/x-subrip", "*/*"))
                            },
                            onImportVideoClick = {
                                videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            onOpenRecentProject = { proj ->
                                viewModel.openProject(proj)
                                navController.navigate(Routes.CREATE) { launchSingleTop = true }
                            },
                            onPlayKaraokeProject = { proj ->
                                viewModel.openProject(proj)
                                navController.navigate(Routes.PLAYER)
                            },
                            onNavigateToProjects = {
                                navController.navigate(Routes.PROJECTS) { launchSingleTop = true }
                            },
                            onNavigateToRecordings = {
                                navController.navigate(Routes.RECORD) { launchSingleTop = true }
                            },
                            onSaveExportToUri = { rec ->
                                pendingCopyRecord = rec
                                val fileName = File(rec.filePath).name
                                copyExportLauncher.launch(fileName)
                            },
                            onShareExport = { rec ->
                                shareLocalFile(rec.filePath, rec.mimeType)
                            },
                            onDeleteExport = { rec ->
                                viewModel.deleteExportRecord(rec)
                            }
                        )
                    }

                    composable(Routes.PROJECTS) {
                        ProjectsScreen(
                            uiState = uiState,
                            onCreateProject = { name, artist ->
                                viewModel.createNewProject(name, artist) {
                                    navController.navigate(Routes.CREATE) { launchSingleTop = true }
                                }
                            },
                            onOpenProjectInStudio = { proj ->
                                viewModel.openProject(proj)
                                navController.navigate(Routes.CREATE) { launchSingleTop = true }
                            },
                            onPlayKaraoke = { proj ->
                                viewModel.openProject(proj)
                                navController.navigate(Routes.PLAYER)
                            },
                            onDuplicateProject = { viewModel.duplicateProject(it) },
                            onRenameProject = { p, name -> viewModel.renameProject(p, name) },
                            onDeleteProject = { viewModel.deleteProject(it) },
                            onExportProjectJson = { proj ->
                                pendingProjectToExport = proj
                                val safeName = proj.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                projectJsonExportLauncher.launch("${safeName}.karaoke.json")
                            },
                            onImportProjectJson = {
                                projectJsonImportPicker.launch(arrayOf("application/json", "text/*", "*/*"))
                            },
                            onImportMultipleAudio = {
                                multiAudioPicker.launch(arrayOf("audio/*"))
                            }
                        )
                    }

                    composable(Routes.CREATE) {
                        CreateStudioScreen(
                            uiState = uiState,
                            audioState = audioState,
                            viewModel = viewModel,
                            onImportAudio = { audioPicker.launch(arrayOf("audio/*")) },
                            onImportLyrics = { lyricsPicker.launch(arrayOf("text/*", "application/x-subrip", "*/*")) },
                            onImportPhoto = {
                                photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                            onImportVideo = {
                                videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            onOpenPlayer = {
                                navController.navigate(Routes.PLAYER)
                            },
                            onSaveLyricsToUri = { fmt ->
                                pendingLyricsExportFormat = fmt
                                val base = (uiState.activeProject?.name ?: "karaoke").replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                lyricsExportLauncher.launch("${base}.${fmt.extension}")
                            },
                            onSaveHeavyExportToUri = { fmt ->
                                pendingHeavyExportFormat = fmt
                                val base = (uiState.activeProject?.name ?: "karaoke").replace(Regex("[^a-zA-Z0-9._-]"), "_")
                                heavyExportLauncher.launch("${base}.${fmt.extension}")
                            },
                            onShareFile = ::shareLocalFile
                        )
                    }

                    composable(Routes.RECORD) {
                        RecordingMixerScreen(
                            uiState = uiState,
                            audioState = audioState,
                            recorderState = recorderState,
                            viewModel = viewModel
                        )
                    }

                    composable(Routes.SETTINGS) {
                        SettingsScreen(
                            uiState = uiState,
                            onToggleOfflineMode = { viewModel.setOfflineOnlyMode(it) },
                            onLatencyChange = { viewModel.setMicLatencyCalibrationMs(it) },
                            onCountInChange = { viewModel.setCountInSeconds(it) },
                            onDefaultResolutionChange = { viewModel.setDefaultResolution(it) },
                            onKeepScreenOnChange = { viewModel.setKeepScreenOn(it) },
                            onClearPcmCache = { viewModel.clearPcmCache() }
                        )
                    }

                    composable(Routes.PLAYER) {
                        KaraokePlayerScreen(
                            uiState = uiState,
                            audioState = audioState,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() }
                        )
                    }
                }
            }
        }
    }
}
