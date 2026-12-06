package com.muiz.music

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView

class VideoPlayerActivity : AppCompatActivity() {
    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var toolbar: LinearLayout
    private lateinit var closeButton: Button
    private lateinit var orientationLabel: TextView
    private lateinit var minimizeButton: Button
    private var orientationLock = LOCK_AUTO
    private var playerReleased = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            )

        orientationLock = savedInstanceState?.getInt(STATE_ORIENTATION_LOCK, LOCK_AUTO) ?: LOCK_AUTO
        val uriText = intent.getStringExtra(EXTRA_URI)
        if (uriText.isNullOrBlank()) {
            Toast.makeText(this, "File video tidak ditemukan.", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply {
            useController = true
            controllerAutoShow = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setBackgroundColor(Color.BLACK)
        }
        root.addView(playerView, FrameLayout.LayoutParams(-1, -1))

        toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x99000000.toInt())
                cornerRadius = dp(12).toFloat()
            }
        }

        val title = TextView(this).apply {
            text = intent.getStringExtra(EXTRA_TITLE) ?: "Video"
            textSize = 14f
            setTextColor(Color.WHITE)
            maxLines = 1
        }
        toolbar.addView(title)

        val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val unlock = Button(this).apply {
            text = "BUKA KUNCI"
            setOnClickListener { setOrientationLock(LOCK_AUTO) }
        }
        val portrait = Button(this).apply {
            text = "KUNCI PORTRAIT"
            setOnClickListener { setOrientationLock(LOCK_PORTRAIT) }
        }
        val landscape = Button(this).apply {
            text = "KUNCI LANDSCAPE"
            setOnClickListener { setOrientationLock(LOCK_LANDSCAPE) }
        }
        buttons.addView(unlock, LinearLayout.LayoutParams(0, dp(44), 1f))
        buttons.addView(portrait, LinearLayout.LayoutParams(0, dp(44), 1f))
        buttons.addView(landscape, LinearLayout.LayoutParams(0, dp(44), 1f))
        toolbar.addView(buttons)

        orientationLabel = TextView(this).apply {
            textSize = 11f
            setTextColor(0xFFE0D5FF.toInt())
            gravity = Gravity.CENTER
        }
        toolbar.addView(orientationLabel)

        minimizeButton = Button(this).apply {
            text = "▣ MINIMIZE"
            textSize = 12f
            setOnClickListener { enterVideoPip() }
        }
        val toolbarActions = LinearLayout(this).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(minimizeButton)
        }
        toolbar.addView(toolbarActions)

        closeButton = Button(this).apply {
            text = "✕"
            textSize = 18f
            setOnClickListener { finish() }
        }

        root.addView(toolbar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(10), dp(26), dp(10), 0)
        })
        root.addView(closeButton, FrameLayout.LayoutParams(dp(48), dp(46), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(12), dp(12))
        })
        setContentView(root)
        setOrientationLock(orientationLock, updateRequestedOrientation = false)

        val exo = ExoPlayer.Builder(this).build()
        player = exo
        playerView.player = exo
        exo.setMediaItem(MediaItem.fromUri(Uri.parse(uriText)))
        exo.prepare()
        exo.playWhenReady = true
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Toast.makeText(
                    this@VideoPlayerActivity,
                    "Video tidak dapat diputar: ${error.errorCodeName}",
                    Toast.LENGTH_LONG
                ).show()
            }
        })

        updatePictureInPictureParams()
    }

    private fun setOrientationLock(mode: Int, updateRequestedOrientation: Boolean = true) {
        orientationLock = mode
        if (updateRequestedOrientation) {
            requestedOrientation = when (mode) {
                LOCK_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                LOCK_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                // FULL_SENSOR benar-benar mengaktifkan kembali rotasi otomatis setelah dikunci.
                else -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            }
        }
        orientationLabel.text = when (mode) {
            LOCK_PORTRAIT -> "Orientasi terkunci: Portrait · tekan BUKA KUNCI untuk melepas"
            LOCK_LANDSCAPE -> "Orientasi terkunci: Landscape · tekan BUKA KUNCI untuk melepas"
            else -> "Kunci orientasi: nonaktif · mengikuti sensor perangkat"
        }
    }

    private fun enterVideoPip() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Toast.makeText(this, "Mode video mini membutuhkan Android 8.0 atau lebih baru.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            enterPictureInPictureMode(buildPipParams())
        } catch (_: IllegalStateException) {
            Toast.makeText(this, "Mode video mini tidak tersedia saat ini.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildPipParams(): PictureInPictureParams {
        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(16, 9))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Home/gesture Home akan otomatis membawa video ke jendela PiP.
            builder.setAutoEnterEnabled(true)
        }
        return builder.build()
    }

    private fun updatePictureInPictureParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            setPictureInPictureParams(buildPipParams())
        }
    }

    @Suppress("DEPRECATION")
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Android 8–11 belum memiliki auto-enter PiP yang andal.
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.O until Build.VERSION_CODES.S) {
            enterVideoPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (::toolbar.isInitialized) toolbar.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        if (::closeButton.isInitialized) closeButton.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_ORIENTATION_LOCK, orientationLock)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        super.onStop()
        // Jangan release ExoPlayer ketika Activity sedang berada di jendela Picture-in-Picture.
        if (!isInPictureInPictureMode) releasePlayer()
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }

    private fun releasePlayer() {
        if (playerReleased) return
        playerReleased = true
        if (::playerView.isInitialized) playerView.player = null
        player?.release()
        player = null
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_URI = "video_uri"
        const val EXTRA_TITLE = "video_title"
        private const val STATE_ORIENTATION_LOCK = "video_orientation_lock"
        private const val LOCK_AUTO = 0
        private const val LOCK_PORTRAIT = 1
        private const val LOCK_LANDSCAPE = 2
    }
}
