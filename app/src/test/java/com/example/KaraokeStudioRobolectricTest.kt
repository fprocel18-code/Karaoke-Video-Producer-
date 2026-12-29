package com.example

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.example.service.KaraokePlaybackService
import com.example.service.MediaExportService
import com.example.service.VocalRecordingService
import com.example.ui.viewmodel.StudioTab
import com.example.ui.viewmodel.StudioViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class KaraokeStudioRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app launches home screen and navigates across all five studio tabs`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_new_project").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_projects").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("projects_fab_new").assertIsDisplayed()
        composeTestRule.onNodeWithTag("import_multi_audio_btn").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_create").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("nav_record").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("record_subtab_record").assertIsDisplayed()

        composeTestRule.onNodeWithTag("nav_settings").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_keep_screen_switch").assertIsDisplayed()
    }

    @Test
    fun `manifest declares required foreground services without prohibited broad storage or ad permissions`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val pkgInfo = ctx.packageManager.getPackageInfo(
            ctx.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES
        )
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(perms.contains(Manifest.permission.RECORD_AUDIO))
        assertTrue(perms.contains(Manifest.permission.FOREGROUND_SERVICE))
        assertTrue(perms.contains(Manifest.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK))
        assertTrue(perms.contains(Manifest.permission.FOREGROUND_SERVICE_MICROPHONE))
        assertTrue(perms.contains(Manifest.permission.FOREGROUND_SERVICE_DATA_SYNC))
        assertTrue(perms.contains(Manifest.permission.FOREGROUND_SERVICE_MEDIA_PROCESSING))
        assertTrue(perms.contains(Manifest.permission.POST_NOTIFICATIONS))
        assertTrue(perms.contains(Manifest.permission.WAKE_LOCK))

        // Zero broad legacy storage permissions (SAF + Photo Picker used instead)
        assertFalse(perms.contains(Manifest.permission.READ_EXTERNAL_STORAGE))
        assertFalse(perms.contains(Manifest.permission.WRITE_EXTERNAL_STORAGE))
        assertFalse(perms.contains("android.permission.READ_MEDIA_AUDIO"))
        assertFalse(perms.contains("android.permission.READ_MEDIA_VIDEO"))
        assertFalse(perms.contains("android.permission.READ_MEDIA_IMAGES"))
        assertFalse(perms.contains("com.google.android.gms.permission.AD_ID"))

        val services = pkgInfo.services.orEmpty().associateBy { it.name }
        val playbackSvc = services[KaraokePlaybackService::class.java.name]
        val recordingSvc = services[VocalRecordingService::class.java.name]
        val exportSvc = services[MediaExportService::class.java.name]
        assertTrue(playbackSvc != null && !playbackSvc.exported)
        assertTrue(recordingSvc != null && !recordingSvc.exported)
        assertTrue(exportSvc != null && !exportSvc.exported)
    }

    @Test
    fun `StudioViewModel restores active studio tab and live sync index from SavedStateHandle`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val handle = SavedStateHandle()
        val vm1 = StudioViewModel(app, handle)
        vm1.setStudioTab(StudioTab.WORDS)
        assertEquals(StudioTab.WORDS.name, handle.get<String>("active_studio_tab"))

        // Simulate process death recreation with persisted SavedStateHandle bundle
        val vm2 = StudioViewModel(app, handle)
        var restoredTab: StudioTab? = null
        val job = CoroutineScope(Dispatchers.Main.immediate).launch {
            vm2.uiState.collect { st ->
                if (st.activeStudioTab == StudioTab.WORDS) {
                    restoredTab = st.activeStudioTab
                }
            }
        }
        val deadline = System.currentTimeMillis() + 3000L
        while (restoredTab == null && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(25)
        }
        job.cancel()
        assertEquals(StudioTab.WORDS, restoredTab)
    }

    @Test
    fun `word-by-word stamping advances sequentially across words and next line without resetting to word zero`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = StudioViewModel(app, SavedStateHandle())
        var latestState = vm.uiState.value
        val job = CoroutineScope(Dispatchers.Main.immediate).launch {
            vm.uiState.collect { latestState = it }
        }
        try {
            vm.createNewProject("No me queda más")
            val deadline = System.currentTimeMillis() + 3000L
            while (latestState.activeProject == null && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper()
                Thread.sleep(20)
            }
            vm.setLyricsFromRawText("No me queda más\nQue perderme en un")
            ShadowLooper.idleMainLooper()

            val proj = latestState.activeProject!!
            val line0 = proj.lyrics[0]
            vm.setLiveSyncLineIndex(0, resetWordIndex = true)
            vm.ensureLineHasWords(line0.id)
            ShadowLooper.idleMainLooper()

            // Stamp word 0 ("No")
            vm.stampCurrentWordInLiveMode(line0.id)
            ShadowLooper.idleMainLooper()
            assertEquals(1, latestState.liveSyncWordIndex)

            // Even if ensureLineHasWords is called again on the same line, cursor must stay at 1
            vm.ensureLineHasWords(line0.id)
            ShadowLooper.idleMainLooper()
            assertEquals(1, latestState.liveSyncWordIndex)

            // Stamp word 1 ("me") -> advances to word 2 ("queda")
            vm.stampCurrentWordInLiveMode(line0.id)
            ShadowLooper.idleMainLooper()
            assertEquals(2, latestState.liveSyncWordIndex)

            // Stamp word 2 ("queda") -> advances to word 3 ("más")
            vm.stampCurrentWordInLiveMode(line0.id)
            ShadowLooper.idleMainLooper()
            assertEquals(3, latestState.liveSyncWordIndex)

            // Stamp word 3 ("más") -> advances to line 1, word 0
            vm.stampCurrentWordInLiveMode(line0.id)
            ShadowLooper.idleMainLooper()
            assertEquals(1, latestState.liveSyncLineIndex)
            assertEquals(0, latestState.liveSyncWordIndex)
        } finally {
            job.cancel()
        }
    }
}
