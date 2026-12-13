package com.krdondon.read.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import com.krdondon.read.MainActivity
import com.krdondon.read.R
import com.krdondon.read.data.db.AppDatabase
import com.krdondon.read.data.repository.DocumentRepository
import com.krdondon.read.util.SentenceChunk
import com.krdondon.read.util.SentenceParser
import com.krdondon.read.util.SpeechSanitizer
import com.krdondon.read.util.TtsLogManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 인메모리 텍스트 홀더:
 * 안드로이드 시스템의 Binder IPC 트랜잭션 버퍼 한계(512KB)로 인해
 * 수십만 자(예: 26만 자 이상, 500KB+)의 대용량 텍스트를 Intent extra에 실어 넘기면
 * TransactionTooLargeException이 발생하여 재생이 시작되지 않는 문제를 원천 방지합니다.
 */
object TtsContentHolder {
    @Volatile
    var activeContent: String = ""
}

class TtsPlaybackService : Service(), TextToSpeech.OnInitListener {

    private var textToSpeech: TextToSpeech? = null
    private var isTtsInitialized = false
    private var pendingPlayOnInitialized = false

    private val serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var repository: DocumentRepository

    private var currentDocId: Long = -1L
    private var docTitle: String = ""
    private var sentences: List<SentenceChunk> = emptyList()
    private var currentSentenceIndex: Int = 0
    private var isPlaying: Boolean = false
    private var isPaused: Boolean = false

    private var wakeLockManager: TtsWakeLockManager? = null
    private var isLoopEnabled: Boolean = true
    private var currentEngineType: TtsEngineType = TtsEngineType.SYSTEM
    private var hasAttemptedFallback: Boolean = false
    private var consecutiveErrors: Int = 0
    private var reinitAttemptsAfterFallback: Int = 0
    private var dividerSkipJob: Job? = null
    private var pendingLoadJob: Job? = null
    private var playbackRequestGeneration: Long = 0L
    private var utteranceSequence: Long = 0L
    private var activeUtteranceId: String? = null
    private var sentencesSinceLastSnapshot: Int = 0

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        @VisibleForTesting
        internal var wakeLockConfigOverride: Pair<Long, Long>? = null

        @VisibleForTesting
        internal var ttsInstanceProviderForTest: ((Context, TextToSpeech.OnInitListener, String?) -> TextToSpeech)? = null

        private const val MAX_CONSECUTIVE_ERRORS = 5
        private const val SNAPSHOT_INTERVAL_SENTENCES = 10

        const val CHANNEL_ID = "tts_playback_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_START_OR_PLAY = "com.krdondon.read.action.START_OR_PLAY"
        const val ACTION_PAUSE = "com.krdondon.read.action.PAUSE"
        const val ACTION_RESUME = "com.krdondon.read.action.RESUME"
        const val ACTION_STOP = "com.krdondon.read.action.STOP"
        const val ACTION_SEEK_TO = "com.krdondon.read.action.SEEK_TO"
        const val ACTION_SET_RATE = "com.krdondon.read.action.SET_RATE"
        const val ACTION_SET_PITCH = "com.krdondon.read.action.SET_PITCH"
        const val ACTION_SET_LOOP = "com.krdondon.read.action.SET_LOOP"
        const val ACTION_SET_ENGINE = "com.krdondon.read.action.SET_ENGINE"

        const val EXTRA_DOC_ID = "extra_doc_id"
        const val EXTRA_DOC_TITLE = "extra_doc_title"
        const val EXTRA_DOC_CONTENT = "extra_doc_content"
        const val EXTRA_START_INDEX = "extra_start_index"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_RATE = "extra_rate"
        const val EXTRA_PITCH = "extra_pitch"
        const val EXTRA_LOOP = "extra_loop"
        const val EXTRA_ENGINE = "extra_engine"

