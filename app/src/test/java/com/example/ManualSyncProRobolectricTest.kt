package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
}
