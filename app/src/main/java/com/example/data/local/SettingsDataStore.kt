package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.SyncCaptureMode
import com.example.model.VideoResolutionPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "karaoke_studio_settings")

data class StudioSettings(
    val offlineOnlyMode: Boolean = false,
    val micLatencyCalibrationMs: Int = 65,
    val defaultResolution: VideoResolutionPreset = VideoResolutionPreset.HD_720,
    val keepScreenOn: Boolean = true,
    val countInSeconds: Int = 3,
    val syncResponseDelayMs: Int = 150,
    val syncCompensationEnabled: Boolean = true,
    val syncCaptureMode: SyncCaptureMode = SyncCaptureMode.CLASSIC,
    val syncPreviewWordsBefore: Int = 2,
    val syncPreviewWordsAfter: Int = 1
)

class SettingsDataStore(private val context: Context) {

    private object Keys {
        val OFFLINE_ONLY = booleanPreferencesKey("offline_only")
        val MIC_LATENCY_MS = intPreferencesKey("mic_latency_ms")
        val DEFAULT_RES = stringPreferencesKey("default_resolution")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val COUNT_IN_SEC = intPreferencesKey("count_in_sec")
        val SYNC_RESPONSE_DELAY_MS = intPreferencesKey("sync_response_delay_ms")
        val SYNC_COMPENSATION_ENABLED = booleanPreferencesKey("sync_compensation_enabled")
        val SYNC_CAPTURE_MODE = stringPreferencesKey("sync_capture_mode")
        val SYNC_PREVIEW_BEFORE = intPreferencesKey("sync_preview_before")
        val SYNC_PREVIEW_AFTER = intPreferencesKey("sync_preview_after")
    }

    val settingsFlow: Flow<StudioSettings> = context.dataStore.data.map { prefs ->
        val resName = prefs[Keys.DEFAULT_RES] ?: VideoResolutionPreset.HD_720.name
        val modeName = prefs[Keys.SYNC_CAPTURE_MODE] ?: SyncCaptureMode.CLASSIC.name
        StudioSettings(
            offlineOnlyMode = prefs[Keys.OFFLINE_ONLY] ?: false,
            micLatencyCalibrationMs = prefs[Keys.MIC_LATENCY_MS] ?: 65,
            defaultResolution = runCatching { VideoResolutionPreset.valueOf(resName) }
                .getOrDefault(VideoResolutionPreset.HD_720),
            keepScreenOn = prefs[Keys.KEEP_SCREEN_ON] ?: true,
            countInSeconds = prefs[Keys.COUNT_IN_SEC] ?: 3,
            syncResponseDelayMs = (prefs[Keys.SYNC_RESPONSE_DELAY_MS] ?: 150).coerceIn(0, 600),
            syncCompensationEnabled = prefs[Keys.SYNC_COMPENSATION_ENABLED] ?: true,
            syncCaptureMode = runCatching { SyncCaptureMode.valueOf(modeName) }
                .getOrDefault(SyncCaptureMode.CLASSIC),
            syncPreviewWordsBefore = (prefs[Keys.SYNC_PREVIEW_BEFORE] ?: 2).coerceIn(0, 6),
            syncPreviewWordsAfter = (prefs[Keys.SYNC_PREVIEW_AFTER] ?: 1).coerceIn(0, 6)
        )
    }

    suspend fun setOfflineOnlyMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.OFFLINE_ONLY] = enabled }
    }

    suspend fun setMicLatencyCalibrationMs(ms: Int) {
        context.dataStore.edit { it[Keys.MIC_LATENCY_MS] = ms.coerceIn(0, 400) }
    }

    suspend fun setDefaultResolution(res: VideoResolutionPreset) {
        context.dataStore.edit { it[Keys.DEFAULT_RES] = res.name }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.dataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    suspend fun setCountInSeconds(seconds: Int) {
        context.dataStore.edit { it[Keys.COUNT_IN_SEC] = seconds.coerceIn(0, 5) }
    }

    suspend fun setSyncResponseDelayMs(ms: Int) {
        context.dataStore.edit { it[Keys.SYNC_RESPONSE_DELAY_MS] = ms.coerceIn(0, 600) }
    }

    suspend fun setSyncCompensationEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.SYNC_COMPENSATION_ENABLED] = enabled }
    }

    suspend fun setSyncCaptureMode(mode: SyncCaptureMode) {
        context.dataStore.edit { it[Keys.SYNC_CAPTURE_MODE] = mode.name }
    }

    suspend fun setSyncPreviewWindow(wordsBefore: Int, wordsAfter: Int) {
        context.dataStore.edit {
            it[Keys.SYNC_PREVIEW_BEFORE] = wordsBefore.coerceIn(0, 6)
            it[Keys.SYNC_PREVIEW_AFTER] = wordsAfter.coerceIn(0, 6)
        }
    }
}
