package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ProjectJsonSerializer
import com.example.lyrics.LyricParsers
import com.example.model.KaraokeProject
import com.example.model.LyricDisplayMode
import com.example.model.LyricLine
import com.example.model.SyncEngineState
import com.example.sync.ManualAudioClock
import com.example.sync.ManualSyncEngine
import com.example.sync.WordCursor
import com.example.ui.viewmodel.StudioTab
import com.example.ui.viewmodel.StudioViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Mandatory Cases 11 & 14 + StudioViewModel SavedStateHandle/Compose Manual Sync Pro verification.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp")
class ManualSyncProRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `11 save and reload incomplete synchronization preserves words and progress cleanly`() {
        val clock = ManualAudioClock(60_000L)
        val engine = ManualSyncEngine(clock)
        engine.setResponseDelay(0, enabled = false)
        val lines = (1..2).map { l ->
            val text = (1..3).joinToString(" ") { w -> "L${l}W$w" }
            LyricLine(startMs = 0L, endMs = 0L, text = text, words = LyricParsers.tokenizeUnsyncedWords(text))
        }
        engine.loadProjectLyrics(lines)
        engine.activateManualSyncPro(startPlayback = true)

        clock.seekToMs(1200L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()
        clock.seekToMs(2400L); engine.onSpaceKeyDown(false); engine.onSpaceKeyUp()

        val project = KaraokeProject(
            name = "Prueba Sync Incompleta",
            lyrics = engine.state.value.lines
        )
        val json = ProjectJsonSerializer.projectToExportJson(project)
        val restoredProject = ProjectJsonSerializer.importProjectFromJson(json)!!

        val engine2 = ManualSyncEngine(ManualAudioClock(60_000L))
        engine2.loadProjectLyrics(restoredProject.lyrics)

        val st2 = engine2.state.value
        assertEquals(6, st2.totalWords)
        assertEquals(2, st2.syncedWords)
        assertEquals(WordCursor(0, 2), st2.cursor)
        assertTrue(st2.lines[0].words[0].isSynced)
        assertTrue(st2.lines[0].words[1].isSynced)
        assertFalse(st2.lines[0].words[2].isSynced)
        assertEquals(1200L, st2.lines[0].words[0].startMs)
        assertEquals(2400L, st2.lines[0].words[1].startMs)
        assertTrue(LyricDisplayMode.entries.contains(restoredProject.playerStyle.displayMode))
    }

    @Test
    fun `14 Android Manual Sync Pro touch button activates, stamps words, displays progress and switches presentation modes`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_new_project").performClick()

