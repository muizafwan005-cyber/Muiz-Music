
package com.muiz.music

import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class MusicService : MediaSessionService() {

    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var effectSessionId = 0

    private val preferences by lazy {
        getSharedPreferences(PREFS, MODE_PRIVATE)
    }

    override fun onCreate() {
        super.onCreate()

        instance = this

        val exoPlayer = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true
            )

            addAnalyticsListener(object : AnalyticsListener {
                override fun onAudioSessionIdChanged(
                    eventTime: AnalyticsListener.EventTime,
                    audioSessionId: Int
                ) {
                    this@MusicService.audioSessionId = audioSessionId
                    ensureAudioEffects(audioSessionId)
                }
            })
        }

        player = exoPlayer
        audioSessionId = exoPlayer.audioSessionId

        if (audioSessionId > 0) {
            ensureAudioEffects(audioSessionId)
        }

        mediaSession = MediaSession.Builder(this, exoPlayer).build()
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo
    ): MediaSession? = mediaSession

    /**
     * Membuat efek audio berdasarkan audio session ExoPlayer.
     * Pengaturan yang tersimpan akan diterapkan kembali.
     */
    @Synchronized
    fun ensureAudioEffects(sessionId: Int = audioSessionId): Boolean {
        if (sessionId <= 0) return false

        if (
            effectSessionId == sessionId &&
            equalizer != null &&
            bassBoost != null
        ) {
            return true
        }

        releaseAudioEffects()

        return try {
            val newEqualizer = Equalizer(0, sessionId)
            val newBassBoost = BassBoost(0, sessionId)

            equalizer = newEqualizer
            bassBoost = newBassBoost
            effectSessionId = sessionId

            restoreAudioSettings()

            true
        } catch (e: Exception) {
            releaseAudioEffects()
            false
        }
    }

    @Synchronized
    private fun restoreAudioSettings() {
        val eq = equalizer ?: return
        val bass = bassBoost ?: return

        try {
            val savedBass = preferences.getInt(KEY_BASS, 0)
                .coerceIn(0, 1000)

            bass.setStrength(savedBass.toShort())
            bass.enabled = preferences.getBoolean(KEY_BASS_ENABLED, true)
        } catch (_: Exception) {
        }

        try {
            val range = eq.bandLevelRange
            val bandCount = eq.numberOfBands.toInt()

            for (i in 0 until bandCount) {
                val savedLevel = preferences.getInt(
                    KEY_EQ_PREFIX + i,
                    0
                )

                val safeLevel = savedLevel.coerceIn(
                    range[0].toInt(),
                    range[1].toInt()
                )

                eq.setBandLevel(i.toShort(), safeLevel.toShort())
            }

            eq.enabled = preferences.getBoolean(KEY_EQ_ENABLED, true)
        } catch (_: Exception) {
        }
    }

    fun getBassStrength(): Int {
        return preferences.getInt(KEY_BASS, 0).coerceIn(0, 1000)
    }

    fun setBassStrength(value: Int) {
        val safeValue = value.coerceIn(0, 1000)

        preferences.edit()
            .putInt(KEY_BASS, safeValue)
            .putBoolean(KEY_BASS_ENABLED, true)
            .apply()

        try {
            ensureAudioEffects()
            bassBoost?.setStrength(safeValue.toShort())
            bassBoost?.enabled = true
        } catch (_: Exception) {
        }
    }

    fun getEqualizerBandCount(): Int {
        return try {
            ensureAudioEffects()
            equalizer?.numberOfBands?.toInt() ?: 0
        } catch (_: Exception) {
            0
        }
    }

    fun getEqualizerBandRange(): ShortArray {
        return try {
            ensureAudioEffects()
            equalizer?.bandLevelRange ?: shortArrayOf(-1500, 1500)
        } catch (_: Exception) {
            shortArrayOf(-1500, 1500)
        }
    }

    fun getEqualizerBandLevel(band: Int): Int {
        return try {
            ensureAudioEffects()
            equalizer?.getBandLevel(band.toShort())?.toInt() ?: 0
        } catch (_: Exception) {
            preferences.getInt(KEY_EQ_PREFIX + band, 0)
        }
    }

    fun getEqualizerFrequency(band: Int): Int {
        return try {
            ensureAudioEffects()
            (equalizer?.getCenterFreq(band.toShort()) ?: 0) / 1000
        } catch (_: Exception) {
            0
        }
    }

    fun setEqualizerBandLevel(band: Int, level: Int) {
        try {
            ensureAudioEffects()

            val eq = equalizer ?: return
            if (band !in 0 until eq.numberOfBands.toInt()) return

            val range = eq.bandLevelRange
            val safeLevel = level.coerceIn(
                range[0].toInt(),
                range[1].toInt()
            )

            eq.setBandLevel(band.toShort(), safeLevel.toShort())
            eq.enabled = true

            preferences.edit()
                .putInt(KEY_EQ_PREFIX + band, safeLevel)
                .putBoolean(KEY_EQ_ENABLED, true)
                .apply()
        } catch (_: Exception) {
        }
    }

    fun disableAudioEffects() {
        preferences.edit()
            .putBoolean(KEY_BASS_ENABLED, false)
            .putBoolean(KEY_EQ_ENABLED, false)
            .apply()

        try {
            bassBoost?.enabled = false
        } catch (_: Exception) {
        }

        try {
            equalizer?.enabled = false
        } catch (_: Exception) {
        }
    }

    @Synchronized
    private fun releaseAudioEffects() {
        try {
            equalizer?.release()
        } catch (_: Exception) {
        }

        try {
            bassBoost?.release()
        } catch (_: Exception) {
        }

        equalizer = null
        bassBoost = null
        effectSessionId = 0
    }

    override fun onDestroy() {
        releaseAudioEffects()

        mediaSession?.release()
        mediaSession = null

        player?.release()
        player = null

        audioSessionId = 0

        if (instance === this) {
            instance = null
        }

        super.onDestroy()
    }

    companion object {
        private const val PREFS = "muiz_music"

        private const val KEY_BASS = "bass_strength"
        private const val KEY_BASS_ENABLED = "bass_enabled"
        private const val KEY_EQ_ENABLED = "equalizer_enabled"
        private const val KEY_EQ_PREFIX = "equalizer_band_"

        @Volatile
        var audioSessionId: Int = 0
            private set

        @Volatile
        var instance: MusicService? = null
            private set
    }
}
