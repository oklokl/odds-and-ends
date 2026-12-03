package com.krdonon.timer.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Dedicated audio preview controller for the built-in sound picker screen.
 * Completely isolated from [AlarmService] and pre-alarm playback, and stops
 * immediately when an actual alarm or pre-alarm fires.
 */
object BuiltinPreviewPlayer {

    private var mediaPlayer: MediaPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val requestSeq = AtomicLong(0L)
    @Volatile
    private var currentVolume: Float = 1f

    fun playDefault(
        context: Context,
        volumeScalar: Float,
        onReady: (() -> Unit)? = null,
        onError: (() -> Unit)? = null,
    ) {
        playAsset(
            context = context,
            assetPath = BuiltinSoundCatalog.DEFAULT_ALARM_ASSET,
            volumeScalar = volumeScalar,
            onReady = onReady,
            onError = onError,
        )
    }

    fun playBuiltin(
        context: Context,
        relativePath: String,
        volumeScalar: Float,
        onReady: (() -> Unit)? = null,
        onError: (() -> Unit)? = null,
    ) {
        val normalized = BuiltinSoundCatalog.normalizeRelativePath(relativePath)
        playAsset(
            context = context,
            assetPath = "${BuiltinSoundCatalog.SET_ROOT_DIR}/$normalized",
            volumeScalar = volumeScalar,
            onReady = onReady,
            onError = onError,
        )
    }

    private fun playAsset(
        context: Context,
        assetPath: String,
        volumeScalar: Float,
        onReady: (() -> Unit)?,
        onError: (() -> Unit)?,
    ) {
        val appCtx = context.applicationContext
        val token = requestSeq.incrementAndGet()
        currentVolume = volumeScalar.coerceIn(0f, 1f)
        stopPlayerOnly()

        executor.execute {
            if (requestSeq.get() != token) return@execute

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

            val player = MediaPlayer()
            try {
                player.setAudioAttributes(attrs)
                player.isLooping = false
                BuiltinSoundCatalog.setMediaPlayerAssetDataSource(appCtx, player, assetPath)
                player.prepare()

                if (requestSeq.get() != token) {
                    runCatching { player.release() }
                    return@execute
                }

                player.setOnCompletionListener { mp ->
                    synchronized(BuiltinPreviewPlayer) {
                        if (mediaPlayer === mp) {
                            mediaPlayer = null
                        }
                    }
                    runCatching { mp.release() }
                }
                player.setOnErrorListener { mp, _, _ ->
                    synchronized(BuiltinPreviewPlayer) {
                        if (mediaPlayer === mp) {
                            mediaPlayer = null
                        }
                    }
                    runCatching { mp.release() }
                    true
                }

                val vol = currentVolume
                player.setVolume(vol, vol)
                synchronized(BuiltinPreviewPlayer) {
                    if (requestSeq.get() != token) {
                        runCatching { player.release() }
                        return@execute
                    }
                    stopPlayerOnlyLocked()
                    mediaPlayer = player
                    player.start()
                }
                mainHandler.post {
                    if (requestSeq.get() == token) {
                        onReady?.invoke()
                    }
                }
            } catch (_: Throwable) {
                runCatching { player.release() }
                mainHandler.post {
                    if (requestSeq.get() == token) {
                        onError?.invoke()
                    }
                }
            }
        }
    }

    fun updateVolume(volumeScalar: Float) {
        val clamped = volumeScalar.coerceIn(0f, 1f)
        currentVolume = clamped
        synchronized(BuiltinPreviewPlayer) {
            runCatching {
                mediaPlayer?.setVolume(clamped, clamped)
            }
        }
    }

    fun stop() {
        requestSeq.incrementAndGet()
        stopPlayerOnly()
    }

    private fun stopPlayerOnly() {
        synchronized(BuiltinPreviewPlayer) {
            stopPlayerOnlyLocked()
        }
    }

    private fun stopPlayerOnlyLocked() {
        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) mp.stop()
            }
            runCatching { mp.release() }
        }
    }
}