        fun startOrPlay(
            context: Context,
            docId: Long,
            title: String,
            content: String,
            startIndex: Int = 0
        ) {
            // Save content into in-memory holder so Intent never exceeds Android's 512KB Binder transaction limit!
            TtsContentHolder.activeContent = content

            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_START_OR_PLAY
                putExtra(EXTRA_DOC_ID, docId)
                putExtra(EXTRA_DOC_TITLE, title)
                putExtra(EXTRA_START_INDEX, startIndex)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun pause(context: Context) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun resume(context: Context) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_RESUME
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun seekTo(context: Context, index: Int) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_SEEK_TO
                putExtra(EXTRA_INDEX, index)
            }
            context.startService(intent)
        }

        fun setRate(context: Context, rate: Float) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_SET_RATE
                putExtra(EXTRA_RATE, rate)
            }
            context.startService(intent)
        }

        fun setPitch(context: Context, pitch: Float) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_SET_PITCH
                putExtra(EXTRA_PITCH, pitch)
            }
            context.startService(intent)
        }

        fun setLoop(context: Context, enabled: Boolean) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_SET_LOOP
                putExtra(EXTRA_LOOP, enabled)
            }
            context.startService(intent)
        }

        fun setEngine(context: Context, engineType: TtsEngineType) {
            val intent = Intent(context, TtsPlaybackService::class.java).apply {
                action = ACTION_SET_ENGINE
                putExtra(EXTRA_ENGINE, engineType.name)
            }
            context.startService(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        TtsLogManager.log("SERVICE_LIFECYCLE", "event='SERVICE_ON_CREATE'")
        val dao = AppDatabase.getInstance(this).txtDocumentDao()
        repository = DocumentRepository(dao)

        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val partialWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TxtReader:TtsWakeLock")
        val config = wakeLockConfigOverride
        wakeLockManager = if (config != null) {
            TtsWakeLockManager(
                wakeLock = partialWakeLock,
                scope = serviceScope,
                isPlaybackActive = { isRunning && isPlaying && !isPaused && sentences.isNotEmpty() },
                timeoutMs = config.first,
                renewalIntervalMs = config.second
            )
        } else {
            TtsWakeLockManager(
                wakeLock = partialWakeLock,
                scope = serviceScope,
                isPlaybackActive = { isRunning && isPlaying && !isPaused && sentences.isNotEmpty() }
            )
        }

        createNotificationChannel()
        currentEngineType = TtsStateHolder.uiState.value.engineType
        initializeTts(currentEngineType)
    }

    private fun resolveTargetEnginePackage(engineType: TtsEngineType): String? {
        return when (engineType) {
            TtsEngineType.GOOGLE -> {
                "com.google.android.tts"
            }
            TtsEngineType.SYSTEM -> {
                val isSamsungDevice = Build.MANUFACTURER.contains("samsung", ignoreCase = true)
                val hasSamsungTts = TtsLogManager.isPackageInstalled(this, "com.samsung.SMT")
                TtsLogManager.log("ENGINE_RESOLVE", "isSamsungDevice=$isSamsungDevice, hasSamsungTts=$hasSamsungTts")
                if (hasSamsungTts) {
                    "com.samsung.SMT"
                } else {
                    null
                }
            }
        }
    }

    /**
     * TTS instance initialization with bidirectional auto-fallback
     */
    private fun initializeTts(engineType: TtsEngineType, isFallback: Boolean = false) {
        if (!isFallback) {
            hasAttemptedFallback = false
        }
        isTtsInitialized = false
        val pkg = resolveTargetEnginePackage(engineType)
        TtsLogManager.log("ENGINE_INIT", "event='REQUEST_INIT', targetEngine='${engineType.name}', resolvedPackage='${pkg ?: "DEFAULT_SYSTEM"}', isFallback=$isFallback")

        try {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        } catch (e: Exception) {
            TtsLogManager.logError("ENGINE_INIT", "event='SHUTDOWN_EXCEPTION', targetEngine='${engineType.name}'", e)
        }

        textToSpeech = try {
            val testProvider = ttsInstanceProviderForTest
            if (testProvider != null) {
                testProvider(this, this, pkg)
            } else if (pkg != null) {
                TtsLogManager.log("ENGINE_INIT", "event='CREATE_TTS_EXPLICIT_PACKAGE', pkg='$pkg'")
                TextToSpeech(this, this, pkg)
            } else {
                TtsLogManager.log("ENGINE_INIT", "event='CREATE_TTS_DEFAULT_SYSTEM_ENGINE'")
                TextToSpeech(this, this)
            }
        } catch (e: Exception) {
            TtsLogManager.logError("ENGINE_INIT", "event='CREATE_TTS_FAILED_FALLBACK_TO_DEFAULT'", e)
            try {
                TextToSpeech(this, this)
            } catch (fallbackEx: Exception) {
                TtsLogManager.logError("ENGINE_INIT", "event='CREATE_TTS_DEFAULT_ALSO_FAILED'", fallbackEx)
                null
            }
        }

        if (textToSpeech == null) {
            if (!isFallback && !hasAttemptedFallback) {
                hasAttemptedFallback = true
                val fallbackEngine = if (engineType == TtsEngineType.SYSTEM) TtsEngineType.GOOGLE else TtsEngineType.SYSTEM
                currentEngineType = fallbackEngine
                TtsStateHolder.setEngineType(fallbackEngine)
                initializeTts(fallbackEngine, isFallback = true)
            } else if (isPlaying || pendingPlayOnInitialized || wakeLockManager?.isHeld() == true) {
                handleUnrecoverableError("TTS_INSTANCE_CREATION_FAILED")
            }
        }
    }

    override fun onInit(status: Int) {
        if (!isRunning) return
        TtsLogManager.log("ENGINE_INIT", "event='ON_INIT_CALLBACK', statusCode=$status, result='${if (status == TextToSpeech.SUCCESS) "SUCCESS(0)" else "ERROR($status)"}'")

        if (status == TextToSpeech.SUCCESS) {
            textToSpeech?.let { tts ->
                val activeEngine = try { tts.defaultEngine ?: "UNKNOWN" } catch (_: Exception) { "UNKNOWN" }
                TtsLogManager.log("ENGINE_INIT", "event='ACTIVE_ENGINE_RESOLVED', activePackage='$activeEngine'")

                // Enumerate installed TTS engines on device
                try {
                    val availableEngines = tts.engines
                    val engineListStr = availableEngines.joinToString { "${it.name}(${it.label})" }
                    TtsLogManager.log("ENGINE_INIT", "event='INSTALLED_ENGINES_DISCOVERED', count=${availableEngines.size}, list=[$engineListStr]")
                } catch (e: Exception) {
                    TtsLogManager.logError("ENGINE_INIT", "event='QUERY_INSTALLED_ENGINES_FAILED'", e)
                }

                // Locale configuration (Locale.KOREA is prioritized for Samsung TTS compatibility)
                var langResult = tts.setLanguage(Locale.KOREA)
                TtsLogManager.log("LOCALE_SETUP", "locale='Locale.KOREA', resultCode=$langResult")

                if (langResult < 0) {
                    langResult = tts.setLanguage(Locale.KOREAN)
                    TtsLogManager.log("LOCALE_SETUP", "locale='Locale.KOREAN', resultCode=$langResult")
                }

                if (langResult < 0) {
                    langResult = tts.setLanguage(Locale.getDefault())
                    TtsLogManager.log("LOCALE_SETUP", "locale='Locale.getDefault(${Locale.getDefault()})', resultCode=$langResult")
                }

                if (langResult < 0) {
                    TtsLogManager.logError("LOCALE_SETUP", "status='UNSUPPORTED_OR_MISSING_DATA', resultCode=$langResult, engine='${currentEngineType.name}'")
                    // Fallback to Google TTS if System TTS lacks Korean voice pack
                    if (currentEngineType == TtsEngineType.SYSTEM && !hasAttemptedFallback) {
                        TtsLogManager.log("FALLBACK_TRIGGER", "reason='SYSTEM_TTS_MISSING_KOREAN', action='SWITCH_TO_GOOGLE_TTS'")
                        hasAttemptedFallback = true
                        currentEngineType = TtsEngineType.GOOGLE
                        TtsStateHolder.setEngineType(TtsEngineType.GOOGLE)
                        initializeTts(TtsEngineType.GOOGLE, isFallback = true)
                        return
                    }
                } else {
                    TtsLogManager.log("LOCALE_SETUP", "status='SUCCESS', activeLocale='Korean', resultCode=$langResult")
                }

                tts.setSpeechRate(TtsStateHolder.uiState.value.speechRate)
                tts.setPitch(TtsStateHolder.uiState.value.speechPitch)

                val progressListener = object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        serviceScope.launch {
                            if (!isRunning || !isPlaying || isPaused || utteranceId != activeUtteranceId) return@launch
                            consecutiveErrors = 0
                            reinitAttemptsAfterFallback = 0
                            TtsStateHolder.setPlaybackStatus(PlaybackStatus.PLAYING)
                            updateNotification()
                        }
                    }

                    override fun onDone(utteranceId: String?) {
                        serviceScope.launch {
                            if (!isRunning || !isPlaying || isPaused || utteranceId != activeUtteranceId) return@launch
                            consecutiveErrors = 0
                            reinitAttemptsAfterFallback = 0
                            val nextIndex = currentSentenceIndex + 1
                            if (nextIndex < sentences.size) {
                                currentSentenceIndex = nextIndex
                                persistProgress(currentSentenceIndex)
                                speakCurrentSentence()
                            } else {
                                if (isLoopEnabled && sentences.isNotEmpty()) {
                                    TtsLogManager.log("PLAYBACK_FLOW", "event='LOOP_RESTARTED', reason='ALL_SENTENCES_COMPLETED', nextIndex=0")
                                    currentSentenceIndex = 0
                                    persistProgress(0)
                                    speakCurrentSentence()
                                } else {
                                    handlePlaybackComplete()
                                }
                            }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        TtsLogManager.logError("UTTERANCE_EVENT", "event='ON_ERROR', utteranceId='$utteranceId'")
                        handleUtteranceError(utteranceId)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        TtsLogManager.logError("UTTERANCE_EVENT", "event='ON_ERROR', utteranceId='$utteranceId', errorCode=$errorCode")
                        handleUtteranceError(utteranceId)
                    }

                    private fun handleUtteranceError(utteranceId: String?) {
                        serviceScope.launch {
                            if (!isRunning || !isPlaying || isPaused || (utteranceId != null && utteranceId != activeUtteranceId)) return@launch
                            consecutiveErrors++
                            if (consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                                TtsLogManager.logError("UTTERANCE_EVENT", "event='ABORT_ON_CONSECUTIVE_ERRORS', count=$consecutiveErrors")
                                handleUnrecoverableError("CONSECUTIVE_UTTERANCE_ERRORS")
                                return@launch
                            }
                            val nextIndex = currentSentenceIndex + 1
                            if (nextIndex < sentences.size) {
                                currentSentenceIndex = nextIndex
                                speakCurrentSentence()
                            } else {
                                if (isLoopEnabled && sentences.isNotEmpty()) {
                                    currentSentenceIndex = 0
                                    persistProgress(0)
                                    speakCurrentSentence()
                                } else {
                                    handlePlaybackComplete()
                                }
                            }
                        }
                    }
                }
                utteranceProgressListenerForTest = progressListener
                tts.setOnUtteranceProgressListener(progressListener)

                isTtsInitialized = true
                TtsLogManager.log("ENGINE_INIT", "event='READY', isTtsInitialized=true, engine='${currentEngineType.name}'")

                // If playback was requested while initialization was in progress, execute immediately
                if (pendingPlayOnInitialized || (isPlaying && !isPaused && sentences.isNotEmpty())) {
                    TtsLogManager.log("PLAYBACK_FLOW", "event='EXECUTE_PENDING_PLAYBACK', sentenceIndex=$currentSentenceIndex")
                    pendingPlayOnInitialized = false
                    speakCurrentSentence()
                }
            }
        } else {
            isTtsInitialized = false
            TtsLogManager.logError("ENGINE_INIT", "event='INIT_FAILED', statusCode=$status, engine='${currentEngineType.name}'")

            // Bidirectional auto-fallback between System and Google TTS
            if (!hasAttemptedFallback) {
                hasAttemptedFallback = true
                if (currentEngineType == TtsEngineType.SYSTEM) {
                    TtsLogManager.log("FALLBACK_TRIGGER", "reason='SYSTEM_INIT_FAILED', action='SWITCH_TO_GOOGLE_TTS'")
                    currentEngineType = TtsEngineType.GOOGLE
                    TtsStateHolder.setEngineType(TtsEngineType.GOOGLE)
                    initializeTts(TtsEngineType.GOOGLE, isFallback = true)
                } else {
                    TtsLogManager.log("FALLBACK_TRIGGER", "reason='GOOGLE_INIT_FAILED', action='SWITCH_TO_SYSTEM_DEFAULT'")
                    currentEngineType = TtsEngineType.SYSTEM
                    TtsStateHolder.setEngineType(TtsEngineType.SYSTEM)
                    initializeTts(TtsEngineType.SYSTEM, isFallback = true)
                }
            } else if (isPlaying || pendingPlayOnInitialized || wakeLockManager?.isHeld() == true) {
                handleUnrecoverableError("ENGINE_INIT_FAILED_AFTER_FALLBACK")
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TtsLogManager.log("INTENT_DISPATCH", "action='${intent?.action ?: "NULL"}'")

        when (intent?.action) {
            ACTION_START_OR_PLAY -> {
                val docId = intent.getLongExtra(EXTRA_DOC_ID, -1L)
                val title = intent.getStringExtra(EXTRA_DOC_TITLE) ?: ""
                val startIndex = intent.getIntExtra(EXTRA_START_INDEX, 0)

                // Retrieve content from in-memory holder or fallback if service was restarted
                var content = TtsContentHolder.activeContent
                if (content.isBlank()) {
                    content = intent.getStringExtra(EXTRA_DOC_CONTENT) ?: ""
                }

                isLoopEnabled = TtsStateHolder.uiState.value.isLoopEnabled
                val desiredEngine = TtsStateHolder.uiState.value.engineType

                pendingLoadJob?.cancel()
                startForegroundServiceCompat()

                if (content.isNotBlank()) {
                    processStartPlayback(docId, title, content, startIndex, desiredEngine)
                } else if (docId != -1L) {
                    val requestGeneration = ++playbackRequestGeneration
                    pendingLoadJob = serviceScope.launch(Dispatchers.IO) {
                        try {
                            val doc = repository.getDocumentOnce(docId)
                            ensureActive()
                            val loadedContent = doc?.content ?: ""
                            withContext(Dispatchers.Main) {
                                if (!isActive || !isRunning || requestGeneration != playbackRequestGeneration) {
                                    return@withContext
                                }
                                TtsContentHolder.activeContent = loadedContent
                                if (loadedContent.isNotBlank()) {
                                    processStartPlayback(
                                        docId = docId,
                                        title = title.ifBlank { doc?.title ?: "" },
                                        content = loadedContent,
                                        startIndex = startIndex,
                                        desiredEngine = desiredEngine
                                    )
                                } else {
                                    handleInvalidDocument("EMPTY_OR_MISSING_DOCUMENT_FROM_DB", docId)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            TtsLogManager.logError("PLAYBACK_FLOW", "event='DOCUMENT_LOAD_ERROR', docId=$docId", e)
                            withContext(Dispatchers.Main) {
                                if (isRunning && requestGeneration == playbackRequestGeneration) {
                                    handleInvalidDocument("DOCUMENT_LOAD_ERROR", docId)
                                }
                            }
                        }
                    }
                } else {
                    handleInvalidDocument("EMPTY_CONTENT_AND_INVALID_DOC_ID", docId)
                }
            }
            ACTION_PAUSE -> {
                TtsLogManager.log("USER_ACTION", "event='PAUSE_TRIGGERED', sentenceIndex=$currentSentenceIndex")
                pausePlayback()
            }
            ACTION_RESUME -> {
                TtsLogManager.log("USER_ACTION", "event='RESUME_TRIGGERED', sentenceIndex=$currentSentenceIndex")
                resumePlayback()
            }
            ACTION_STOP -> {
                TtsLogManager.log("USER_ACTION", "event='STOP_TRIGGERED', sentenceIndex=$currentSentenceIndex")
                stopPlayback()
            }
            ACTION_SEEK_TO -> {
                val index = intent.getIntExtra(EXTRA_INDEX, 0)
                if (sentences.isNotEmpty()) {
                    dividerSkipJob?.cancel()
                    consecutiveErrors = 0
                    currentSentenceIndex = index.coerceIn(0, sentences.size - 1)
                    persistProgress(currentSentenceIndex)
                    TtsLogManager.log("USER_ACTION", "event='SEEK_TRIGGERED', targetIndex=$currentSentenceIndex, total=${sentences.size}, isPlaying=$isPlaying")
                    if (isPlaying && !isPaused) {
                        speakCurrentSentence()
                    } else {
                        val currText = sentences.getOrNull(currentSentenceIndex)?.text ?: ""
                        TtsStateHolder.setCurrentSentence(currentSentenceIndex, currText)
                        updateNotification()
                    }
                }
            }
            ACTION_SET_RATE -> {
                val rate = intent.getFloatExtra(EXTRA_RATE, 1.0f)
                TtsLogManager.log("SETTINGS_UPDATE", "param='SPEECH_RATE', value=$rate")
                TtsStateHolder.setSpeechRate(rate)
                textToSpeech?.setSpeechRate(rate)
            }
            ACTION_SET_PITCH -> {
                val pitch = intent.getFloatExtra(EXTRA_PITCH, 1.0f)
                TtsLogManager.log("SETTINGS_UPDATE", "param='SPEECH_PITCH', value=$pitch")
                TtsStateHolder.setSpeechPitch(pitch)
                textToSpeech?.setPitch(pitch)
            }
            ACTION_SET_LOOP -> {
                val loop = intent.getBooleanExtra(EXTRA_LOOP, true)
                TtsLogManager.log("SETTINGS_UPDATE", "param='LOOP_MODE', value=$loop")
                isLoopEnabled = loop
                TtsStateHolder.setLoopEnabled(loop)
            }
            ACTION_SET_ENGINE -> {
                val engineName = intent.getStringExtra(EXTRA_ENGINE) ?: TtsEngineType.SYSTEM.name
                val newEngine = try {
                    TtsEngineType.valueOf(engineName)
                } catch (e: Exception) {
                    TtsEngineType.SYSTEM
                }
                TtsLogManager.log("SETTINGS_UPDATE", "param='ENGINE_SWITCH_REQUEST', targetEngine='${newEngine.name}'")
                TtsStateHolder.setEngineType(newEngine)

                if (currentEngineType != newEngine || !isTtsInitialized) {
                    currentEngineType = newEngine
                    pendingPlayOnInitialized = isPlaying
                    initializeTts(newEngine)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun speakCurrentSentence() {
        if (!isPlaying || isPaused) {
            return
        }

        if (!isTtsInitialized) {
            TtsLogManager.log("SPEECH_DISPATCH", "status='PENDING_INITIALIZATION', sentenceIndex=$currentSentenceIndex, flag='pendingPlayOnInitialized=true'")
            pendingPlayOnInitialized = true
            return
        }

        if (sentences.isEmpty() || currentSentenceIndex !in sentences.indices) {
            TtsLogManager.logError("SPEECH_DISPATCH", "status='INVALID_SENTENCE_INDEX', sentenceIndex=$currentSentenceIndex, totalSentences=${sentences.size}")
            handleInvalidDocument("INVALID_SENTENCE_INDEX", currentDocId)
            return
        }

        val chunk = sentences[currentSentenceIndex]

        // ---------- 구분선 ────────── 등 불필요한 기호나 구분선은 음성 합성하지 않고 즉시 스킵
        if (SpeechSanitizer.shouldSkipSentence(chunk.text)) {
            TtsLogManager.log(
                "SPEECH_DISPATCH",
                "event='DIVIDER_SKIPPED', sentenceIndex=$currentSentenceIndex/${sentences.size}, rawText='${chunk.text.take(30)}'"
            )
            TtsStateHolder.setCurrentSentence(currentSentenceIndex, chunk.text)
            updateNotification()

            dividerSkipJob?.cancel()
            dividerSkipJob = serviceScope.launch {
                kotlinx.coroutines.delay(120L)
                if (isActive && isRunning && isPlaying && !isPaused) {
                    val nextIndex = currentSentenceIndex + 1
                    if (nextIndex < sentences.size) {
                        currentSentenceIndex = nextIndex
                        persistProgress(currentSentenceIndex)
                        speakCurrentSentence()
                    } else {
                        if (isLoopEnabled && sentences.isNotEmpty()) {
                            currentSentenceIndex = 0
                            persistProgress(0)
                            speakCurrentSentence()
                        } else {
                            handlePlaybackComplete()
                        }
                    }
                }
            }
            return
        }

        // 반복 대시/기호를 제거한 깨끗한 텍스트로 발화 (예: "---------- 제1장 ----------" -> "제1장")
        val speechText = SpeechSanitizer.sanitizeForSpeech(chunk.text)

        TtsStateHolder.setCurrentSentence(currentSentenceIndex, chunk.text)
        TtsStateHolder.setPlaybackStatus(PlaybackStatus.PLAYING)
        updateNotification()

        val utteranceId = "sentence_${currentSentenceIndex}_${++utteranceSequence}"
        activeUtteranceId = utteranceId
        val params = android.os.Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }

        val speakResult = textToSpeech?.speak(speechText, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        val isSpeakOk = speakResult == TextToSpeech.SUCCESS
        TtsLogManager.log("SPEECH_DISPATCH", "sentenceIndex=$currentSentenceIndex/${sentences.size}, speakResultCode=$speakResult(${if (isSpeakOk) "SUCCESS" else "ERROR"}), textLen=${speechText.length}, snippet='${speechText.take(30)}'")

        if (isSpeakOk) {
            reinitAttemptsAfterFallback = 0
        } else {
            activeUtteranceId = null
            TtsLogManager.logError("SPEECH_DISPATCH", "status='SPEAK_REJECTED', resultCode=$speakResult, engine='${currentEngineType.name}'")
            if (currentEngineType == TtsEngineType.SYSTEM && !hasAttemptedFallback) {
                TtsLogManager.log("FALLBACK_TRIGGER", "reason='SYSTEM_TTS_SPEAK_FAILED', action='SWITCH_TO_GOOGLE_TTS'")
                hasAttemptedFallback = true
                currentEngineType = TtsEngineType.GOOGLE
                TtsStateHolder.setEngineType(TtsEngineType.GOOGLE)
                pendingPlayOnInitialized = true
                initializeTts(TtsEngineType.GOOGLE, isFallback = true)
            } else if (reinitAttemptsAfterFallback < 1) {
                reinitAttemptsAfterFallback++
                pendingPlayOnInitialized = true
                initializeTts(currentEngineType, isFallback = true)
            } else {
                handleUnrecoverableError("SPEAK_REJECTED_AFTER_REINIT")
            }
        }
    }

    private fun processStartPlayback(
        docId: Long,
        title: String,
        content: String,
        startIndex: Int,
        desiredEngine: TtsEngineType
    ) {
        dividerSkipJob?.cancel()
        consecutiveErrors = 0
        reinitAttemptsAfterFallback = 0

        val parsedSentences = SentenceParser.parseSentences(content)
        if (parsedSentences.isEmpty() || parsedSentences.all { SpeechSanitizer.shouldSkipSentence(it.text) }) {
            handleInvalidDocument("NO_SPEAKABLE_SENTENCES", docId)
            return
        }

        currentDocId = docId
        docTitle = title
        sentences = parsedSentences
        currentSentenceIndex = startIndex.coerceIn(0, sentences.size - 1)

        TtsStateHolder.setDocumentInfo(docId, title, sentences.size)
        isPlaying = true
        isPaused = false
        wakeLockManager?.acquireForPlayback("START_OR_PLAY")

        TtsLogManager.log(
            "USER_ACTION",
            "event='START_OR_PLAY_TRIGGERED', docId=$docId, title='$title', startIndex=$startIndex, totalSentences=${sentences.size}, targetEngine='${desiredEngine.name}', isTtsReady=$isTtsInitialized"
        )

        // Initialize only if engine changed or not yet initialized
        if (currentEngineType != desiredEngine || !isTtsInitialized) {
            TtsLogManager.log(
                "PLAYBACK_FLOW",
                "action='INIT_REQUIRED', desiredEngine='${desiredEngine.name}', currentEngine='${currentEngineType.name}', isTtsInitialized=$isTtsInitialized"
            )
            currentEngineType = desiredEngine
            pendingPlayOnInitialized = true
            initializeTts(desiredEngine)
        } else {
            TtsLogManager.log(
                "PLAYBACK_FLOW",
                "action='IMMEDIATE_PLAY', sentenceIndex=$currentSentenceIndex, total=${sentences.size}"
            )
            speakCurrentSentence()
        }
    }

    private fun pausePlayback() {
        playbackRequestGeneration++
        pendingLoadJob?.cancel()
        dividerSkipJob?.cancel()
        activeUtteranceId = null
        pendingPlayOnInitialized = false
        try {
            textToSpeech?.stop()
        } catch (_: Exception) {}
        isPlaying = false
        isPaused = true
        wakeLockManager?.release("USER_PAUSED")
        TtsStateHolder.setPlaybackStatus(PlaybackStatus.PAUSED)
        persistProgress(currentSentenceIndex, forceSnapshot = true)
        updateNotification()
    }

    private fun resumePlayback() {
        if (sentences.isEmpty()) {
            wakeLockManager?.release("RESUME_EMPTY_SENTENCES")
            return
        }
        dividerSkipJob?.cancel()
        consecutiveErrors = 0
        reinitAttemptsAfterFallback = 0
        isPlaying = true
        isPaused = false
        wakeLockManager?.acquireForPlayback("USER_RESUMED")
        TtsStateHolder.setPlaybackStatus(PlaybackStatus.PLAYING)
        speakCurrentSentence()
    }

    private fun stopPlayback() {
        playbackRequestGeneration++
        pendingLoadJob?.cancel()
        dividerSkipJob?.cancel()
        activeUtteranceId = null
        pendingPlayOnInitialized = false
        try {
            textToSpeech?.stop()
        } catch (_: Exception) {}
        isPlaying = false
        isPaused = false
        sentences = emptyList()
        wakeLockManager?.release("USER_STOPPED")
        TtsStateHolder.setPlaybackStatus(PlaybackStatus.STOPPED)
        persistProgress(currentSentenceIndex, forceSnapshot = true)
        stopForegroundCompat()
        stopSelf()
    }

    private fun handlePlaybackComplete() {
        playbackRequestGeneration++
        pendingLoadJob?.cancel()
        dividerSkipJob?.cancel()
        activeUtteranceId = null
        pendingPlayOnInitialized = false
        TtsLogManager.log("TTS_PLAY", "재생 완료 처리")
        isPlaying = false
        isPaused = false
        wakeLockManager?.release("PLAYBACK_COMPLETED")
        TtsStateHolder.setPlaybackStatus(PlaybackStatus.STOPPED)
        persistProgress(currentSentenceIndex, forceSnapshot = true)
        updateNotification()
    }

    private fun handleInvalidDocument(reason: String, docId: Long) {
        TtsLogManager.logError("PLAYBACK_FLOW", "event='INVALID_OR_EMPTY_DOCUMENT', reason='$reason', docId=$docId")
        playbackRequestGeneration++
        pendingLoadJob?.cancel()
        dividerSkipJob?.cancel()
        activeUtteranceId = null
        pendingPlayOnInitialized = false
        try {
            textToSpeech?.stop()
        } catch (_: Exception) {}
        isPlaying = false
        isPaused = false
        sentences = emptyList()
        wakeLockManager?.release(reason)
        TtsStateHolder.setPlaybackStatus(PlaybackStatus.STOPPED)
        stopForegroundCompat()
        stopSelf()
    }

    private fun handleUnrecoverableError(reason: String) {
        TtsLogManager.logError("TTS_PLAY", "event='UNRECOVERABLE_ERROR', reason='$reason', engine='${currentEngineType.name}'")
        playbackRequestGeneration++
        pendingLoadJob?.cancel()
        dividerSkipJob?.cancel()
        activeUtteranceId = null
        pendingPlayOnInitialized = false
        try {
            textToSpeech?.stop()
        } catch (_: Exception) {}
        isPlaying = false
        isPaused = false
        wakeLockManager?.release(reason)
        TtsStateHolder.setPlaybackStatus(PlaybackStatus.STOPPED)
        persistProgress(currentSentenceIndex, forceSnapshot = true)
        updateNotification()
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun persistProgress(sentenceIndex: Int, forceSnapshot: Boolean = false) {
        if (currentDocId != -1L) {
            val shouldSnapshot = forceSnapshot || (++sentencesSinceLastSnapshot >= SNAPSHOT_INTERVAL_SENTENCES)
            if (shouldSnapshot) {
                sentencesSinceLastSnapshot = 0
            }
            serviceScope.launch {
                try {
                    repository.updateLastReadSentence(currentDocId, sentenceIndex)
                    if (shouldSnapshot) {
                        updateAutoSnapshot()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    TtsLogManager.logError("PERSIST_PROGRESS", "event='PERSIST_PROGRESS_FAILED', docId=$currentDocId", e)
                }
            }
        }
    }

    private fun updateAutoSnapshot() {
        serviceScope.launch(Dispatchers.IO) {
            try {
                val allDocs = repository.getAllDocumentsOnce()
                val json = com.krdondon.read.util.ReadingProgressBackupManager.createBackupJson(
                    docs = allDocs,
                    speechRate = TtsStateHolder.uiState.value.speechRate,
                    speechPitch = TtsStateHolder.uiState.value.speechPitch,
                    ttsEngine = TtsStateHolder.uiState.value.engineType,
                    isLoopEnabled = isLoopEnabled
                )
                com.krdondon.read.util.ReadingProgressBackupManager.saveInternalSnapshot(applicationContext, json)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
        }
    }

    @VisibleForTesting
    internal var utteranceProgressListenerForTest: UtteranceProgressListener? = null

    @VisibleForTesting
    internal fun getActiveUtteranceIdForTest(): String? = activeUtteranceId

    @VisibleForTesting
    internal fun isWakeLockHeld(): Boolean = wakeLockManager?.isHeld() == true

    @VisibleForTesting
    internal fun hasActiveWakeLockRenewalJob(): Boolean = wakeLockManager?.hasActiveRenewalJob() == true

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "TTS 음성 재생 알림",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "텍스트를 백그라운드에서 읽어줄 때 제어 버튼과 진행 상태를 표시합니다."
                setShowBadge(false)
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("doc_id", currentDocId)
        }
        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val total = sentences.size
        val progressText = if (total > 0) {
            "문장 ${currentSentenceIndex + 1} / $total (${((currentSentenceIndex + 1) * 100 / total)}%)"
        } else {
            "음성 재생 준비 중"
        }

        val currentTextSnippet = sentences.getOrNull(currentSentenceIndex)?.text?.take(60) ?: ""

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_status_book)
            .setContentTitle(if (docTitle.isNotBlank()) docTitle else "K 읽기")
            .setContentText("$progressText : $currentTextSnippet")
            .setContentIntent(openAppPendingIntent)
            .setOngoing(isPlaying)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (isPlaying && !isPaused) {
            val pauseIntent = Intent(this, TtsPlaybackService::class.java).apply {
                action = ACTION_PAUSE
            }
            val pausePending = PendingIntent.getService(
                this, 1, pauseIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_pause, "멈춤", pausePending)
        } else {
            val resumeIntent = Intent(this, TtsPlaybackService::class.java).apply {
                action = ACTION_RESUME
            }
            val resumePending = PendingIntent.getService(
                this, 2, resumeIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_play, "재생", resumePending)
        }

        val stopIntent = Intent(this, TtsPlaybackService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 3, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "정지", stopPending)

        return builder.build()
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun startForegroundServiceCompat() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    override fun onDestroy() {
        isRunning = false
        playbackRequestGeneration++
        pendingLoadJob?.cancel()
        dividerSkipJob?.cancel()
        activeUtteranceId = null
        pendingPlayOnInitialized = false
        super.onDestroy()
        TtsLogManager.log("SERVICE", "TtsPlaybackService onDestroy 호출")
        wakeLockManager?.release("SERVICE_ON_DESTROY")
        sentences = emptyList()
        try {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        } catch (_: Exception) {}
        serviceScope.cancel()
        TtsStateHolder.reset()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