        // Wait for async Room project creation + navigation to Studio screen
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("studio_tab_sync_pro").fetchSemanticsNodes().isNotEmpty()
        }

        val act = composeTestRule.activity
        composeTestRule.runOnUiThread {
            val vm = androidx.lifecycle.ViewModelProvider(act)[StudioViewModel::class.java]
            vm.setLyricsFromRawText("Hola mundo karaoke\nSegunda linea libre")
            vm.setStudioTab(StudioTab.SYNC_PRO)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("sync_pro_activate_btn").fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("sync_pro_activate_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sync_pro_space_btn").assertIsDisplayed()

        composeTestRule.onNodeWithTag("sync_pro_activate_btn").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("sync_pro_space_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sync_pro_space_btn").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("sync_pro_progress_text").assertTextContains("2/6", substring = true)

        composeTestRule.onNodeWithTag("sync_pro_review_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sync_pro_state_badge").assertTextContains(SyncEngineState.REVIEW.name)

        LyricDisplayMode.entries.forEach { mode ->
            composeTestRule.onNodeWithTag("sync_pro_display_${mode.name.lowercase()}").performClick()
            composeTestRule.waitForIdle()
        }
    }

    @Test
    fun `StudioViewModel persists Manual Sync Pro cursor and incomplete timestamps across SavedStateHandle`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val handle = SavedStateHandle()
        val vm = StudioViewModel(app, handle)

        vm.setStudioTab(StudioTab.SYNC_PRO)
        val lines = listOf(
            LyricLine(startMs = 0L, endMs = 0L, text = "Uno Dos Tres", words = LyricParsers.tokenizeUnsyncedWords("Uno Dos Tres"))
        )
        vm.manualSyncEngine.loadProjectLyrics(lines)
        vm.manualSyncEngine.selectCursor(0, 2)

        assertEquals(StudioTab.SYNC_PRO.name, handle.get<String>("active_studio_tab"))
        assertEquals(0, handle.get<Int>("live_sync_line_idx"))
        assertEquals(2, handle.get<Int>("live_sync_word_idx"))
        assertTrue(vm.manualSyncState.value.lines.first().words.size == 3)
    }

    @Test
    fun `mini player bar shows on syncing tabs and Borrar marcas clears timestamps keeping lyrics`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_new_project").performClick()

        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("studio_tab_words").fetchSemanticsNodes().isNotEmpty()
        }

        val act = composeTestRule.activity
        val vm = androidx.lifecycle.ViewModelProvider(act)[StudioViewModel::class.java]
        composeTestRule.runOnUiThread {
            vm.setLyricsFromRawText("[00:05.00]Primera linea prueba\n[00:10.00]Segunda linea prueba")
        }
        composeTestRule.waitForIdle()

        // Hidden on AUDIO tab
        assertTrue(composeTestRule.onAllNodesWithTag("studio_mini_player_bar").fetchSemanticsNodes().isEmpty())

        // Visible on LYRICS tab
        composeTestRule.runOnUiThread { vm.setStudioTab(StudioTab.LYRICS) }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("studio_mini_player_bar").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("studio_mini_player_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mini_player_play_pause_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mini_player_rewind_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mini_player_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mini_player_forward_btn").assertIsDisplayed()

        // Switch to WORDS tab and clear all timestamps via "Borrar marcas" dialog
        composeTestRule.runOnUiThread { vm.setStudioTab(StudioTab.WORDS) }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("words_reset_all_timestamps_btn").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("words_reset_all_timestamps_btn").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("confirm_reset_all_timestamps_btn").performClick()
        composeTestRule.waitForIdle()

        val clearedLines = vm.manualSyncState.value.lines
        assertEquals(2, clearedLines.size)
        assertEquals("Primera linea prueba", clearedLines[0].text)
        assertEquals("Segunda linea prueba", clearedLines[1].text)
        assertTrue(clearedLines.all { it.startMs == 0L && it.endMs == 0L })
        assertTrue(clearedLines.flatMap { it.words }.all { !it.isSynced && it.startMs == 0L && it.endMs == 0L })
        assertEquals(WordCursor(0, 0), vm.manualSyncState.value.cursor)
    }

    @Test
    fun `split MARCAR and FIN MARCA buttons and JSON round-trip preserve endLocked and intro settings`() {
        val original = KaraokeProject(
            name = "Noche Estelar",
            artist = "Duo Azul",
            lyrics = listOf(
                LyricLine(
                    startMs = 10_000L,
                    endMs = 12_500L,
                    text = "Canta fuerte",
                    words = listOf(
                        com.example.model.LyricWord(text = "Canta", startMs = 10_000L, endMs = 11_000L, isSynced = true, endLocked = false),
                        com.example.model.LyricWord(text = "fuerte", startMs = 11_000L, endMs = 12_500L, isSynced = true, endLocked = true)
                    )
                )
            ),
            videoConfig = com.example.model.VideoComposerConfig(
                introTimingMode = com.example.model.IntroTimingMode.BEFORE_FIRST_LYRIC,
                introLeadBeforeLyricsMs = 5_000L
            )
        )
        val json = ProjectJsonSerializer.projectToExportJson(original)
        val restored = ProjectJsonSerializer.importProjectFromJson(json)!!
        assertTrue(restored.lyrics[0].words[1].endLocked)
        assertFalse(restored.lyrics[0].words[0].endLocked)
        assertEquals(com.example.model.IntroTimingMode.BEFORE_FIRST_LYRIC, restored.videoConfig.introTimingMode)
        assertEquals(5_000L, restored.videoConfig.introLeadBeforeLyricsMs)

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_new_project").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("studio_tab_sync_pro").fetchSemanticsNodes().isNotEmpty()
        }

        val act = composeTestRule.activity
        val vm = androidx.lifecycle.ViewModelProvider(act)[StudioViewModel::class.java]
        composeTestRule.runOnUiThread {
            vm.setLyricsFromRawText("Uno dos\nTres cuatro")
            vm.setStudioTab(StudioTab.SYNC_PRO)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("sync_pro_end_mark_btn").fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("sync_pro_space_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sync_pro_end_mark_btn").assertIsDisplayed()

        composeTestRule.onNodeWithTag("sync_pro_space_btn").performClick()
        composeTestRule.waitForIdle()
        assertEquals(WordCursor(0, 1), vm.manualSyncState.value.cursor)

        composeTestRule.onNodeWithTag("sync_pro_end_mark_btn").performClick()
        composeTestRule.waitForIdle()
        assertTrue(vm.manualSyncState.value.lines[0].words[0].endLocked)
        assertEquals(WordCursor(0, 1), vm.manualSyncState.value.cursor)

        // Verify Video tab exposes title, artist and intro timing controls
        composeTestRule.runOnUiThread { vm.setStudioTab(StudioTab.VIDEO) }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("video_title_input").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("video_title_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_artist_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_save_title_artist_btn").assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_composer_list").performScrollToIndex(1)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("video_intro_lead_4s").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("video_intro_lead_5s").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertEquals(5_000L, vm.uiState.value.activeProject?.videoConfig?.introLeadBeforeLyricsMs)
    }

    @Test
    fun `streamlined studio has 6 tabs, search sheet in Letra, collapsible Sync Pro tools, fine-tune Palabras and MP4 priority export`() {
        assertEquals(6, StudioTab.entries.size)
        assertFalse(StudioTab.entries.any { it.name == "SEARCH" })

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_new_project").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("studio_tab_sync_pro").fetchSemanticsNodes().isNotEmpty()
        }

        // No top-level Search tab
        assertTrue(composeTestRule.onAllNodesWithTag("studio_tab_search").fetchSemanticsNodes().isEmpty())

        val act = composeTestRule.activity
        val vm = androidx.lifecycle.ViewModelProvider(act)[StudioViewModel::class.java]
        composeTestRule.runOnUiThread {
            vm.setLyricsFromRawText("[00:05.00]Hola karaoke mundo")
            vm.setStudioTab(StudioTab.LYRICS)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("lyrics_search_online_btn").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("lyrics_search_online_btn").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("lyrics_search_sheet").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("lyrics_search_sheet_close_btn").performClick()
        composeTestRule.waitForIdle()

        // Sync Pro tools accordion starts collapsed and expands on tap
        composeTestRule.runOnUiThread { vm.setStudioTab(StudioTab.SYNC_PRO) }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("sync_pro_tools_accordion_btn").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(composeTestRule.onAllNodesWithTag("sync_pro_undo_btn").fetchSemanticsNodes().isEmpty())
        composeTestRule.onNodeWithTag("sync_pro_tools_accordion_btn").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("sync_pro_undo_btn").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("sync_pro_undo_btn").assertIsDisplayed()

        // Palabras tab has no real-time stamp button, only precision tuning controls
        composeTestRule.runOnUiThread {
            vm.autoDistributeAllWords()
            vm.setStudioTab(StudioTab.WORDS)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("word_nudge_plus_0").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(composeTestRule.onAllNodesWithTag("stamp_word_live_btn").fetchSemanticsNodes().isEmpty())
        val initialStart = vm.uiState.value.activeProject?.lyrics?.first()?.words?.first()?.startMs ?: 0L
        composeTestRule.onNodeWithTag("word_nudge_plus_0").performClick()
        composeTestRule.waitForIdle()
        val updatedStart = vm.uiState.value.activeProject?.lyrics?.first()?.words?.first()?.startMs ?: 0L
        assertEquals(initialStart + 50L, updatedStart)

        // Export tab shows MP4 priority card if MP4 is available on the device/runtime
        composeTestRule.runOnUiThread { vm.setStudioTab(StudioTab.EXPORT) }
        composeTestRule.waitForIdle()
        if (vm.uiState.value.availableExportFormats.contains(com.example.model.ExportFormat.MP4_VIDEO)) {
            composeTestRule.onNodeWithTag("export_mp4_priority_card").assertIsDisplayed()
            composeTestRule.onNodeWithTag("export_save_mp4_video").assertIsDisplayed()
        }
    }

    @Test
    fun `Letra and Sync Pro show visible add-below and delete buttons on each line card`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("home_new_project").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("studio_tab_sync_pro").fetchSemanticsNodes().isNotEmpty()
        }

        val act = composeTestRule.activity
        val vm = androidx.lifecycle.ViewModelProvider(act)[StudioViewModel::class.java]
        composeTestRule.runOnUiThread {
            vm.setLyricsFromRawText("[00:10.00]Primera linea\n[00:15.00]Tercera linea")
            vm.setStudioTab(StudioTab.LYRICS)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("lyrics_delete_line_btn_0").fetchSemanticsNodes().isNotEmpty()
        }

        // Letra: both buttons visible and functional
        composeTestRule.onNodeWithTag("lyrics_add_below_btn_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("lyrics_delete_line_btn_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("lyrics_add_below_btn_0").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("add_line_below_input").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("add_line_below_input").performTextInput("Segunda linea")
        composeTestRule.onNodeWithTag("confirm_add_line_below_btn").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.activeProject?.lyrics?.size == 3
        }

        val afterLyricsInsert = vm.uiState.value.activeProject?.lyrics.orEmpty()
        assertEquals(3, afterLyricsInsert.size)
        assertEquals("Segunda linea", afterLyricsInsert[1].text)

        composeTestRule.onNodeWithTag("lyrics_delete_line_btn_1").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.activeProject?.lyrics?.size == 2
        }
        assertEquals(2, vm.uiState.value.activeProject?.lyrics?.size)

        // Sync Pro: both buttons visible and functional
        composeTestRule.runOnUiThread { vm.setStudioTab(StudioTab.SYNC_PRO) }
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("sync_pro_delete_line_btn_0").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("sync_pro_add_below_btn_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("sync_pro_delete_line_btn_0").assertIsDisplayed()

        composeTestRule.onNodeWithTag("sync_pro_add_below_btn_0").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("add_line_below_input").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("add_line_below_input").performTextInput("Linea extra sync")
        composeTestRule.onNodeWithTag("confirm_add_line_below_btn").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            vm.manualSyncState.value.lines.size == 3
        }

        val afterSyncInsert = vm.manualSyncState.value.lines
        assertEquals(3, afterSyncInsert.size)
        assertEquals("Linea extra sync", afterSyncInsert[1].text)
        assertEquals(3, afterSyncInsert[1].words.size)

        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("add_line_below_input").fetchSemanticsNodes().isEmpty()
        }
        composeTestRule.onNodeWithTag("sync_pro_portrait_list").performScrollToIndex(3)
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            composeTestRule.onAllNodesWithTag("sync_pro_delete_line_btn_1").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithTag("sync_pro_delete_line_btn_1").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000L) {
            ShadowLooper.idleMainLooper()
            vm.manualSyncState.value.lines.size == 2
        }
        assertEquals(2, vm.manualSyncState.value.lines.size)
        assertEquals("Primera linea", vm.manualSyncState.value.lines[0].text)
        assertEquals("Tercera linea", vm.manualSyncState.value.lines[1].text)
    }
}
