package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.example.KaraokeStudioApp
import com.example.audio.AudioDecoder
import com.example.audio.AudioEngineState
import com.example.audio.RecorderState
import com.example.data.local.ProjectJsonSerializer
import com.example.data.local.StudioSettings
import com.example.export.AudioExporter
import com.example.export.VideoKaraokeExporter
import com.example.lyrics.LyricParsers
import com.example.model.*
import com.example.service.MediaExportService
import com.example.sync.ManualSyncEngine
import com.example.sync.ManualSyncState
import com.example.sync.WordCursor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

enum class StudioTab(val label: String) {
    AUDIO("Audio"),
    LYRICS("Letra"),
    SYNC_PRO("Sync Pro"),
    WORDS("Palabras"),
    VIDEO("Vídeo"),
    EXPORT("Exportar")
}

data class StudioUiState(
    val projects: List<KaraokeProject> = emptyList(),
    val activeProject: KaraokeProject? = null,
    val projectRecordings: List<RecordingTake> = emptyList(),
    val allRecordings: List<RecordingTake> = emptyList(),
    val exports: List<ExportRecord> = emptyList(),
    val settings: StudioSettings = StudioSettings(),
    val waveformPeaks: List<Float> = emptyList(),
    val isDecodingAudio: Boolean = false,
    val activeStudioTab: StudioTab = StudioTab.AUDIO,
    val liveSyncLineIndex: Int = 0,
    val liveSyncWordIndex: Int = 0,
    val countdownSecondsLeft: Int = 0,
    val lrcResults: List<LrcLibResult> = emptyList(),
    val deezerResults: List<SearchSongResult> = emptyList(),
    val isSearching: Boolean = false,
    val searchError: String? = null,
    val exportProgress: ExportProgressState = ExportProgressState(),
    val availableExportFormats: List<ExportFormat> = emptyList(),
    val storageBytesUsed: Long = 0L,
    val snackbarMessage: String? = null
)

