package com.muiz.music

import android.app.PictureInPictureParams
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Rational
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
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
    private lateinit var speedIndicator: TextView
    private lateinit var seekIndicator: TextView
    private var speedBoostActive = false
    private val controlsHandler = Handler(Looper.getMainLooper())
    private val hideControlsRunnable = Runnable { hideOverlayControls() }
    private val CONTROLS_AUTO_HIDE_MS = 3_000L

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

        // Zona kiri/kanan untuk double-tap seek dan tekan-tahan untuk 2x.
        // Bagian tengah sengaja dibiarkan kosong agar kontrol PlayerView tetap mudah disentuh.
        val leftGestureZone = createGestureZone(isForward = false)
        val rightGestureZone = createGestureZone(isForward = true)
        root.addView(leftGestureZone, FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.32f).toInt(),
            -1,
            Gravity.START or Gravity.CENTER_VERTICAL
        ))
        root.addView(rightGestureZone, FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.32f).toInt(),
            -1,
            Gravity.END or Gravity.CENTER_VERTICAL
        ))

        seekIndicator = TextView(this).apply {
            textSize = 17f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xCC17121F.toInt())
                cornerRadius = dp(24).toFloat()
            }
            visibility = View.GONE
        }
        root.addView(seekIndicator, FrameLayout.LayoutParams(
            -2, -2, Gravity.CENTER
        ))

        speedIndicator = TextView(this).apply {
            text = "2.0x"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(14), dp(22), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xDD17121F.toInt())
                cornerRadius = dp(18).toFloat()
            }
            visibility = View.GONE
        }
        root.addView(speedIndicator, FrameLayout.LayoutParams(
            -2, -2, Gravity.CENTER
        ))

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
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    scheduleControlsAutoHide()
                } else {
                    controlsHandler.removeCallbacks(hideControlsRunnable)
                    showOverlayControls(scheduleHide = false)
                }
            }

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

    /**
     * Setiap sentuhan menampilkan kembali tombol. Timer baru berjalan setelah
     * jari dilepas agar tombol tidak menghilang ketika pengguna masih menekan layar.
     */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (::toolbar.isInitialized && !isInPictureInPictureMode) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> showOverlayControls(scheduleHide = false)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> scheduleControlsAutoHide()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun showOverlayControls(scheduleHide: Boolean = true) {
        if (!::toolbar.isInitialized || isInPictureInPictureMode) return
        toolbar.visibility = View.VISIBLE
        closeButton.visibility = View.VISIBLE
        controlsHandler.removeCallbacks(hideControlsRunnable)
        if (scheduleHide) scheduleControlsAutoHide()
    }

    private fun hideOverlayControls() {
        if (!::toolbar.isInitialized || isInPictureInPictureMode) return
        // Jangan sembunyikan tombol saat video sedang dijeda atau belum mulai.
        if (player?.isPlaying == true) {
            toolbar.visibility = View.GONE
            closeButton.visibility = View.GONE
        }
    }

    private fun scheduleControlsAutoHide() {
        controlsHandler.removeCallbacks(hideControlsRunnable)
        if (player?.isPlaying == true && !isInPictureInPictureMode) {
            controlsHandler.postDelayed(hideControlsRunnable, CONTROLS_AUTO_HIDE_MS)
        }
    }

    private fun createGestureZone(isForward: Boolean): View {
        val detector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onDoubleTap(e: MotionEvent): Boolean {
                seekByTenSeconds(isForward)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                val exo = player ?: return
                if (!exo.isPlaying && exo.playbackState == Player.STATE_IDLE) return
                speedBoostActive = true
                exo.setPlaybackSpeed(2.0f)
                speedIndicator.visibility = View.VISIBLE
                seekIndicator.visibility = View.GONE
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                // Satu ketukan di sisi kiri/kanan langsung melompat 10 detik.
                seekByTenSeconds(isForward)
                return true
            }
        })

        return View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            setOnTouchListener { _, event ->
                detector.onTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_UP ||
                    event.actionMasked == MotionEvent.ACTION_CANCEL
                ) {
                    restoreNormalSpeed()
                }
                true
            }
        }
    }

    private fun seekByTenSeconds(forward: Boolean) {
        val exo = player ?: return
        val target = if (forward) {
            exo.currentPosition + SEEK_INTERVAL_MS
        } else {
            (exo.currentPosition - SEEK_INTERVAL_MS).coerceAtLeast(0L)
        }
        exo.seekTo(target)
        seekIndicator.text = if (forward) "+10 detik  »" else "«  -10 detik"
        seekIndicator.visibility = View.VISIBLE
        seekIndicator.removeCallbacks(hideSeekFeedback)
        seekIndicator.postDelayed(hideSeekFeedback, 650L)
    }

    private val hideSeekFeedback = Runnable {
        if (::seekIndicator.isInitialized) seekIndicator.visibility = View.GONE
    }

    private fun restoreNormalSpeed() {
        if (!speedBoostActive) return
        speedBoostActive = false
        player?.setPlaybackSpeed(1.0f)
        if (::speedIndicator.isInitialized) speedIndicator.visibility = View.GONE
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
        controlsHandler.removeCallbacks(hideControlsRunnable)
        if (::toolbar.isInitialized) toolbar.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        if (::closeButton.isInitialized) closeButton.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        if (!isInPictureInPictureMode && player?.isPlaying == true) scheduleControlsAutoHide()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_ORIENTATION_LOCK, orientationLock)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        controlsHandler.removeCallbacks(hideControlsRunnable)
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
        controlsHandler.removeCallbacks(hideControlsRunnable)
        restoreNormalSpeed()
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
        private const val SEEK_INTERVAL_MS = 10_000L
    }
}
