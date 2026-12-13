package com.krdondon.read.service

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import com.krdondon.read.data.db.AppDatabase
import com.krdondon.read.data.model.TxtDocument
import com.krdondon.read.util.TtsLogManager
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowTextToSpeech
import java.util.Locale
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TtsPlaybackServiceTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TtsLogManager.clearAllLogs(context)
        TtsContentHolder.activeContent = ""
        TtsStateHolder.reset()
        ShadowTextToSpeech.addLanguageAvailability(Locale.KOREA)
        TtsPlaybackService.wakeLockConfigOverride = 1_000L to 400L
        TtsPlaybackService.ttsInstanceProviderForTest = { ctx, listener, _ ->
            object : TextToSpeech(ctx, listener) {
                override fun setLanguage(loc: Locale?): Int = TextToSpeech.LANG_COUNTRY_AVAILABLE
                override fun speak(
                    text: CharSequence?,
                    queueMode: Int,
                    params: Bundle?,
                    utteranceId: String?
                ): Int = TextToSpeech.SUCCESS

                override fun stop(): Int = TextToSpeech.SUCCESS
                override fun shutdown() {}
            }
        }
    }

    @After
    fun tearDown() {
        TtsPlaybackService.wakeLockConfigOverride = null
        TtsPlaybackService.ttsInstanceProviderForTest = null
        TtsContentHolder.activeContent = ""
        ShadowTextToSpeech.reset()
        ShadowPowerManager.reset()
        TtsLogManager.clearAllLogs(context)
        TtsStateHolder.reset()
    }

    @Test
    fun `wakeLock is acquired on valid playback, renewed past timeout, maintained during loop, and released on pause resume complete`() {
        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        val service = controller.get()

        // 1. Start playback with valid multi-sentence content
        TtsContentHolder.activeContent = "첫 번째 문장입니다. 두 번째 문장입니다."
        val startIntent = Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_START_OR_PLAY
            putExtra(TtsPlaybackService.EXTRA_DOC_ID, 1L)
            putExtra(TtsPlaybackService.EXTRA_DOC_TITLE, "테스트 문서")
            putExtra(TtsPlaybackService.EXTRA_START_INDEX, 0)
        }
        service.onStartCommand(startIntent, 0, 1)
        ShadowLooper.idleMainLooper()

        assertTrue(service.isWakeLockHeld())
        assertTrue(service.hasActiveWakeLockRenewalJob())

        // 2. Complete TTS init
        service.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()
        assertNotNull(service.utteranceProgressListenerForTest)
        assertTrue(service.isWakeLockHeld())
        assertEquals(PlaybackStatus.PLAYING, TtsStateHolder.uiState.value.status)

        // 3. Advance time beyond initial 1000ms WakeLock timeout (3 x 450ms = 1350ms) -> renewal keeps WakeLock alive
        repeat(3) {
            ShadowLooper.idleMainLooper(450, TimeUnit.MILLISECONDS)
            assertTrue("WakeLock should remain held after renewal #$it", service.isWakeLockHeld())
        }
        assertTrue(TtsLogManager.getFullLogText().contains("event='RENEWED'"))

        // 4. Individual sentence onDone -> moves to sentence 2, WakeLock stays held
        val listener = service.utteranceProgressListenerForTest!!
        val firstUtterance = service.getActiveUtteranceIdForTest()
        listener.onDone(firstUtterance)
        ShadowLooper.idleMainLooper()
        assertEquals(1, TtsStateHolder.uiState.value.currentSentenceIndex)
        assertTrue(service.isWakeLockHeld())

        // 5. Last sentence onDone with loop enabled -> loops back to index 0, WakeLock stays held
        val secondUtterance = service.getActiveUtteranceIdForTest()
        listener.onDone(secondUtterance)
        ShadowLooper.idleMainLooper()
        assertEquals(0, TtsStateHolder.uiState.value.currentSentenceIndex)
        assertEquals(PlaybackStatus.PLAYING, TtsStateHolder.uiState.value.status)
        assertTrue(service.isWakeLockHeld())

        // 6. Pause -> WakeLock released
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_PAUSE
        }, 0, 2)
        ShadowLooper.idleMainLooper()
        assertFalse(service.isWakeLockHeld())
        assertFalse(service.hasActiveWakeLockRenewalJob())
        assertEquals(PlaybackStatus.PAUSED, TtsStateHolder.uiState.value.status)

        // 7. Resume -> WakeLock reacquired
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_RESUME
        }, 0, 3)
        ShadowLooper.idleMainLooper()
        assertTrue(service.isWakeLockHeld())
        assertTrue(service.hasActiveWakeLockRenewalJob())
        assertEquals(PlaybackStatus.PLAYING, TtsStateHolder.uiState.value.status)

        // 8. Disable loop and finish remaining sentences -> completion releases WakeLock
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_SET_LOOP
            putExtra(TtsPlaybackService.EXTRA_LOOP, false)
        }, 0, 4)
        ShadowLooper.idleMainLooper()

        listener.onDone(service.getActiveUtteranceIdForTest())
        ShadowLooper.idleMainLooper()
        assertEquals(1, TtsStateHolder.uiState.value.currentSentenceIndex)
        assertTrue(service.isWakeLockHeld())

        listener.onDone(service.getActiveUtteranceIdForTest())
        ShadowLooper.idleMainLooper()
        assertFalse(service.isWakeLockHeld())
        assertFalse(service.hasActiveWakeLockRenewalJob())
        assertEquals(PlaybackStatus.STOPPED, TtsStateHolder.uiState.value.status)

        val logs = TtsLogManager.getFullLogText()
        assertTrue(logs.contains("reason='USER_PAUSED'"))
        assertTrue(logs.contains("reason='PLAYBACK_COMPLETED'"))
        assertTrue(logs.contains("event='LOOP_RESTARTED'"))

        controller.destroy()
    }

    @Test
    fun `empty or divider-only document does not leak WakeLock`() {
        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        val service = controller.get()

        // Empty content + invalid docId
        TtsContentHolder.activeContent = ""
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_START_OR_PLAY
            putExtra(TtsPlaybackService.EXTRA_DOC_ID, -1L)
        }, 0, 1)
        ShadowLooper.idleMainLooper()
        assertFalse(service.isWakeLockHeld())
        assertEquals(PlaybackStatus.STOPPED, TtsStateHolder.uiState.value.status)

        // Divider-only document
        TtsContentHolder.activeContent = "----------\n=========="
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_START_OR_PLAY
            putExtra(TtsPlaybackService.EXTRA_DOC_ID, 2L)
            putExtra(TtsPlaybackService.EXTRA_DOC_TITLE, "구분선 문서")
        }, 0, 2)
        ShadowLooper.idleMainLooper()
        assertFalse(service.isWakeLockHeld())
        assertEquals(PlaybackStatus.STOPPED, TtsStateHolder.uiState.value.status)

        controller.destroy()
    }

    @Test
    fun `unrecoverable engine init failure after fallback releases WakeLock`() {
        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        val service = controller.get()

        TtsContentHolder.activeContent = "정상 텍스트 문장입니다."
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_START_OR_PLAY
            putExtra(TtsPlaybackService.EXTRA_DOC_ID, 3L)
            putExtra(TtsPlaybackService.EXTRA_DOC_TITLE, "오류 테스트")
        }, 0, 1)
        ShadowLooper.idleMainLooper()
        assertTrue(service.isWakeLockHeld())

        // First init fails -> triggers fallback
        service.onInit(TextToSpeech.ERROR)
        ShadowLooper.idleMainLooper()
        assertTrue(service.isWakeLockHeld())

        // Fallback init also fails -> unrecoverable error releases WakeLock
        service.onInit(TextToSpeech.ERROR)
        ShadowLooper.idleMainLooper()
        assertFalse(service.isWakeLockHeld())
        assertFalse(service.hasActiveWakeLockRenewalJob())
        assertEquals(PlaybackStatus.STOPPED, TtsStateHolder.uiState.value.status)
        assertTrue(TtsLogManager.getFullLogText().contains("reason='ENGINE_INIT_FAILED_AFTER_FALLBACK'"))

        controller.destroy()
    }

    @Test
    fun `consecutive utterance errors abort playback and release WakeLock`() {
        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        val service = controller.get()

        TtsContentHolder.activeContent = "일번. 이번. 삼번. 사번. 오번. 육번."
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_START_OR_PLAY
            putExtra(TtsPlaybackService.EXTRA_DOC_ID, 4L)
            putExtra(TtsPlaybackService.EXTRA_DOC_TITLE, "연속 오류 테스트")
        }, 0, 1)
        ShadowLooper.idleMainLooper()
        service.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()

        val listener = service.utteranceProgressListenerForTest!!
        repeat(5) {
            listener.onError(service.getActiveUtteranceIdForTest(), TextToSpeech.ERROR)
            ShadowLooper.idleMainLooper()
        }

        assertFalse(service.isWakeLockHeld())
        assertFalse(service.hasActiveWakeLockRenewalJob())
        assertEquals(PlaybackStatus.STOPPED, TtsStateHolder.uiState.value.status)
        assertTrue(TtsLogManager.getFullLogText().contains("reason='CONSECUTIVE_UTTERANCE_ERRORS'"))

        controller.destroy()
    }

    @Test
    fun `rapid play pause stop cycles and service destroy never leak WakeLock`() {
        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        val service = controller.get()
        service.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()

        TtsContentHolder.activeContent = "첫 문장입니다. 두 번째 문장입니다. 세 번째 문장입니다."

        repeat(5) { idx ->
            service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
                action = TtsPlaybackService.ACTION_START_OR_PLAY
                putExtra(TtsPlaybackService.EXTRA_DOC_ID, 10L)
                putExtra(TtsPlaybackService.EXTRA_DOC_TITLE, "반복 테스트")
            }, 0, idx * 3 + 1)

            service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
                action = TtsPlaybackService.ACTION_PAUSE
            }, 0, idx * 3 + 2)

            service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
                action = TtsPlaybackService.ACTION_RESUME
            }, 0, idx * 3 + 3)
        }
        ShadowLooper.idleMainLooper()
        assertTrue(service.isWakeLockHeld())

        // Destroy while playing must release WakeLock cleanly
        controller.destroy()
        assertFalse(service.isWakeLockHeld())
        assertFalse(service.hasActiveWakeLockRenewalJob())
        assertTrue(TtsLogManager.getFullLogText().contains("reason='SERVICE_ON_DESTROY'"))

        // Advance time after destroy to ensure cancelled renewal job never reacquires WakeLock
        ShadowLooper.idleMainLooper(1_000, TimeUnit.MILLISECONDS)
        assertFalse(service.isWakeLockHeld())
        assertFalse(service.hasActiveWakeLockRenewalJob())
    }

    @Test
    fun `cancelling during async DB load prevents stale playback and WakeLock acquisition`() {
        val doc = TxtDocument(id = 55L, title = "비동기 로드 문서", content = "첫 번째 문장입니다.")
        runBlocking {
            AppDatabase.getInstance(context).txtDocumentDao().insertDocument(doc)
        }

        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        val service = controller.get()
        service.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()

        // Blank activeContent triggers async DB load (pendingLoadJob)
        TtsContentHolder.activeContent = ""
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_START_OR_PLAY
            putExtra(TtsPlaybackService.EXTRA_DOC_ID, 55L)
            putExtra(TtsPlaybackService.EXTRA_DOC_TITLE, "비동기 로드 문서")
        }, 0, 1)

        // Immediately stop before IO coroutine finishes
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_STOP
        }, 0, 2)

        // Allow IO/Main tasks to settle
        Thread.sleep(100)
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)

        assertFalse(service.isWakeLockHeld())
        assertFalse(service.hasActiveWakeLockRenewalJob())
        assertEquals(PlaybackStatus.STOPPED, TtsStateHolder.uiState.value.status)

        controller.destroy()
    }

    @Test
    fun `cancelling during divider skip or engine switch prevents delayed playback and WakeLock reacquire`() {
        val controller = Robolectric.buildService(TtsPlaybackService::class.java).create()
        val service = controller.get()
        service.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()

        // 1. Start on divider sentence -> schedules 120ms dividerSkipJob
        TtsContentHolder.activeContent = "----------\n본문 문장입니다."
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_START_OR_PLAY
            putExtra(TtsPlaybackService.EXTRA_DOC_ID, 66L)
            putExtra(TtsPlaybackService.EXTRA_DOC_TITLE, "구분선 취소 테스트")
        }, 0, 1)
        ShadowLooper.idleMainLooper()
        assertTrue(service.isWakeLockHeld())

        // Pause before 120ms delay completes
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_PAUSE
        }, 0, 2)
        ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)

        assertFalse(service.isWakeLockHeld())
        assertEquals(PlaybackStatus.PAUSED, TtsStateHolder.uiState.value.status)
        assertEquals(0, TtsStateHolder.uiState.value.currentSentenceIndex)

        // 2. Engine switch while paused/cancelled -> delayed onInit callback must NOT resume or acquire WakeLock
        service.onStartCommand(Intent(context, TtsPlaybackService::class.java).apply {
            action = TtsPlaybackService.ACTION_SET_ENGINE
            putExtra(TtsPlaybackService.EXTRA_ENGINE, TtsEngineType.GOOGLE.name)
        }, 0, 3)
        service.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()

        assertFalse(service.isWakeLockHeld())
        assertEquals(PlaybackStatus.PAUSED, TtsStateHolder.uiState.value.status)

        // 3. Delayed onInit after destroy must be ignored safely
        controller.destroy()
        service.onInit(TextToSpeech.SUCCESS)
        ShadowLooper.idleMainLooper()
        assertFalse(service.isWakeLockHeld())
        assertFalse(TtsPlaybackService.isRunning)
    }
}