class StudioViewModel(
    application: Application,
    private val savedStateHandle: SavedStateHandle
) : AndroidViewModel(application) {

    companion object {
        private const val KEY_ACTIVE_PROJECT_ID = "active_project_id"
        private const val KEY_ACTIVE_STUDIO_TAB = "active_studio_tab"
        private const val KEY_LIVE_SYNC_LINE = "live_sync_line_idx"
        private const val KEY_LIVE_SYNC_WORD = "live_sync_word_idx"
        private const val KEY_LAST_POSITION_MS = "last_position_ms"
    }

    private val container = (application as KaraokeStudioApp).container
    private val repository = container.repository
    private val searchRepository = container.searchRepository
    private val settingsDataStore = container.settingsDataStore
    val audioEngine = container.audioEngine
    val recorderEngine = container.recorderEngine

    private val _activeProject = MutableStateFlow<KaraokeProject?>(null)
    private val _waveformPeaks = MutableStateFlow<List<Float>>(emptyList())
    private val _isDecodingAudio = MutableStateFlow(false)
    private val _activeStudioTab = MutableStateFlow(
        savedStateHandle.get<String>(KEY_ACTIVE_STUDIO_TAB)
            ?.let { raw -> StudioTab.entries.firstOrNull { it.name == raw } }
            ?: StudioTab.AUDIO
    )
    private val _liveSyncLineIndex = MutableStateFlow(
        savedStateHandle.get<Int>(KEY_LIVE_SYNC_LINE) ?: 0
    )
    private val _liveSyncWordIndex = MutableStateFlow(
        savedStateHandle.get<Int>(KEY_LIVE_SYNC_WORD) ?: 0
    )
    private val _countdownSecondsLeft = MutableStateFlow(0)
    private val _lrcResults = MutableStateFlow<List<LrcLibResult>>(emptyList())
    private val _deezerResults = MutableStateFlow<List<SearchSongResult>>(emptyList())
    private val _isSearching = MutableStateFlow(false)
    private val _searchError = MutableStateFlow<String?>(null)
    private val _exportProgress = MutableStateFlow(ExportProgressState())
    private val _storageBytesUsed = MutableStateFlow(0L)
    private val _snackbarMessage = MutableStateFlow<String?>(null)

    private var currentPcmFile: File? = null
    private var audioLoadJob: Job? = null
    private var exportJob: Job? = null
    private var countdownJob: Job? = null
    @Volatile private var internalSyncCommit = false
    @Volatile private var pendingPlayAfterAudioLoad = false
    @Volatile private var lastRecoveredProjectId: String? = null
    @Volatile private var lastRecoveryTimestampMs: Long = 0L

    val audioState: StateFlow<AudioEngineState> = audioEngine.state
    val recorderState: StateFlow<RecorderState> = recorderEngine.state

    val manualSyncEngine = ManualSyncEngine(
        clock = audioEngine,
        onLyricsCommitted = { updatedLines ->
            internalSyncCommit = true
            updateAndPersistActiveProject { it.copy(lyrics = updatedLines) }
            internalSyncCommit = false
        },
        onCursorChanged = { cursor ->
            _liveSyncLineIndex.value = cursor.lineIndex
            _liveSyncWordIndex.value = cursor.wordIndex
            savedStateHandle[KEY_LIVE_SYNC_LINE] = cursor.lineIndex
            savedStateHandle[KEY_LIVE_SYNC_WORD] = cursor.wordIndex
        }
    )
    val manualSyncState: StateFlow<ManualSyncState> = manualSyncEngine.state

    private val supportedFormats: List<ExportFormat> by lazy {
        val hasAac = AudioExporter.isAacEncoderAvailable()
        val hasH264 = VideoKaraokeExporter.isH264EncoderAvailable()
        ExportFormat.entries.filter { fmt ->
            when (fmt) {
                ExportFormat.M4A_MIX, ExportFormat.M4A_VOCAL -> hasAac
                ExportFormat.MP4_VIDEO -> hasH264 && hasAac
                else -> true
            }
        }
    }

    val uiState: StateFlow<StudioUiState> = combine(
        repository.allProjects,
        _activeProject,
        repository.allRecordings,
        repository.allExports,
        settingsDataStore.settingsFlow,
        _waveformPeaks,
        _isDecodingAudio,
        _activeStudioTab,
        _liveSyncLineIndex,
        _liveSyncWordIndex,
        _countdownSecondsLeft,
        _lrcResults,
        _deezerResults,
        _isSearching,
        _searchError,
        _exportProgress,
        _storageBytesUsed,
        _snackbarMessage
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val projects = values[0] as List<KaraokeProject>
        val activeProj = values[1] as KaraokeProject?
        @Suppress("UNCHECKED_CAST")
        val allRecs = values[2] as List<RecordingTake>
        @Suppress("UNCHECKED_CAST")
        val exports = values[3] as List<ExportRecord>
        val settings = values[4] as StudioSettings
        @Suppress("UNCHECKED_CAST")
        val waveform = values[5] as List<Float>
        val decoding = values[6] as Boolean
        val studioTab = values[7] as StudioTab
        val syncLineIdx = values[8] as Int
        val syncWordIdx = values[9] as Int
        val countdown = values[10] as Int
        @Suppress("UNCHECKED_CAST")
        val lrcRes = values[11] as List<LrcLibResult>
        @Suppress("UNCHECKED_CAST")
        val deezerRes = values[12] as List<SearchSongResult>
        val searching = values[13] as Boolean
        val searchErr = values[14] as String?
        val expProg = values[15] as ExportProgressState
        val storageUsed = values[16] as Long
        val snack = values[17] as String?

        val projRecs = if (activeProj != null) allRecs.filter { it.projectId == activeProj.id } else emptyList()

        StudioUiState(
            projects = projects,
            activeProject = activeProj,
            projectRecordings = projRecs,
            allRecordings = allRecs,
            exports = exports,
            settings = settings,
            waveformPeaks = waveform,
            isDecodingAudio = decoding,
            activeStudioTab = studioTab,
            liveSyncLineIndex = syncLineIdx,
            liveSyncWordIndex = syncWordIdx,
            countdownSecondsLeft = countdown,
            lrcResults = lrcRes,
            deezerResults = deezerRes,
            isSearching = searching,
            searchError = searchErr,
            exportProgress = expProg,
            availableExportFormats = supportedFormats,
            storageBytesUsed = storageUsed,
            snackbarMessage = snack
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = StudioUiState(availableExportFormats = supportedFormats)
    )

    init {
        recorderEngine.refreshInputDevices()
        refreshStorageStats()
        audioEngine.onMissingPcmRecovery = { requestAudioRecoveryAndPlay() }
        viewModelScope.launch {
            settingsDataStore.settingsFlow.collect { s ->
                manualSyncEngine.setResponseDelay(s.syncResponseDelayMs, s.syncCompensationEnabled)
                manualSyncEngine.setCaptureMode(s.syncCaptureMode)
                manualSyncEngine.setPreviewWindow(s.syncPreviewWordsBefore, s.syncPreviewWordsAfter)
            }
        }
        viewModelScope.launch {
            audioEngine.state
                .map { it.isPlaying }
                .distinctUntilChanged()
                .collect { playing ->
                    manualSyncEngine.onPlaybackStateChanged(playing)
                }
        }
        viewModelScope.launch {
            audioEngine.state
                .map { it.lastError }
                .distinctUntilChanged()
                .collect { err ->
                    if (!err.isNullOrBlank()) {
                        showMessage(err)
                        audioEngine.clearError()
                    }
                }
        }
        viewModelScope.launch {
            val all = repository.allProjects.firstOrNull().orEmpty()
            val savedId = savedStateHandle.get<String>(KEY_ACTIVE_PROJECT_ID)
            val restored = savedId?.let { id -> all.firstOrNull { it.id == id } }
            val target = restored ?: all.firstOrNull()
            if (target != null && _activeProject.value == null) {
                if (restored != null) {
                    val savedPos = savedStateHandle.get<Long>(KEY_LAST_POSITION_MS) ?: 0L
                    val savedLine = savedStateHandle.get<Int>(KEY_LIVE_SYNC_LINE) ?: 0
                    val savedWord = savedStateHandle.get<Int>(KEY_LIVE_SYNC_WORD) ?: 0
                    openProject(target, initialPositionMs = savedPos, restoredSyncLine = savedLine, restoredSyncWord = savedWord)
                } else {
                    openProject(target)
                }
            }
        }
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun setStudioTab(tab: StudioTab) {
        _activeStudioTab.value = tab
        savedStateHandle[KEY_ACTIVE_STUDIO_TAB] = tab.name
    }

    fun savePlaybackPositionSnapshot() {
        savedStateHandle[KEY_LAST_POSITION_MS] = audioEngine.currentPositionMs()
        _activeProject.value?.id?.let { savedStateHandle[KEY_ACTIVE_PROJECT_ID] = it }
        savedStateHandle[KEY_LIVE_SYNC_LINE] = _liveSyncLineIndex.value
        savedStateHandle[KEY_LIVE_SYNC_WORD] = _liveSyncWordIndex.value
    }

    fun refreshStorageStats() {
        viewModelScope.launch(Dispatchers.IO) {
            _storageBytesUsed.value = repository.fileStorage.totalStorageBytes()
        }
    }

    // ---- PROJECT CRUD ----

    fun createNewProject(name: String, artist: String = "", onOpened: () -> Unit = {}) {
        viewModelScope.launch {
            val created = repository.createProject(name, artist)
            openProject(created)
            refreshStorageStats()
            onOpened()
        }
    }

    fun openProject(
        project: KaraokeProject,
        initialPositionMs: Long = 0L,
        restoredSyncLine: Int = 0,
        restoredSyncWord: Int = 0
    ) {
        _activeProject.value = project
        savedStateHandle[KEY_ACTIVE_PROJECT_ID] = project.id
        val clampedLine = if (project.lyrics.isNotEmpty()) {
            restoredSyncLine.coerceIn(0, project.lyrics.lastIndex)
        } else 0
        _liveSyncLineIndex.value = clampedLine
        _liveSyncWordIndex.value = restoredSyncWord.coerceAtLeast(0)
        savedStateHandle[KEY_LIVE_SYNC_LINE] = clampedLine
        savedStateHandle[KEY_LIVE_SYNC_WORD] = restoredSyncWord.coerceAtLeast(0)
        manualSyncEngine.loadProjectLyrics(
            rawLines = project.lyrics,
            savedCursor = if (restoredSyncLine > 0 || restoredSyncWord > 0) WordCursor(clampedLine, restoredSyncWord) else null
        )
        audioEngine.clearFragmentLoop()
        audioEngine.updateMixerAndEffects(project.mixer, project.vocalEffects)
        pendingPlayAfterAudioLoad = false
        lastRecoveredProjectId = null
        reloadProjectAudio(project, initialPositionMs)
    }

    private fun updateAndPersistActiveProject(transform: (KaraokeProject) -> KaraokeProject) {
        val current = _activeProject.value ?: return
        val updated = transform(current).copy(updatedAt = System.currentTimeMillis())
        _activeProject.value = updated
        if (!internalSyncCommit && updated.lyrics != current.lyrics) {
            manualSyncEngine.loadProjectLyrics(
                rawLines = updated.lyrics,
                savedCursor = WordCursor(_liveSyncLineIndex.value, _liveSyncWordIndex.value)
            )
        }
        audioEngine.updateMixerAndEffects(updated.mixer, updated.vocalEffects)
        viewModelScope.launch {
            repository.saveProject(updated)
        }
    }

    fun renameProject(project: KaraokeProject, newName: String) {
        if (newName.isBlank()) return
        val updated = project.copy(name = newName.trim(), updatedAt = System.currentTimeMillis())
        if (_activeProject.value?.id == project.id) {
            _activeProject.value = updated
            audioEngine.updateTrackMetadata(updated.name, updated.artist)
        }
        viewModelScope.launch {
            repository.saveProject(updated)
            showMessage("Proyecto renombrado")
        }
    }

    fun updateSongTitleAndArtist(title: String, artist: String) {
        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        updateAndPersistActiveProject { proj ->
            val nextName = cleanTitle.ifBlank { proj.name }
            audioEngine.updateTrackMetadata(nextName, cleanArtist)
            proj.copy(name = nextName, artist = cleanArtist)
        }
    }

    fun duplicateProject(project: KaraokeProject) {
        viewModelScope.launch {
            val copy = repository.duplicateProject(project)
            openProject(copy)
            showMessage("Proyecto duplicado: ${copy.name}")
        }
    }

    fun deleteProject(project: KaraokeProject) {
        viewModelScope.launch {
            if (_activeProject.value?.id == project.id) {
                audioEngine.stop()
                _activeProject.value = null
                _waveformPeaks.value = emptyList()
                currentPcmFile = null
            }
            repository.deleteProject(project.id)
            refreshStorageStats()
            showMessage("Proyecto eliminado")
        }
    }

    fun exportProjectJsonToUri(project: KaraokeProject, uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val json = ProjectJsonSerializer.projectToExportJson(project)
                repository.fileStorage.writeTextToUri(uri, json)
            }.onSuccess {
                showMessage("Proyecto JSON exportado correctamente")
            }.onFailure {
                showMessage("Error al exportar proyecto: ${it.message}")
            }
        }
    }

    fun importProjectJsonFromUri(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                val raw = repository.fileStorage.readTextFromUri(uri)
                val imported = ProjectJsonSerializer.importProjectFromJson(
                    rawJson = raw,
                    allowedRootDir = repository.fileStorage.projectsDirRoot
                ) ?: throw IllegalArgumentException("Archivo JSON de proyecto no válido")
                repository.saveProject(imported)
                openProject(imported)
            }.onSuccess {
                showMessage("Proyecto importado correctamente")
            }.onFailure {
                showMessage("Error al importar proyecto: ${it.message}")
            }
        }
    }

    // ---- AUDIO IMPORT & PLAYBACK ----

    private suspend fun ensureActiveProject(defaultName: String = "Nuevo Karaoke"): KaraokeProject {
        return _activeProject.value ?: repository.createProject(defaultName).also {
            _activeProject.value = it
        }
    }

    fun importAudioUri(uri: Uri, onDone: () -> Unit = {}) {
        audioLoadJob?.cancel()
        audioLoadJob = viewModelScope.launch {
            val proj = ensureActiveProject("Canción importada")
            _isDecodingAudio.value = true
            runCatching {
                val (copiedFile, displayName) = repository.fileStorage.copyUriToProjectFile(
                    uri = uri,
                    projectId = proj.id,
                    subNamePrefix = "audio",
                    fallbackExtension = "mp3"
                )
                val pcmCache = repository.fileStorage.pcmCacheFileFor(copiedFile.absolutePath)
                val decoded = AudioDecoder.decodeToPcmCache(copiedFile, pcmCache)
                val cleanTitle = displayName.substringBeforeLast('.').ifBlank { proj.name }
                val nextName = if (proj.name == "Nuevo Karaoke" || proj.name == "Canción importada") cleanTitle else proj.name

                val updated = proj.copy(
                    name = nextName,
                    audioPath = copiedFile.absolutePath,
                    audioDisplayName = displayName,
                    durationMs = decoded.durationMs,
                    trimStartMs = 0L,
                    trimEndMs = decoded.durationMs,
                    updatedAt = System.currentTimeMillis()
                )
                _activeProject.value = updated
                repository.saveProject(updated)
                currentPcmFile = decoded.pcmFile
                _waveformPeaks.value = decoded.waveformPeaks

                val voiceFile = findActiveRecordingFile(updated)
                val shouldAutoPlay = pendingPlayAfterAudioLoad
                pendingPlayAfterAudioLoad = false
                audioEngine.loadTracks(
                    musicPcm = currentPcmFile,
                    voiceWav = voiceFile,
                    trimStart = updated.trimStartMs,
                    trimEnd = updated.trimEndMs,
                    title = updated.name,
                    artist = updated.artist
                )
                refreshStorageStats()
                if (shouldAutoPlay && (currentPcmFile != null || voiceFile != null)) {
                    audioEngine.play()
                }
            }.onSuccess {
                showMessage("Canción importada y lista en el estudio")
                onDone()
            }.onFailure { err ->
                pendingPlayAfterAudioLoad = false
                showMessage("No se pudo decodificar el audio: ${err.message}")
            }
            _isDecodingAudio.value = false
        }
    }

    fun importMultipleAudioUris(uris: List<Uri>, onDone: () -> Unit = {}) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isDecodingAudio.value = true
            var importedCount = 0
            var lastProject: KaraokeProject? = null
            for (uri in uris) {
                runCatching {
                    val tempProj = repository.createProject("Canción importada")
                    val (copiedFile, displayName) = repository.fileStorage.copyUriToProjectFile(
                        uri = uri,
                        projectId = tempProj.id,
                        subNamePrefix = "audio",
                        fallbackExtension = "mp3"
                    )
                    val pcmCache = repository.fileStorage.pcmCacheFileFor(copiedFile.absolutePath)
                    val decoded = AudioDecoder.decodeToPcmCache(copiedFile, pcmCache)
                    val cleanTitle = displayName.substringBeforeLast('.').ifBlank { tempProj.name }
                    val finalProj = tempProj.copy(
                        name = cleanTitle,
                        audioPath = copiedFile.absolutePath,
                        audioDisplayName = displayName,
                        durationMs = decoded.durationMs,
                        trimStartMs = 0L,
                        trimEndMs = decoded.durationMs,
                        updatedAt = System.currentTimeMillis()
                    )
                    repository.saveProject(finalProj)
                    lastProject = finalProj
                    importedCount++
                }
            }
            _isDecodingAudio.value = false
            refreshStorageStats()
            if (lastProject != null) {
                openProject(lastProject!!)
                showMessage("$importedCount canción(es) importada(s) correctamente")
                onDone()
            } else {
                showMessage("No se pudieron importar los archivos de audio seleccionados")
            }
        }
    }

    fun generatePracticeGuideTrack() {
        audioLoadJob?.cancel()
        audioLoadJob = viewModelScope.launch {
            val proj = ensureActiveProject("Pista de práctica")
            _isDecodingAudio.value = true
            runCatching {
                val targetFile = File(repository.fileStorage.projectDir(proj.id), "guide_${System.currentTimeMillis()}.wav")
                val durMs = AudioDecoder.generatePracticeGuideWav(targetFile, durationSec = 24)
                val pcmCache = repository.fileStorage.pcmCacheFileFor(targetFile.absolutePath)
                val decoded = AudioDecoder.decodeToPcmCache(targetFile, pcmCache)
                val updated = proj.copy(
                    audioPath = targetFile.absolutePath,
                    audioDisplayName = "Pista_guía_estudio.wav",
                    durationMs = durMs,
                    trimStartMs = 0L,
                    trimEndMs = durMs,
                    updatedAt = System.currentTimeMillis()
                )
                _activeProject.value = updated
                repository.saveProject(updated)
                currentPcmFile = decoded.pcmFile
                _waveformPeaks.value = decoded.waveformPeaks
                audioEngine.loadTracks(
                    musicPcm = currentPcmFile,
                    voiceWav = findActiveRecordingFile(updated),
                    trimStart = 0L,
                    trimEnd = durMs,
                    title = updated.name,
                    artist = updated.artist
                )
                refreshStorageStats()
            }.onSuccess {
                showMessage("Pista guía generada localmente (24s)")
            }.onFailure {
                showMessage("Error al generar pista guía: ${it.message}")
            }
            _isDecodingAudio.value = false
        }
    }

    private fun requestAudioRecoveryAndPlay() {
        val proj = _activeProject.value ?: run {
            showMessage("Aún no hay una pista de audio cargada")
            return
        }
        val audioFile = proj.audioPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        if (audioFile == null) {
            pendingPlayAfterAudioLoad = false
            showMessage("Este proyecto no tiene archivo de audio disponible. Impórtalo en la pestaña Audio.")
            return
        }
        if (_isDecodingAudio.value) {
            pendingPlayAfterAudioLoad = true
            showMessage("Preparando audio... la reproducción iniciará al terminar.")
            return
        }
        val now = System.currentTimeMillis()
        if (lastRecoveredProjectId == proj.id && now - lastRecoveryTimestampMs < 10_000L) {
            pendingPlayAfterAudioLoad = false
            showMessage("No se pudo preparar el archivo de audio para reproducción.")
            return
        }
        lastRecoveredProjectId = proj.id
        lastRecoveryTimestampMs = now
        val resumePos = audioEngine.currentPositionMs()
        pendingPlayAfterAudioLoad = true
        showMessage("Reconstruyendo caché de audio...")
        reloadProjectAudio(proj, seekAfterLoadMs = resumePos, autoPlay = true)
    }

    private fun reloadProjectAudio(
        project: KaraokeProject,
        seekAfterLoadMs: Long = 0L,
        autoPlay: Boolean = false
    ) {
        audioLoadJob?.cancel()
        audioLoadJob = viewModelScope.launch {
            val audioFile = project.audioPath?.let { File(it) }?.takeIf { it.exists() }
            if (audioFile != null) {
                _isDecodingAudio.value = true
                runCatching {
                    val pcmCache = repository.fileStorage.pcmCacheFileFor(audioFile.absolutePath)
                    val decoded = AudioDecoder.decodeToPcmCache(audioFile, pcmCache)
                    currentPcmFile = decoded.pcmFile
                    _waveformPeaks.value = decoded.waveformPeaks
                    val voiceFile = findActiveRecordingFile(project)
                    audioEngine.loadTracks(
                        musicPcm = currentPcmFile,
                        voiceWav = voiceFile,
                        trimStart = project.trimStartMs,
                        trimEnd = project.trimEndMs,
                        title = project.name,
                        artist = project.artist
                    )
                    if (seekAfterLoadMs > 0L) {
                        audioEngine.seekToMs(seekAfterLoadMs)
                    }
                    val triggerPlay = autoPlay || pendingPlayAfterAudioLoad
                    pendingPlayAfterAudioLoad = false
                    if (triggerPlay && (currentPcmFile != null || voiceFile != null)) {
                        audioEngine.play()
                    }
                }.onFailure { err ->
                    pendingPlayAfterAudioLoad = false
                    _waveformPeaks.value = emptyList()
                    currentPcmFile = null
                    showMessage("Error preparando audio: ${err.message ?: "formato incompatible"}")
                }
                _isDecodingAudio.value = false
            } else {
                pendingPlayAfterAudioLoad = false
                currentPcmFile = null
                _waveformPeaks.value = emptyList()
                val voiceFile = findActiveRecordingFile(project)
                audioEngine.loadTracks(
                    musicPcm = null,
                    voiceWav = voiceFile,
                    trimStart = project.trimStartMs,
                    trimEnd = project.trimEndMs,
                    title = project.name,
                    artist = project.artist
                )
                if (seekAfterLoadMs > 0L) {
                    audioEngine.seekToMs(seekAfterLoadMs)
                }
                if (autoPlay && voiceFile != null) {
                    audioEngine.play()
                }
            }
        }
    }

    private suspend fun findActiveRecordingFile(project: KaraokeProject): File? {
        val recs = repository.observeProjectRecordings(project.id).first()
        val chosen = project.activeRecordingId?.let { id -> recs.firstOrNull { it.id == id } }
            ?: recs.firstOrNull()
        return chosen?.filePath?.let { File(it) }?.takeIf { it.exists() && it.length() > 44 }
    }

    fun updateTrimRange(startMs: Long, endMs: Long) {
        updateAndPersistActiveProject { proj ->
            val maxDur = proj.durationMs.coerceAtLeast(audioState.value.durationMs)
            val s = startMs.coerceIn(0L, maxDur)
            val e = endMs.coerceIn(min(maxDur, s + 300L), maxDur)
            audioEngine.updateTrimRange(s, e)
            proj.copy(trimStartMs = s, trimEndMs = e)
        }
    }

    fun seekRelative(deltaMs: Long) {
        audioEngine.seekToMs(audioState.value.positionMs + deltaMs)
    }

    fun openProjectAndPlayNext(direction: Int) {
        val all = uiState.value.projects
        val currentId = _activeProject.value?.id ?: return
        val idx = all.indexOfFirst { it.id == currentId }
        if (idx < 0 || all.size <= 1) return
        val nextIdx = (idx + direction + all.size) % all.size
        openProject(all[nextIdx])
    }

    // ---- LYRICS EDITOR & SYNC ----

    fun importLyricsFromUri(uri: Uri) {
        viewModelScope.launch {
            ensureActiveProject("Proyecto con letra")
            runCatching {
                val raw = repository.fileStorage.readTextFromUri(uri)
                val parsed = LyricParsers.parseAuto(raw)
                updateAndPersistActiveProject { it.copy(lyrics = parsed) }
            }.onSuccess {
                showMessage("Letras importadas correctamente")
            }.onFailure {
                showMessage("Error al leer archivo de letras: ${it.message}")
            }
        }
    }

    fun setLyricsFromRawText(rawText: String) {
        val parsed = LyricParsers.parseAuto(rawText)
        updateAndPersistActiveProject { it.copy(lyrics = parsed) }
    }

    fun addLyricLine(text: String) {
        if (text.isBlank()) return
        updateAndPersistActiveProject { proj ->
            val lastEnd = proj.lyrics.lastOrNull()?.endMs ?: 0L
            val newLine = LyricLine(
                text = text.trim(),
                startMs = lastEnd,
                endMs = lastEnd + 3500L
            )
            proj.copy(lyrics = proj.lyrics + newLine)
        }
    }

    fun insertLyricLineAfter(afterLineId: String, text: String) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return
        val proj = _activeProject.value ?: return
        val list = proj.lyrics.toMutableList()
        val idx = list.indexOfFirst { it.id == afterLineId }
        if (idx < 0) return

        val currentLine = list[idx]
        val nextLine = list.getOrNull(idx + 1)
        val (newStart, newEnd) = when {
            currentLine.startMs == 0L && currentLine.endMs == 0L -> 0L to 0L
            nextLine != null && nextLine.startMs > currentLine.endMs + 400L -> {
                currentLine.endMs to min(currentLine.endMs + 3000L, nextLine.startMs)
            }
            else -> currentLine.endMs to (currentLine.endMs + 3000L)
        }
        val inserted = LyricLine(
            text = cleanText,
            startMs = newStart,
            endMs = newEnd,
            words = LyricParsers.tokenizeUnsyncedWords(cleanText)
        )
        list.add(idx + 1, inserted)

        // Move cursor to the newly inserted line if we were positioned on it, or shift if above cursor
        val curLineIdx = _liveSyncLineIndex.value
        val curWordIdx = _liveSyncWordIndex.value
        val (nextCursorLine, nextCursorWord) = when {
            idx < curLineIdx -> (curLineIdx + 1) to curWordIdx
            else -> curLineIdx to curWordIdx
        }
        _liveSyncLineIndex.value = nextCursorLine.coerceIn(0, list.lastIndex)
        _liveSyncWordIndex.value = nextCursorWord
        savedStateHandle[KEY_LIVE_SYNC_LINE] = _liveSyncLineIndex.value
        savedStateHandle[KEY_LIVE_SYNC_WORD] = _liveSyncWordIndex.value

        updateAndPersistActiveProject { it.copy(lyrics = list) }
        showMessage("Línea añadida debajo de #${idx + 1}")
    }

    fun updateLyricLine(lineId: String, newText: String, startMs: Long, endMs: Long) {
        updateAndPersistActiveProject { proj ->
            val updated = proj.lyrics.map { line ->
                if (line.id == lineId) {
                    val safeStart = max(0L, startMs)
                    val safeEnd = max(safeStart + 150L, endMs)
                    val words = if (line.text != newText) emptyList() else line.words
                    line.copy(text = newText, startMs = safeStart, endMs = safeEnd, words = words)
                } else line
            }
            proj.copy(lyrics = updated)
        }
    }

    fun deleteLyricLine(lineId: String) {
        val proj = _activeProject.value ?: return
        val idx = proj.lyrics.indexOfFirst { it.id == lineId }
        if (idx < 0) return
        val remaining = proj.lyrics.filterNot { it.id == lineId }

        val curLineIdx = _liveSyncLineIndex.value
        val nextLineIdx = when {
            remaining.isEmpty() -> 0
            idx < curLineIdx -> (curLineIdx - 1).coerceIn(0, remaining.lastIndex)
            idx == curLineIdx -> curLineIdx.coerceIn(0, remaining.lastIndex)
            else -> curLineIdx.coerceIn(0, remaining.lastIndex)
        }
        val nextWordIdx = if (idx == curLineIdx || remaining.isEmpty()) 0 else _liveSyncWordIndex.value
        _liveSyncLineIndex.value = nextLineIdx
        _liveSyncWordIndex.value = nextWordIdx
        savedStateHandle[KEY_LIVE_SYNC_LINE] = nextLineIdx
        savedStateHandle[KEY_LIVE_SYNC_WORD] = nextWordIdx

        updateAndPersistActiveProject { it.copy(lyrics = remaining) }
        showMessage("Línea #${idx + 1} eliminada")
    }

    fun splitLyricLine(lineId: String) {
        updateAndPersistActiveProject { proj ->
            val list = proj.lyrics.toMutableList()
            val idx = list.indexOfFirst { it.id == lineId }
            if (idx < 0) return@updateAndPersistActiveProject proj
            val target = list[idx]
            val words = target.text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
            if (words.size < 2) return@updateAndPersistActiveProject proj
            val midWord = words.size / 2
            val firstText = words.take(midWord).joinToString(" ")
            val secondText = words.drop(midWord).joinToString(" ")
            val midTime = target.startMs + (target.endMs - target.startMs) / 2L
            list[idx] = target.copy(text = firstText, endMs = midTime, words = emptyList())
            list.add(idx + 1, LyricLine(text = secondText, startMs = midTime, endMs = target.endMs))
            proj.copy(lyrics = list)
        }
    }

    fun joinWithNextLine(lineId: String) {
        updateAndPersistActiveProject { proj ->
            val list = proj.lyrics.toMutableList()
            val idx = list.indexOfFirst { it.id == lineId }
            if (idx < 0 || idx >= list.lastIndex) return@updateAndPersistActiveProject proj
            val a = list[idx]
            val b = list[idx + 1]
            list[idx] = a.copy(
                text = "${a.text} ${b.text}".trim(),
                endMs = max(a.endMs, b.endMs),
                words = emptyList()
            )
            list.removeAt(idx + 1)
            proj.copy(lyrics = list)
        }
    }

    fun moveLyricLine(lineId: String, delta: Int) {
        updateAndPersistActiveProject { proj ->
            val list = proj.lyrics.toMutableList()
            val idx = list.indexOfFirst { it.id == lineId }
            val target = idx + delta
            if (idx in list.indices && target in list.indices) {
                val item = list.removeAt(idx)
                list.add(target, item)
            }
            proj.copy(lyrics = list)
        }
    }

    fun shiftGlobalOffset(deltaMs: Long) {
        updateAndPersistActiveProject { proj ->
            proj.copy(globalLyricOffsetMs = proj.globalLyricOffsetMs + deltaMs)
        }
    }

    fun setLiveSyncLineIndex(idx: Int, resetWordIndex: Boolean = false) {
        val count = _activeProject.value?.lyrics?.size ?: 0
        if (count > 0) {
            val prev = _liveSyncLineIndex.value
            val clamped = idx.coerceIn(0, count - 1)
            _liveSyncLineIndex.value = clamped
            savedStateHandle[KEY_LIVE_SYNC_LINE] = clamped
            if (resetWordIndex || clamped != prev) {
                _liveSyncWordIndex.value = 0
                savedStateHandle[KEY_LIVE_SYNC_WORD] = 0
            }
        }
    }

    fun markLiveLineStart() {
        val proj = _activeProject.value ?: return
        val lines = proj.lyrics.toMutableList()
        val idx = _liveSyncLineIndex.value
        if (idx !in lines.indices) return
        val nowMs = max(0L, audioState.value.positionMs - proj.globalLyricOffsetMs)

        // Close previous line's end cleanly if needed
        if (idx > 0 && lines[idx - 1].endMs > nowMs) {
            lines[idx - 1] = lines[idx - 1].copy(endMs = max(lines[idx - 1].startMs + 150L, nowMs))
        }
        val cur = lines[idx]
        val nextEnd = max(nowMs + 2500L, cur.endMs.takeIf { it > nowMs } ?: (nowMs + 3500L))
        lines[idx] = cur.copy(startMs = nowMs, endMs = nextEnd, words = emptyList())

        updateAndPersistActiveProject { it.copy(lyrics = lines) }
        if (idx + 1 < lines.size) {
            _liveSyncLineIndex.value = idx + 1
            savedStateHandle[KEY_LIVE_SYNC_LINE] = idx + 1
        }
    }

    fun markLiveLineEnd() {
        val proj = _activeProject.value ?: return
        val lines = proj.lyrics.toMutableList()
        val idx = _liveSyncLineIndex.value
        if (idx !in lines.indices) return
        val nowMs = max(0L, audioState.value.positionMs - proj.globalLyricOffsetMs)
        val cur = lines[idx]
        lines[idx] = cur.copy(endMs = max(cur.startMs + 150L, nowMs))
        updateAndPersistActiveProject { it.copy(lyrics = lines) }
    }

    // ---- WORD-BY-WORD SYNC ----

    fun ensureLineHasWords(lineId: String) {
        val proj = _activeProject.value ?: return
        val target = proj.lyrics.firstOrNull { it.id == lineId } ?: return
        if (target.words.isNotEmpty()) return
        updateAndPersistActiveProject { current ->
            current.copy(
                lyrics = current.lyrics.map { line ->
                    if (line.id == lineId && line.words.isEmpty()) {
                        line.copy(words = LyricParsers.splitLineIntoWords(line))
                    } else line
                }
            )
        }
    }

    fun autoDistributeAllWords() {
        updateAndPersistActiveProject { proj ->
            proj.copy(
                lyrics = proj.lyrics.map { line ->
                    line.copy(words = LyricParsers.splitLineIntoWords(line))
                }
            )
        }
        showMessage("Tiempos palabra por palabra distribuidos")
    }

    fun setLiveSyncWordIndex(idx: Int) {
        val clamped = idx.coerceAtLeast(0)
        _liveSyncWordIndex.value = clamped
        savedStateHandle[KEY_LIVE_SYNC_WORD] = clamped
    }

    fun stampCurrentWordInLiveMode(lineId: String) {
        val proj = _activeProject.value ?: return
        val lineIdx = proj.lyrics.indexOfFirst { it.id == lineId }
        if (lineIdx < 0) return
        val line = proj.lyrics[lineIdx]
        val words = (if (line.words.isNotEmpty()) line.words else LyricParsers.splitLineIntoWords(line)).toMutableList()
        if (words.isEmpty()) return
        val wIdx = _liveSyncWordIndex.value.coerceIn(0, words.lastIndex)

        val nowMs = max(0L, audioState.value.positionMs - proj.globalLyricOffsetMs)
        if (wIdx > 0) {
            val prev = words[wIdx - 1]
            words[wIdx - 1] = prev.copy(endMs = max(prev.startMs + 80L, nowMs))
        }
        val cur = words[wIdx]
        words[wIdx] = cur.copy(startMs = nowMs, endMs = max(nowMs + 350L, cur.endMs), isSynced = true)

        val hasEarlierSyncedWord = words.any { it.isSynced && it.startMs > 0L }
        val updatedLine = line.copy(
            startMs = if (wIdx == 0 || !hasEarlierSyncedWord || line.startMs == 0L) nowMs else min(line.startMs, nowMs),
            endMs = max(line.endMs, words.last().endMs),
            words = words
        )
        val newLyrics = proj.lyrics.toMutableList().apply { set(lineIdx, updatedLine) }

        if (wIdx + 1 < words.size) {
            val nextWordIdx = wIdx + 1
            _liveSyncWordIndex.value = nextWordIdx
            savedStateHandle[KEY_LIVE_SYNC_WORD] = nextWordIdx
        } else if (lineIdx + 1 < newLyrics.size) {
            val nextLineIdx = lineIdx + 1
            _liveSyncLineIndex.value = nextLineIdx
            savedStateHandle[KEY_LIVE_SYNC_LINE] = nextLineIdx
            _liveSyncWordIndex.value = 0
            savedStateHandle[KEY_LIVE_SYNC_WORD] = 0
        }

        updateAndPersistActiveProject { it.copy(lyrics = newLyrics) }
    }

    fun resetAllSyncTimestamps() {
        val proj = _activeProject.value ?: return
        if (proj.lyrics.isEmpty()) return

        _liveSyncLineIndex.value = 0
        _liveSyncWordIndex.value = 0
        savedStateHandle[KEY_LIVE_SYNC_LINE] = 0
        savedStateHandle[KEY_LIVE_SYNC_WORD] = 0

        if (manualSyncEngine.state.value.lines.isNotEmpty()) {
            manualSyncEngine.resetAllTimestamps()
            if (proj.globalLyricOffsetMs != 0L) {
                internalSyncCommit = true
                updateAndPersistActiveProject { it.copy(globalLyricOffsetMs = 0L) }
                internalSyncCommit = false
            }
        } else {
            val cleared = proj.lyrics.map { line ->
                val clearedWords = if (line.words.isNotEmpty()) {
                    line.words.map { it.copy(startMs = 0L, endMs = 0L, isSynced = false) }
                } else {
                    LyricParsers.tokenizeUnsyncedWords(line.text)
                }
                line.copy(startMs = 0L, endMs = 0L, words = clearedWords)
            }
            updateAndPersistActiveProject { it.copy(lyrics = cleared, globalLyricOffsetMs = 0L) }
        }
        showMessage("Marcas de tiempo borradas. Letras listas para empezar desde cero.")
    }

    fun updateWordTiming(
        lineId: String,
        wordId: String,
        newText: String,
        startMs: Long,
        endMs: Long,
        endLocked: Boolean? = null
    ) {
        val safeStart = max(0L, startMs)
        val safeEnd = max(safeStart + 80L, endMs)
        updateAndPersistActiveProject { proj ->
            proj.copy(
                lyrics = proj.lyrics.map { line ->
                    if (line.id != lineId) line
                    else {
                        val updatedWords = line.words.map { w ->
                            if (w.id == wordId) w.copy(
                                text = newText.trim().ifBlank { w.text },
                                startMs = safeStart,
                                endMs = safeEnd,
                                isSynced = true,
                                endLocked = endLocked ?: w.endLocked
                            ) else w
                        }
                        val nextStart = if (line.startMs == 0L && line.endMs == 0L) {
                            updatedWords.minOfOrNull { it.startMs } ?: 0L
                        } else {
                            min(line.startMs, updatedWords.minOfOrNull { it.startMs } ?: line.startMs)
                        }
                        val nextEnd = max(line.endMs, updatedWords.maxOfOrNull { it.endMs } ?: line.endMs)
                        line.copy(
                            text = updatedWords.joinToString(" ") { it.text },
                            startMs = nextStart,
                            endMs = nextEnd,
                            words = updatedWords
                        )
                    }
                }
            )
        }
    }

    // ---- SEARCH (LRCLIB / DEEZER / YOUTUBE) ----

    fun searchLrcLib(query: String, artist: String, album: String) {
        if (uiState.value.settings.offlineOnlyMode) {
            _searchError.value = "Modo sin conexión activado en Ajustes. Desactívalo para consultar LRCLIB."
            return
        }
        viewModelScope.launch {
            _isSearching.value = true
            _searchError.value = null
            searchRepository.searchLrcLib(query = query, artistName = artist, albumName = album)
                .onSuccess { list ->
                    _lrcResults.value = list
                    if (list.isEmpty()) _searchError.value = "No se encontraron letras en LRCLIB"
                }
                .onFailure { err ->
                    _searchError.value = "Sin conexión o LRCLIB no disponible: ${err.message}"
                }
            _isSearching.value = false
        }
    }

    fun importLrcLibResult(item: LrcLibResult) {
        viewModelScope.launch {
            val proj = ensureActiveProject(item.trackName)
            val lines = when {
                !item.syncedLyrics.isNullOrBlank() -> LyricParsers.parseLrc(item.syncedLyrics)
                !item.plainLyrics.isNullOrBlank() -> LyricParsers.parsePlainText(item.plainLyrics)
                else -> emptyList()
            }
            val updated = proj.copy(
                name = if (proj.name == "Nuevo Karaoke") item.trackName else proj.name,
                artist = item.artistName,
                album = item.albumName,
                lyrics = lines,
                updatedAt = System.currentTimeMillis()
            )
            _activeProject.value = updated
            audioEngine.updateTrackMetadata(updated.name, updated.artist)
            repository.saveProject(updated)
            val kind = if (!item.syncedLyrics.isNullOrBlank()) "sincronizadas" else "sin sincronizar (listas para marcar)"
            showMessage("Letras $kind importadas de LRCLIB")
        }
    }

    fun searchDeezer(query: String) {
        if (uiState.value.settings.offlineOnlyMode) {
            _searchError.value = "Modo sin conexión activado en Ajustes."
            return
        }
        viewModelScope.launch {
            _isSearching.value = true
            _searchError.value = null
            searchRepository.searchDeezerSongs(query)
                .onSuccess { list ->
                    _deezerResults.value = list
                    if (list.isEmpty()) _searchError.value = "Sin resultados en Deezer"
                }
                .onFailure { err ->
                    _searchError.value = "Error consultando Deezer: ${err.message}"
                }
            _isSearching.value = false
        }
    }

    fun applySongMetadata(song: SearchSongResult) {
        viewModelScope.launch {
            val proj = ensureActiveProject(song.title)
            val updated = proj.copy(
                name = song.title,
                artist = song.artist,
                album = song.album,
                updatedAt = System.currentTimeMillis()
            )
            _activeProject.value = updated
            audioEngine.updateTrackMetadata(updated.name, updated.artist)
            repository.saveProject(updated)
            showMessage("Metadatos aplicados: ${song.title} - ${song.artist}")
        }
    }

    fun setYoutubeUrl(url: String) {
        updateAndPersistActiveProject { it.copy(youtubeUrl = url.trim().ifBlank { null }) }
        showMessage("Enlace de YouTube asociado al proyecto")
    }

    // ---- VOICE RECORDING, EFFECTS & MIXER ----

    fun startRecordingWithCountdown() {
        val proj = _activeProject.value ?: run {
            viewModelScope.launch {
                val created = ensureActiveProject("Grabación Karaoke")
                beginRecordingFlow(created)
            }
            return
        }
        beginRecordingFlow(proj)
    }

    private fun beginRecordingFlow(proj: KaraokeProject) {
        if (recorderState.value.isRecording || _countdownSecondsLeft.value > 0) return
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            val countSec = uiState.value.settings.countInSeconds
            for (sec in countSec downTo 1) {
                _countdownSecondsLeft.value = sec
                delay(1000L)
            }
            _countdownSecondsLeft.value = 0

            val outFile = repository.fileStorage.createRecordingFile(proj.id)
            val songStartMs = audioState.value.positionMs
            val calibratedOffset = songStartMs - uiState.value.settings.micLatencyCalibrationMs.toLong()

            // Start backing track simultaneously (muted voice so mic doesn't echo old take)
            val currentMixer = proj.mixer
            audioEngine.updateMixerAndEffects(currentMixer.copy(voiceMuted = true), proj.vocalEffects)
            if (audioState.value.hasMusicLoaded && !audioState.value.isPlaying) {
                audioEngine.play()
            }

            recorderEngine.startRecording(outFile) { err ->
                showMessage(err)
            }
            // Store offset in active mixer state
            updateAndPersistActiveProject { p ->
                p.copy(mixer = p.mixer.copy(voiceOffsetMs = calibratedOffset))
            }
        }
    }

    fun cancelCountdown() {
        countdownJob?.cancel()
        _countdownSecondsLeft.value = 0
    }

    fun stopAndSaveRecording(customName: String? = null) {
        viewModelScope.launch {
            audioEngine.pause()
            val file = recorderEngine.stopRecordingAndAwait()
            val proj = _activeProject.value ?: return@launch
            audioEngine.updateMixerAndEffects(proj.mixer, proj.vocalEffects)
            if (file != null) {
                val durMs = AudioDecoder.readAudioDurationMs(file.absolutePath)
                    .takeIf { it > 0 } ?: recorderState.value.recordedMs
                val takeCount = uiState.value.projectRecordings.size + 1
                val take = RecordingTake(
                    projectId = proj.id,
                    name = customName?.ifBlank { null } ?: "Toma vocal #$takeCount",
                    filePath = file.absolutePath,
                    durationMs = durMs,
                    songOffsetMs = proj.mixer.voiceOffsetMs
                )
                repository.saveRecording(take)
                val updated = proj.copy(activeRecordingId = take.id)
                _activeProject.value = updated
                repository.saveProject(updated)
                audioEngine.loadTracks(
                    musicPcm = currentPcmFile,
                    voiceWav = file,
                    trimStart = updated.trimStartMs,
                    trimEnd = updated.trimEndMs,
                    title = updated.name,
                    artist = updated.artist
                )
                refreshStorageStats()
                showMessage("Grabación guardada (${LyricParsers.formatClock(durMs)})")
            }
        }
    }

    fun selectActiveRecording(take: RecordingTake) {
        val proj = _activeProject.value ?: return
        val updated = proj.copy(
            activeRecordingId = take.id,
            mixer = proj.mixer.copy(voiceOffsetMs = take.songOffsetMs)
        )
        _activeProject.value = updated
        viewModelScope.launch { repository.saveProject(updated) }
        val voiceFile = File(take.filePath).takeIf { it.exists() }
        audioEngine.loadTracks(
            musicPcm = currentPcmFile,
            voiceWav = voiceFile,
            trimStart = updated.trimStartMs,
            trimEnd = updated.trimEndMs,
            title = updated.name,
            artist = updated.artist
        )
    }

    fun deleteRecording(take: RecordingTake) {
        viewModelScope.launch {
            repository.deleteRecording(take)
            val proj = _activeProject.value
            if (proj != null && proj.activeRecordingId == take.id) {
                val updated = proj.copy(activeRecordingId = null)
                _activeProject.value = updated
                repository.saveProject(updated)
                audioEngine.loadTracks(
                    musicPcm = currentPcmFile,
                    voiceWav = null,
                    trimStart = updated.trimStartMs,
                    trimEnd = updated.trimEndMs,
                    title = updated.name,
                    artist = updated.artist
                )
            }
            refreshStorageStats()
            showMessage("Toma eliminada")
        }
    }

    fun updateVocalEffects(transform: (VocalEffectsConfig) -> VocalEffectsConfig) {
        updateAndPersistActiveProject { proj ->
            proj.copy(vocalEffects = transform(proj.vocalEffects))
        }
    }

    fun applyVocalPreset(preset: VocalPreset) {
        updateAndPersistActiveProject { proj ->
            proj.copy(vocalEffects = VocalEffectsConfig.fromPreset(preset))
        }
    }

    fun updateMixer(transform: (MixerConfig) -> MixerConfig) {
        updateAndPersistActiveProject { proj ->
            proj.copy(mixer = transform(proj.mixer))
        }
    }

    // ---- PLAYER STYLE & VIDEO COMPOSER ----

    fun updatePlayerStyle(transform: (KaraokePlayerStyle) -> KaraokePlayerStyle) {
        updateAndPersistActiveProject { proj ->
            proj.copy(playerStyle = transform(proj.playerStyle))
        }
    }

    fun updateVideoConfig(transform: (VideoComposerConfig) -> VideoComposerConfig) {
        updateAndPersistActiveProject { proj ->
            proj.copy(videoConfig = transform(proj.videoConfig))
        }
    }

    fun importVideoBackgroundPhoto(uri: Uri) {
        viewModelScope.launch {
            val proj = ensureActiveProject("Karaoke Visual")
            runCatching {
                val (file, _) = repository.fileStorage.copyUriToProjectFile(uri, proj.id, "bg_photo", "jpg")
                updateAndPersistActiveProject { p ->
                    p.copy(
                        coverArtworkPath = file.absolutePath,
                        videoConfig = p.videoConfig.copy(
                            backgroundMode = VideoBackgroundMode.IMAGE,
                            imagePath = file.absolutePath
                        )
                    )
                }
                refreshStorageStats()
            }.onSuccess {
                showMessage("Fotografía de fondo cargada")
            }.onFailure {
                showMessage("Error al importar foto: ${it.message}")
            }
        }
    }

    fun importVideoBackgroundClip(uri: Uri) {
        viewModelScope.launch {
            val proj = ensureActiveProject("Karaoke Vídeo")
            runCatching {
                val (file, _) = repository.fileStorage.copyUriToProjectFile(uri, proj.id, "bg_video", "mp4")
                updateAndPersistActiveProject { p ->
                    p.copy(
                        videoConfig = p.videoConfig.copy(
                            backgroundMode = VideoBackgroundMode.VIDEO_LOOP,
                            videoPath = file.absolutePath
                        )
                    )
                }
                refreshStorageStats()
            }.onSuccess {
                showMessage("Vídeo de fondo importado")
            }.onFailure {
                showMessage("Error al importar vídeo: ${it.message}")
            }
        }
    }

    // ---- EXPORTS ----

    fun generateLyricsText(format: ExportFormat): String {
        val proj = _activeProject.value ?: return ""
        return when (format) {
            ExportFormat.LRC -> LyricParsers.exportLrc(proj.name, proj.artist, proj.lyrics, proj.globalLyricOffsetMs)
            ExportFormat.ENHANCED_LRC -> LyricParsers.exportEnhancedLrc(proj.name, proj.artist, proj.lyrics, proj.globalLyricOffsetMs)
            ExportFormat.SRT -> LyricParsers.exportSrt(proj.lyrics, proj.globalLyricOffsetMs)
            ExportFormat.CSV -> LyricParsers.exportCsv(proj.lyrics, proj.globalLyricOffsetMs)
            ExportFormat.TTML -> LyricParsers.exportTtml(proj.name, proj.lyrics, proj.globalLyricOffsetMs)
            ExportFormat.SMULE -> LyricParsers.exportSmuleCompatible(proj.name, proj.artist, proj.lyrics, proj.globalLyricOffsetMs)
            else -> ""
        }
    }

    fun exportTextLyricsToUri(format: ExportFormat, destUri: Uri) {
        val proj = _activeProject.value ?: return
        viewModelScope.launch {
            runCatching {
                val content = generateLyricsText(format)
                repository.fileStorage.writeTextToUri(destUri, content)
                val internalCopy = repository.fileStorage.createExportFile(proj.name, format.extension)
                internalCopy.writeText(content)
                repository.recordExport(
                    ExportRecord(
                        projectId = proj.id,
                        projectTitle = proj.name,
                        formatLabel = format.title,
                        mimeType = format.mimeType,
                        filePath = internalCopy.absolutePath,
                        sizeBytes = internalCopy.length()
                    )
                )
            }.onSuccess {
                showMessage("Letras exportadas (${format.extension.uppercase()})")
            }.onFailure {
                showMessage("Error al exportar letras: ${it.message}")
            }
        }
    }

    fun startHeavyExport(format: ExportFormat, saveToUri: Uri? = null) {
        val proj = _activeProject.value ?: return
        if (_exportProgress.value.isRunning) return

        exportJob = viewModelScope.launch {
            val appCtx = getApplication<Application>()
            val startTime = System.currentTimeMillis()
            var lastNotifMs = 0L
            MediaExportService.cancelRequestedCallback = { cancelExport() }
            runCatching { MediaExportService.start(appCtx, proj.name) }

            val reportProgress: (Float, String) -> Unit = { p, msg ->
                _exportProgress.update { it.copy(progress = p, statusText = msg) }
                val now = System.currentTimeMillis()
                if (now - lastNotifMs >= 200L || p >= 0.99f) {
                    lastNotifMs = now
                    runCatching { MediaExportService.updateProgress(appCtx, proj.name, p) }
                }
            }

            _exportProgress.value = ExportProgressState(
                isRunning = true,
                format = format,
                progress = 0.02f,
                statusText = "Preparando exportación ${format.title}...",
                elapsedMs = 0L
            )
            val timerJob = launch {
                while (true) {
                    delay(250L)
                    _exportProgress.update { it.copy(elapsedMs = System.currentTimeMillis() - startTime) }
                }
            }

            try {
                val activeRec = uiState.value.projectRecordings
                    .firstOrNull { it.id == proj.activeRecordingId }
                    ?: uiState.value.projectRecordings.firstOrNull()

                val outFile = repository.fileStorage.createExportFile(proj.name, format.extension)
                val produced: File = when (format) {
                    ExportFormat.WAV_MIX -> AudioExporter.exportMixedWav(
                        proj, currentPcmFile, activeRec, vocalOnly = false, outputFile = outFile, onProgress = reportProgress
                    )
                    ExportFormat.WAV_VOCAL -> AudioExporter.exportMixedWav(
                        proj, currentPcmFile, activeRec, vocalOnly = true, outputFile = outFile, onProgress = reportProgress
                    )
                    ExportFormat.M4A_MIX -> AudioExporter.exportMixedM4a(
                        proj, currentPcmFile, activeRec, vocalOnly = false, outputFile = outFile, onProgress = reportProgress
                    )
                    ExportFormat.M4A_VOCAL -> AudioExporter.exportMixedM4a(
                        proj, currentPcmFile, activeRec, vocalOnly = true, outputFile = outFile, onProgress = reportProgress
                    )
                    ExportFormat.MP4_VIDEO -> VideoKaraokeExporter.exportMp4(
                        context = appCtx,
                        project = proj,
                        musicPcm = currentPcmFile,
                        recording = activeRec,
                        outputMp4 = outFile,
                        onProgress = reportProgress
                    )
                    else -> throw IllegalArgumentException("Formato no compatible")
                }

                if (saveToUri != null) {
                    repository.fileStorage.copyFileToUri(produced, saveToUri)
                }

                repository.recordExport(
                    ExportRecord(
                        projectId = proj.id,
                        projectTitle = proj.name,
                        formatLabel = format.title,
                        mimeType = format.mimeType,
                        filePath = produced.absolutePath,
                        sizeBytes = produced.length()
                    )
                )
                refreshStorageStats()
                _exportProgress.value = ExportProgressState(
                    isRunning = false,
                    format = format,
                    progress = 1f,
                    statusText = "Exportación completada",
                    elapsedMs = System.currentTimeMillis() - startTime,
                    completedFilePath = produced.absolutePath
                )
                showMessage("Exportación lista: ${produced.name}")
            } catch (_: CancellationException) {
                _exportProgress.value = ExportProgressState(
                    isRunning = false,
                    statusText = "Exportación cancelada. El proyecto está intacto."
                )
            } catch (e: Exception) {
                _exportProgress.value = ExportProgressState(
                    isRunning = false,
                    format = format,
                    errorMessage = e.message ?: "Error desconocido al exportar"
                )
            } finally {
                timerJob.cancel()
                runCatching { MediaExportService.stop(appCtx) }
            }
        }
    }

    fun cancelExport() {
        exportJob?.cancel()
        exportJob = null
    }

    fun copyExportedFileToUri(filePath: String, destUri: Uri) {
        viewModelScope.launch {
            runCatching {
                repository.fileStorage.copyFileToUri(File(filePath), destUri)
            }.onSuccess {
                showMessage("Archivo guardado en la ubicación elegida")
            }.onFailure {
                showMessage("Error al guardar archivo: ${it.message}")
            }
        }
    }

    fun deleteExportRecord(record: ExportRecord) {
        viewModelScope.launch {
            repository.deleteExport(record)
            refreshStorageStats()
        }
    }

    // ---- SETTINGS ----

    fun setOfflineOnlyMode(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setOfflineOnlyMode(enabled) }
    }

    fun setMicLatencyCalibrationMs(ms: Int) {
        viewModelScope.launch { settingsDataStore.setMicLatencyCalibrationMs(ms) }
    }

    fun setDefaultResolution(res: VideoResolutionPreset) {
        viewModelScope.launch { settingsDataStore.setDefaultResolution(res) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setKeepScreenOn(enabled) }
    }

    fun setCountInSeconds(sec: Int) {
        viewModelScope.launch { settingsDataStore.setCountInSeconds(sec) }
    }

    // ---- MANUAL SYNC PRO ----

    fun setSyncResponseDelay(ms: Int) {
        val clamped = ms.coerceIn(0, 600)
        manualSyncEngine.setResponseDelay(clamped)
        viewModelScope.launch { settingsDataStore.setSyncResponseDelayMs(clamped) }
    }

    fun setSyncCompensationEnabled(enabled: Boolean) {
        manualSyncEngine.setCompensationEnabled(enabled)
        viewModelScope.launch { settingsDataStore.setSyncCompensationEnabled(enabled) }
    }

    fun setSyncCaptureMode(mode: SyncCaptureMode) {
        manualSyncEngine.setCaptureMode(mode)
        viewModelScope.launch { settingsDataStore.setSyncCaptureMode(mode) }
    }

    fun setSyncPreviewWindow(before: Int, after: Int) {
        val b = before.coerceIn(0, 6)
        val a = after.coerceIn(0, 6)
        manualSyncEngine.setPreviewWindow(b, a)
        viewModelScope.launch { settingsDataStore.setSyncPreviewWindow(b, a) }
    }

    fun playWordPreview(lineIdx: Int, wordIdx: Int, loop: Boolean) {
        val (startMs, endMs) = manualSyncEngine.computeWordPreviewWindow(lineIdx, wordIdx)
        audioEngine.playFragment(startMs, endMs, loop)
    }

    fun playLinePreview(lineIdx: Int, loop: Boolean) {
        val line = manualSyncState.value.lines.getOrNull(lineIdx) ?: return
        val start = line.startMs.coerceAtLeast(0L)
        val end = if (line.endMs > start + 100L) line.endMs else start + 2500L
        audioEngine.playFragment(start, end, loop)
    }

    fun stopFragmentPlayback() {
        audioEngine.clearFragmentLoop()
        audioEngine.pause()
    }

    fun clearPcmCache() {
        viewModelScope.launch(Dispatchers.IO) {
            val activePaths = currentPcmFile?.let { setOf(it.absolutePath) } ?: emptySet()
            repository.fileStorage.clearPcmCache(excludePaths = activePaths)
            refreshStorageStats()
            withContext(Dispatchers.Main) {
                showMessage("Caché de audio inactiva liberada")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        audioEngine.release()
    }
}
