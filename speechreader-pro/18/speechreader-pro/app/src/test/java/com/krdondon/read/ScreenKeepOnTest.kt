package com.krdondon.read

import android.content.Context
import android.view.WindowManager
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.krdondon.read.data.db.AppDatabase
import com.krdondon.read.data.model.TxtDocument
import com.krdondon.read.service.PlaybackStatus
import com.krdondon.read.service.TtsStateHolder
import com.krdondon.read.service.TtsUiState
import com.krdondon.read.ui.DocumentViewModel
import com.krdondon.read.util.TtsLogManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ScreenKeepOnTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        TtsLogManager.clearAllLogs(context)
        TtsStateHolder.setKeepScreenOn(true)
        TtsStateHolder.setPlaybackStatus(PlaybackStatus.IDLE)
        TtsStateHolder.setDocumentInfo(0L, "", 0)
        TtsStateHolder.updateState { it.copy(documentId = null) }
    }

    @After
    fun tearDown() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        TtsLogManager.clearAllLogs(context)
        TtsStateHolder.reset()
        TtsStateHolder.setKeepScreenOn(true)
    }

    @Test
    fun `shouldKeepScreenOn returns false on document list even when playing and setting is true`() {
        val state = TtsUiState(
            status = PlaybackStatus.PLAYING,
            documentId = 1L,
            keepScreenOn = true
        )
        assertFalse(shouldKeepScreenOn(isActivityStarted = true, currentScreen = Screen.List, ttsState = state))
    }

    @Test
    fun `shouldKeepScreenOn returns true only when started in Reader playing matching document with setting enabled`() {
        val playingState = TtsUiState(
            status = PlaybackStatus.PLAYING,
            documentId = 42L,
            keepScreenOn = true
        )
        assertTrue(shouldKeepScreenOn(isActivityStarted = true, currentScreen = Screen.Reader(42L), ttsState = playingState))

        // Different document open in Reader
        assertFalse(shouldKeepScreenOn(isActivityStarted = true, currentScreen = Screen.Reader(99L), ttsState = playingState))

        // Paused / Stopped / Idle
        assertFalse(shouldKeepScreenOn(isActivityStarted = true, currentScreen = Screen.Reader(42L), ttsState = playingState.copy(status = PlaybackStatus.PAUSED)))
        assertFalse(shouldKeepScreenOn(isActivityStarted = true, currentScreen = Screen.Reader(42L), ttsState = playingState.copy(status = PlaybackStatus.STOPPED)))
        assertFalse(shouldKeepScreenOn(isActivityStarted = true, currentScreen = Screen.Reader(42L), ttsState = playingState.copy(status = PlaybackStatus.IDLE)))

        // Activity stopped (home / other app / screen locked)
        assertFalse(shouldKeepScreenOn(isActivityStarted = false, currentScreen = Screen.Reader(42L), ttsState = playingState))

        // Setting disabled
        assertFalse(shouldKeepScreenOn(isActivityStarted = true, currentScreen = Screen.Reader(42L), ttsState = playingState.copy(keepScreenOn = false)))
    }

    @Test
    fun `MainActivity keeps screen off on list, applies only while playing in Reader, clears on pause and background, and preserves user setting`() {
        fun hasKeepScreenOnFlag(): Boolean {
            var flagSet = false
            composeRule.runOnUiThread {
                flagSet = (composeRule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
            }
            return flagSet
        }

        val testDoc = TxtDocument(id = 10L, title = "Doc", content = "첫 번째 문장. 두 번째 문장.")
        runBlocking {
            AppDatabase.getInstance(composeRule.activity).txtDocumentDao().insertDocument(testDoc)
        }
        composeRule.waitForIdle()

        // 1. Default on document list: keepScreenOn setting is true, flag is OFF
        assertTrue(TtsStateHolder.uiState.value.keepScreenOn)
        assertFalse(hasKeepScreenOnFlag())

        // Even if TTS plays in background on list screen, flag stays OFF
        composeRule.runOnUiThread {
            TtsStateHolder.setDocumentInfo(10L, "Doc", 2)
            TtsStateHolder.setPlaybackStatus(PlaybackStatus.PLAYING)
        }
        composeRule.waitForIdle()
        assertFalse(hasKeepScreenOnFlag())

        // 2. Navigate to Reader for doc 10 while PLAYING -> flag turns ON
        composeRule.runOnUiThread {
            val viewModel = ViewModelProvider(composeRule.activity)[DocumentViewModel::class.java]
            viewModel.selectDocument(testDoc)
            viewModel.requestOpenDocument(10L)
        }
        composeRule.waitForIdle()
        assertTrue(hasKeepScreenOnFlag())

        // 3. Pause TTS -> flag turns OFF, user setting remains true
        composeRule.runOnUiThread {
            TtsStateHolder.setPlaybackStatus(PlaybackStatus.PAUSED)
        }
        composeRule.waitForIdle()
        assertFalse(hasKeepScreenOnFlag())
        assertTrue(TtsStateHolder.uiState.value.keepScreenOn)

        // 4. Resume TTS -> flag turns ON again
        composeRule.runOnUiThread {
            TtsStateHolder.setPlaybackStatus(PlaybackStatus.PLAYING)
        }
        composeRule.waitForIdle()
        assertTrue(hasKeepScreenOnFlag())

        // 5. Move to Home / lock screen (onStop -> CREATED) -> flag turns OFF, user setting remains true
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertFalse(hasKeepScreenOnFlag())
        assertTrue(TtsStateHolder.uiState.value.keepScreenOn)

        // 6. Return to Reader while still PLAYING -> flag automatically turns ON again
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        composeRule.waitForIdle()
        assertTrue(hasKeepScreenOnFlag())

        // 7. User disables keepScreenOn setting -> flag turns OFF
        composeRule.runOnUiThread {
            TtsStateHolder.setKeepScreenOn(false)
        }
        composeRule.waitForIdle()
        assertFalse(hasKeepScreenOnFlag())

        // 8. User enables keepScreenOn while still playing -> flag turns ON
        composeRule.runOnUiThread {
            TtsStateHolder.setKeepScreenOn(true)
        }
        composeRule.waitForIdle()
        assertTrue(hasKeepScreenOnFlag())

        // 9. Navigate back to DocumentListScreen while TTS is still PLAYING -> flag turns OFF, setting stays true
        composeRule.onNodeWithTag("reader_back_button").performClick()
        composeRule.waitForIdle()
        assertFalse(hasKeepScreenOnFlag())
        assertTrue(TtsStateHolder.uiState.value.keepScreenOn)

        // 10. Return to Reader while PLAYING -> flag turns ON again
        composeRule.runOnUiThread {
            val viewModel = ViewModelProvider(composeRule.activity)[DocumentViewModel::class.java]
            viewModel.requestOpenDocument(10L)
        }
        composeRule.waitForIdle()
        assertTrue(hasKeepScreenOnFlag())

        // 11. Playback completes / stops -> flag turns OFF, user setting remains true
        composeRule.runOnUiThread {
            TtsStateHolder.setPlaybackStatus(PlaybackStatus.STOPPED)
        }
        composeRule.waitForIdle()
        assertFalse(hasKeepScreenOnFlag())
        assertTrue(TtsStateHolder.uiState.value.keepScreenOn)

        val logText = TtsLogManager.getFullLogText()
        assertTrue(logText.contains("[SCREEN_KEEP_ON] event='APPLIED'"))
        assertTrue(logText.contains("[SCREEN_KEEP_ON] event='RELEASED'"))
    }
}
