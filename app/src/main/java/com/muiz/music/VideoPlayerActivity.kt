package com.muiz.music

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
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
    private lateinit var orientationLabel: TextView
    private var orientationLock = LOCK_AUTO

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

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0x99000000.toInt()); cornerRadius = dp(12).toFloat()
            }
        }
        val title = TextView(this).apply {
            text = intent.getStringExtra(EXTRA_TITLE) ?: "Video"
            textSize = 14f; setTextColor(Color.WHITE); maxLines = 1
        }
        toolbar.addView(title)
        val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val auto = Button(this).apply { text = "AUTO"; setOnClickListener { setOrientationLock(LOCK_AUTO) } }
        val portrait = Button(this).apply { text = "🔒 PORTRAIT"; setOnClickListener { setOrientationLock(LOCK_PORTRAIT) } }
        val landscape = Button(this).apply { text = "🔒 LANDSCAPE"; setOnClickListener { setOrientationLock(LOCK_LANDSCAPE) } }
        buttons.addView(auto, LinearLayout.LayoutParams(0, dp(44), 1f))
        buttons.addView(portrait, LinearLayout.LayoutParams(0, dp(44), 1f))
        buttons.addView(landscape, LinearLayout.LayoutParams(0, dp(44), 1f))
        toolbar.addView(buttons)
        orientationLabel = TextView(this).apply {
            text = "Orientasi: otomatis"; textSize = 11f; setTextColor(0xFFE0D5FF.toInt()); gravity = Gravity.CENTER
        }
        toolbar.addView(orientationLabel)

        val close = Button(this).apply {
            text = "✕"; textSize = 18f
            setOnClickListener { finish() }
        }
        val toolbarParams = FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(10), dp(26), dp(10), 0)
        }
        root.addView(toolbar, toolbarParams)
        root.addView(close, FrameLayout.LayoutParams(dp(48), dp(46), Gravity.BOTTOM or Gravity.END).apply {
            setMargins(0, 0, dp(12), dp(12))
        })
        setContentView(root)

        val exo = ExoPlayer.Builder(this).build()
        player = exo
        playerView.player = exo
        exo.setMediaItem(MediaItem.fromUri(Uri.parse(uriText)))
        exo.prepare()
        exo.playWhenReady = true
        exo.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Toast.makeText(this@VideoPlayerActivity, "Video tidak dapat diputar: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
            }
        })
    }

    private fun setOrientationLock(mode: Int) {
        orientationLock = mode
        requestedOrientation = when (mode) {
            LOCK_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            LOCK_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        orientationLabel.text = when (mode) {
            LOCK_PORTRAIT -> "Orientasi terkunci: Portrait"
            LOCK_LANDSCAPE -> "Orientasi terkunci: Landscape"
            else -> "Orientasi: mengikuti sensor perangkat"
        }
    }

    override fun onStop() {
        playerView.player = null
        player?.release()
        player = null
        super.onStop()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_URI = "video_uri"
        const val EXTRA_TITLE = "video_title"
        private const val LOCK_AUTO = 0
        private const val LOCK_PORTRAIT = 1
        private const val LOCK_LANDSCAPE = 2
    }
}
