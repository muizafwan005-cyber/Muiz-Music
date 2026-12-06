
package com.muiz.music

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.Locale

private class SimpleTextWatcher(private val changed: (String) -> Unit) : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
        changed(s?.toString().orEmpty())
    }
    override fun afterTextChanged(s: Editable?) {}
}

class MainActivity : AppCompatActivity() {

    private enum class PlaybackMode {
        SHUFFLE_OFF,
        SHUFFLE_ON,
        REPEAT_ONE,
        REPEAT_ALL
    }

    private val songs = mutableListOf<Song>()
    private val visibleSongs = mutableListOf<Song>()
    private val favorites = linkedSetOf<Long>()

    private lateinit var root: LinearLayout
    private lateinit var songList: LinearLayout
    private lateinit var status: TextView
    private lateinit var search: EditText
    private lateinit var nowTitle: TextView
    private lateinit var nowArtist: TextView
    private lateinit var nowArt: ImageView
    private lateinit var playButton: Button
    private lateinit var favoriteButton: Button
    private lateinit var shuffleButton: Button
    private lateinit var progressBar: SeekBar
    private lateinit var elapsedText: TextView
    private lateinit var totalText: TextView
    private lateinit var volumeSlider: SeekBar
    private lateinit var volumeText: TextView
    private lateinit var muteButton: Button

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var playerListener: Player.Listener? = null
    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var effectSessionId = 0

    private var showFavorites = false
    private var playbackMode = PlaybackMode.SHUFFLE_OFF
    private var changingPlaybackMode = false
    private var userSeeking = false
    private var userChangingVolume = false
    private var previousVolume = 1f

    private val requestCode = 501
    private val mainHandler = Handler(Looper.getMainLooper())

    private val progressUpdater = object : Runnable {
        override fun run() {
            updateProgress()
            mainHandler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        favorites.addAll(
            getSharedPreferences(PREFS, MODE_PRIVATE)
                .getStringSet(KEY_FAVORITES, emptySet())
                ?.mapNotNull { it.toLongOrNull() }.orEmpty()
        )

        buildUi()
        connectController()

        if (hasAudioPermission()) scanSongs() else requestAudioPermission()
        requestNotificationPermission()
    }

    override fun onStart() {
        super.onStart()
        connectController()
        mainHandler.post(progressUpdater)
    }

    override fun onStop() {
        mainHandler.removeCallbacks(progressUpdater)
        controller?.let { c -> playerListener?.let(c::removeListener) }
        playerListener = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        releaseAudioEffects()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (::songList.isInitialized && hasAudioPermission()) scanSongs()
    }

    private fun connectController() {
        if (controllerFuture != null) return

        val token = SessionToken(this, ComponentName(this, MusicService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future

        future.addListener({
            try {
                val connected = future.get()
                controller = connected

                playerListener = object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        refreshNowPlaying()
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        refreshNowPlaying()
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        refreshNowPlaying()
                    }

                    override fun onRepeatModeChanged(mode: Int) {
                        syncPlaybackModeFromPlayer()
                    }

                    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                        syncPlaybackModeFromPlayer()
                    }
                }

                connected.addListener(playerListener!!)
                syncPlaybackModeFromPlayer()
                refreshNowPlaying()
                updateVolumeUi()
            } catch (e: Exception) {
                status.text = "Gagal menghubungkan pemutar: ${e.cause?.message ?: e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(10))
            setBackgroundColor(BG)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val heading = TextView(this).apply {
            text = "Muiz Music"
            textSize = 28f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }

        val favTab = Button(this).apply {
            text = "♡ Favorit"
            setOnClickListener {
                showFavorites = !showFavorites
                text = if (showFavorites) "♥ Favorit" else "♡ Favorit"
                renderSongs()
            }
        }

        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(favTab)
        root.addView(header)

        root.addView(TextView(this).apply {
            text = "OFFLINE PLAYER  •  TANPA IKLAN"
            textSize = 11f
            setTextColor(PURPLE)
            setPadding(0, dp(3), 0, dp(12))
        })

        search = EditText(this).apply {
            hint = "Cari lagu, artis, album..."
            setHintTextColor(MUTED)
            setTextColor(Color.WHITE)
            textSize = 14f
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(CARD, dp(13))
            addTextChangedListener(SimpleTextWatcher { renderSongs() })
        }

        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)))

        status = TextView(this).apply {
            text = "Memindai koleksi musik..."
            textSize = 12f
            setTextColor(PURPLE)
            setPadding(0, dp(10), 0, dp(7))
        }

        root.addView(status)

        songList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val scroll = ScrollView(this).apply {
            addView(songList)
            isFillViewport = true
        }

        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val now = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(10))
            background = rounded(Color.rgb(39, 30, 58), dp(18))
        }

        val topLine = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
        }

        nowArt = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(android.R.drawable.ic_media_play)
            background = rounded(CARD, dp(10))
        }

        topLine.addView(nowArt, LinearLayout.LayoutParams(dp(54), dp(54)))

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11), 0, 0, 0)
        }

        nowTitle = TextView(this).apply {
            text = "Belum ada lagu diputar"
            textSize = 14f
            maxLines = 1
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }

        nowArtist = TextView(this).apply {
            text = "Pilih lagu dari koleksi"
            textSize = 11f
            maxLines = 1
            setTextColor(MUTED)
        }

        info.addView(nowTitle)
        info.addView(nowArtist)
        topLine.addView(info, LinearLayout.LayoutParams(0, -2, 1f))

        val expand = Button(this).apply {
            text = "⤢"
            setOnClickListener { showFullNowPlaying() }
        }

        topLine.addView(expand)
        now.addView(topLine)

        val timeRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }

        elapsedText = TextView(this).apply {
            text = "0:00"
            textSize = 10f
            setTextColor(MUTED)
        }

        totalText = TextView(this).apply {
            text = "0:00"
            textSize = 10f
            setTextColor(MUTED)
            gravity = Gravity.END
        }

        timeRow.addView(elapsedText)

        progressBar = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    userSeeking = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    val c = controller
                    if (c != null && c.duration > 0) {
                        c.seekTo(c.duration * (progress / 1000L))
                    }
                    userSeeking = false
                }

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {}
            })
        }

        timeRow.addView(progressBar, LinearLayout.LayoutParams(0, dp(28), 1f))
        timeRow.addView(totalText)
        now.addView(timeRow)

        // Pengaturan volume pada pemutar utama.
        val volumeRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(2))
        }

        volumeText = TextView(this).apply {
            text = "VOL 100%"
            textSize = 10f
            setTextColor(MUTED)
        }

        volumeSlider = SeekBar(this).apply {
            max = 100
            progress = 100

            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    userChangingVolume = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    userChangingVolume = false
                }

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    if (fromUser) setPlayerVolume(progress)
                }
            })
        }

        muteButton = control("🔊") {
            toggleMute()
        }

        volumeRow.addView(volumeText)
        volumeRow.addView(
            volumeSlider,
            LinearLayout.LayoutParams(0, dp(30), 1f)
        )
        volumeRow.addView(muteButton)
        now.addView(volumeRow)

        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
        }

        shuffleButton = control("🔀 OFF") {
            cyclePlaybackMode()
        }

        val prev = control("⏮") {
            controller?.seekToPreviousMediaItem()
        }

        playButton = control("▶") {
            togglePlay()
        }

        val next = control("⏭") {
            controller?.seekToNextMediaItem()
        }

        favoriteButton = control("♡") {
            toggleCurrentFavorite()
        }

        listOf(
            shuffleButton,
            prev,
            playButton,
            next,
            favoriteButton
        ).forEach {
            controls.addView(it)
        }

        now.addView(controls)

        root.addView(
            now,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(10)
            }
        )

        val effects = Button(this).apply {
            text = "EQUALIZER  •  BASS BOOST"
            setOnClickListener { showEqualizer() }
        }

        root.addView(effects)
        setContentView(root)

        updateModeButton()
    }

    private fun control(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        textSize = 16f
        minWidth = dp(42)
        setPadding(dp(3), 0, dp(3), 0)
        setOnClickListener { action() }
    }

    private fun hasAudioPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        return ContextCompat.checkSelfPermission(
            this,
            permission
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestAudioPermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        ActivityCompat.requestPermissions(
            this,
            arrayOf(permission),
            requestCode
        )
    }

    private fun requestNotificationPermission() {
        if (
            Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                502
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        results: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, results)

        if (
            requestCode == this.requestCode &&
            results.firstOrNull() == PackageManager.PERMISSION_GRANTED
        ) {
            scanSongs()
        } else if (requestCode == this.requestCode) {
            status.text = "Izin audio diperlukan untuk membaca lagu."
        }
    }

    private fun scanSongs() {
        songs.clear()

        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION
        )

        try {
            contentResolver.query(
                collection,
                projection,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0",
                null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
            )?.use { cursor ->

                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durationColumn = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)

                while (cursor.moveToNext()) {
                    val songId = cursor.getLong(idColumn)

                    songs.add(
                        Song(
                            songId,
                            cursor.getString(titleColumn) ?: "Tanpa judul",
                            cursor.getString(artistColumn)
                                ?.takeIf { it != "<unknown>" }
                                ?: "Artis tidak diketahui",
                            cursor.getString(albumColumn) ?: "",
                            android.content.ContentUris.withAppendedId(
                                collection,
                                songId
                            ),
                            cursor.getLong(durationColumn)
                        )
                    )
                }
            }

            status.text = "${songs.size} lagu ditemukan • koleksi diperbarui"
            renderSongs()
            refreshNowPlaying()

        } catch (e: Exception) {
            status.text = "Gagal scan: ${e.localizedMessage}"
        }
    }

    private fun renderSongs() {
        if (!::songList.isInitialized) return

        songList.removeAllViews()

        val query = search.text?.toString()
            ?.trim()
            ?.lowercase(Locale.getDefault())
            .orEmpty()

        visibleSongs.clear()

        visibleSongs.addAll(
            songs.filter { song ->
                (!showFavorites || favorites.contains(song.id)) &&
                    (
                        query.isEmpty() ||
                            song.title.lowercase().contains(query) ||
                            song.artist.lowercase().contains(query) ||
                            song.album.lowercase().contains(query)
                        )
            }
        )

        if (visibleSongs.isEmpty()) {
            songList.addView(TextView(this).apply {
                text = when {
                    showFavorites && songs.isNotEmpty() ->
                        "Belum ada lagu favorit. Tekan ♡ pada lagu untuk menambahkannya."

                    songs.isEmpty() ->
                        "Belum ada lagu. Simpan MP3 di memori HP."

                    else ->
                        "Lagu tidak ditemukan."
                }

                setTextColor(MUTED)
                setPadding(dp(8), dp(20), dp(8), dp(20))
            })

            return
        }

        visibleSongs.forEachIndexed { index, song ->

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(5), dp(9))
                background = rounded(CARD, dp(14))
            }

            val art = ImageView(this).apply {
                setImageURI(albumArt(song.id))
                scaleType = ImageView.ScaleType.CENTER_CROP

                if (drawable == null) {
                    setImageResource(android.R.drawable.ic_media_play)
                }
            }

            row.addView(art, LinearLayout.LayoutParams(dp(48), dp(48)))

            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), 0, dp(4), 0)
                setOnClickListener { playQueue(index) }
            }

            texts.addView(TextView(this).apply {
                text = song.title
                textSize = 14f
                maxLines = 1
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            })

            texts.addView(TextView(this).apply {
                text = "${song.artist} • ${duration(song.duration)}"
                textSize = 11f
                maxLines = 1
                setTextColor(MUTED)
            })

            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))

            val isFavorite = favorites.contains(song.id)

            val addFavorite = Button(this).apply {
                text = if (isFavorite) "♥" else "♡"
                textSize = 20f
                minWidth = dp(42)
                setTextColor(if (isFavorite) PURPLE else Color.WHITE)
                setOnClickListener { toggleFavorite(song) }
            }

            row.addView(addFavorite)

            songList.addView(
                row,
                LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(7)
                }
            )
        }
    }

    private fun albumArt(id: Long): Uri {
        val albumId = contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media.ALBUM_ID),
            "${MediaStore.Audio.Media._ID}=?",
            arrayOf(id.toString()),
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else -1L
        } ?: -1L

        return Uri.parse("content://media/external/audio/albumart/$albumId")
    }

    private fun playQueue(selectedIndex: Int) {
        val c = controller ?: run {
            connectController()
            Toast.makeText(
                this,
                "Pemutar sedang disiapkan, coba lagi sebentar.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val items = visibleSongs.map { song ->
            MediaItem.Builder()
                .setUri(song.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(song.title)
                        .setArtist(song.artist)
                        .setAlbumTitle(song.album)
                        .build()
                )
                .build()
        }

        c.setMediaItems(items, selectedIndex, 0L)
        c.prepare()
        c.play()

        refreshNowPlaying()
    }

    private fun togglePlay() {
        controller?.let {
            if (it.isPlaying) it.pause() else it.play()
        }

        refreshNowPlaying()
    }

    private fun refreshNowPlaying() {
        val c = controller ?: return

        val item = c.currentMediaItem

        if (item == null) {
            nowTitle.text = "Belum ada lagu diputar"
            nowArtist.text = "Pilih lagu dari koleksi"
            nowArt.setImageResource(android.R.drawable.ic_media_play)
            playButton.text = "▶"
            favoriteButton.text = "♡"
            updateVolumeUi()
            return
        }

        nowTitle.text = item.mediaMetadata.title ?: "Muiz Music"
        nowArtist.text = item.mediaMetadata.artist ?: "Artis tidak diketahui"

        playButton.text = if (c.isPlaying) "Ⅱ" else "▶"

        val current = songs.firstOrNull {
            it.uri == item.localConfiguration?.uri
        }

        favoriteButton.text =
            if (current != null && favorites.contains(current.id)) "♥" else "♡"

        if (current != null) {
            nowArt.setImageURI(albumArt(current.id))

            if (nowArt.drawable == null) {
                nowArt.setImageResource(android.R.drawable.ic_media_play)
            }
        }

        syncPlaybackModeFromPlayer()
        updateVolumeUi()
        updateProgress()

        if (c.isPlaying) ensureAudioEffects()
    }

    private fun updateProgress() {
        val c = controller ?: return

        val duration = c.duration.takeIf { it > 0 } ?: 0L
        val position = c.currentPosition.coerceAtLeast(0L)

        if (!userSeeking) {
            progressBar.progress =
                if (duration > 0) {
                    ((position * 1000) / duration).toInt()
                } else {
                    0
                }
        }

        elapsedText.text = duration(position)
        totalText.text = duration(duration)
    }

    // =========================================================
    // VOLUME
    // =========================================================

    private fun setPlayerVolume(percent: Int) {
        val c = controller ?: return

        val safePercent = percent.coerceIn(0, 100)
        val volume = safePercent / 100f

        c.volume = volume

        if (volume > 0f) {
            previousVolume = volume
        }

        updateVolumeUi()
    }

    private fun updateVolumeUi() {
        val c = controller ?: return

        val currentVolume = c.volume.coerceIn(0f, 1f)
        val percent = (currentVolume * 100).toInt()

        if (::volumeSlider.isInitialized && !userChangingVolume) {
            volumeSlider.progress = percent
        }

        if (::volumeText.isInitialized) {
            volumeText.text = "VOL $percent%"
        }

        if (::muteButton.isInitialized) {
            muteButton.text = if (currentVolume <= 0f) "🔇" else "🔊"
        }
    }

    private fun toggleMute() {
        val c = controller ?: return

        if (c.volume > 0f) {
            previousVolume = c.volume
            c.volume = 0f
        } else {
            c.volume = previousVolume.coerceIn(0.01f, 1f)
        }

        updateVolumeUi()
    }

    // =========================================================
    // SHUFFLE DAN REPEAT DALAM SATU TOMBOL
    // =========================================================

    private fun cyclePlaybackMode() {
        val nextMode = when (playbackMode) {
            PlaybackMode.SHUFFLE_OFF -> PlaybackMode.SHUFFLE_ON
            PlaybackMode.SHUFFLE_ON -> PlaybackMode.REPEAT_ONE
            PlaybackMode.REPEAT_ONE -> PlaybackMode.REPEAT_ALL
            PlaybackMode.REPEAT_ALL -> PlaybackMode.SHUFFLE_OFF
        }

        applyPlaybackMode(nextMode)
    }

    private fun applyPlaybackMode(mode: PlaybackMode) {
        val c = controller ?: return

        changingPlaybackMode = true

        when (mode) {
            PlaybackMode.SHUFFLE_OFF -> {
                c.shuffleModeEnabled = false
                c.repeatMode = Player.REPEAT_MODE_OFF
            }

            PlaybackMode.SHUFFLE_ON -> {
                c.repeatMode = Player.REPEAT_MODE_OFF
                c.shuffleModeEnabled = true
            }

            PlaybackMode.REPEAT_ONE -> {
                c.shuffleModeEnabled = false
                c.repeatMode = Player.REPEAT_MODE_ONE
            }

            PlaybackMode.REPEAT_ALL -> {
                c.shuffleModeEnabled = false
                c.repeatMode = Player.REPEAT_MODE_ALL
            }
        }

        playbackMode = mode
        changingPlaybackMode = false

        updateModeButton()

        val message = when (mode) {
            PlaybackMode.SHUFFLE_OFF -> "Shuffle OFF • Urutan normal"
            PlaybackMode.SHUFFLE_ON -> "Shuffle ON • Lagu acak"
            PlaybackMode.REPEAT_ONE -> "Repeat 1 lagu aktif"
            PlaybackMode.REPEAT_ALL -> "Repeat semua lagu aktif"
        }

        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun syncPlaybackModeFromPlayer() {
        val c = controller ?: return

        if (changingPlaybackMode) return

        playbackMode = when {
            c.shuffleModeEnabled -> PlaybackMode.SHUFFLE_ON

            c.repeatMode == Player.REPEAT_MODE_ONE ->
                PlaybackMode.REPEAT_ONE

            c.repeatMode == Player.REPEAT_MODE_ALL ->
                PlaybackMode.REPEAT_ALL

            else -> PlaybackMode.SHUFFLE_OFF
        }

        updateModeButton()
    }

    private fun updateModeButton() {
        if (!::shuffleButton.isInitialized) return

        shuffleButton.text = when (playbackMode) {
            PlaybackMode.SHUFFLE_OFF -> "🔀 OFF"
            PlaybackMode.SHUFFLE_ON -> "🔀 ON"
            PlaybackMode.REPEAT_ONE -> "🔂 1"
            PlaybackMode.REPEAT_ALL -> "🔁 ALL"
        }
    }

    private fun toggleFavorite(song: Song) {
        if (!favorites.add(song.id)) {
            favorites.remove(song.id)
        }

        saveFavorites()
        refreshNowPlaying()
        renderSongs()
    }

    private fun toggleCurrentFavorite() {
        val uri = controller?.currentMediaItem?.localConfiguration?.uri ?: return
        val song = songs.firstOrNull { it.uri == uri } ?: return
        toggleFavorite(song)
    }

    private fun saveFavorites() {
        getSharedPreferences(PREFS, MODE_PRIVATE)
            .edit()
            .putStringSet(
                KEY_FAVORITES,
                favorites.map { it.toString() }.toSet()
            )
            .apply()
    }

    // =========================================================
    // EQUALIZER DAN BASS BOOST
    // =========================================================

    /** Create audio effects using ExoPlayer's real audio session, not session 0. */
    private fun ensureAudioEffects(): Boolean {
        val sessionId = MusicService.audioSessionId

        if (sessionId <= 0) return false

        if (effectSessionId == sessionId && equalizer != null) {
            return true
        }

        releaseAudioEffects()

        return try {
            equalizer = Equalizer(0, sessionId).apply {
                enabled = true
            }

            bassBoost = BassBoost(0, sessionId).apply {
                enabled = true
            }

            effectSessionId = sessionId
            true

        } catch (e: Exception) {
            releaseAudioEffects()

            Toast.makeText(
                this,
                "Efek audio tidak didukung perangkat ini: ${e.localizedMessage}",
                Toast.LENGTH_LONG
            ).show()

            false
        }
    }

    private fun releaseAudioEffects() {
        try {
            equalizer?.release()
        } catch (_: Exception) {}

        try {
            bassBoost?.release()
        } catch (_: Exception) {}

        equalizer = null
        bassBoost = null
        effectSessionId = 0
    }

    private fun showEqualizer() {
        val c = controller

        if (c?.currentMediaItem == null) {
            Toast.makeText(
                this,
                "Pilih dan putar lagu terlebih dahulu.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (!ensureAudioEffects()) {
            mainHandler.postDelayed({
                if (!isFinishing && ensureAudioEffects()) {
                    showEqualizerDialog()
                } else if (!isFinishing) {
                    Toast.makeText(
                        this,
                        "Sesi audio belum siap. Coba buka Equalizer lagi saat lagu berjalan.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }, 350)

            return
        }

        showEqualizerDialog()
    }

    private fun showEqualizerDialog() {
        val eq = equalizer ?: return
        val bassEffect = bassBoost

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }

        val scroll = ScrollView(this).apply {
            addView(content)
        }

        content.addView(TextView(this).apply {
            text = "BASS BOOST"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })

        val bassLabel = TextView(this).apply {
            setTextColor(MUTED)
            textSize = 11f
        }

        content.addView(bassLabel)

        val bassSlider = SeekBar(this).apply {
            max = 1000

            progress = try {
                bassEffect?.roundedStrength?.toInt() ?: 0
            } catch (_: Exception) {
                0
            }

            bassLabel.text = "Kekuatan bass: ${progress / 10}%"

            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    if (fromUser) {
                        try {
                            bassEffect?.setStrength(progress.toShort())
                            bassEffect?.enabled = true
                            bassLabel.text = "Kekuatan bass: ${progress / 10}%"
                        } catch (_: Exception) {}
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }

        content.addView(bassSlider)

        content.addView(TextView(this).apply {
            text = "EQUALIZER"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(12), 0, dp(3))
        })

        val range = eq.bandLevelRange
        val bandCount = eq.numberOfBands.toInt()

        for (bandIndex in 0 until bandCount) {
            val band = bandIndex.toShort()

            val frequency = try {
                eq.getCenterFreq(band) / 1000
            } catch (_: Exception) {
                0
            }

            val label = TextView(this).apply {
                text = "$frequency Hz"
                textSize = 11f
                setTextColor(MUTED)
            }

            content.addView(label)

            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()

            val slider = SeekBar(this).apply {
                max = (maxLevel - minLevel).coerceAtLeast(1)

                progress = try {
                    (eq.getBandLevel(band).toInt() - minLevel)
                        .coerceIn(0, max)
                } catch (_: Exception) {
                    max / 2
                }

                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        seekBar: SeekBar?,
                        progress: Int,
                        fromUser: Boolean
                    ) {
                        if (fromUser) {
                            try {
                                eq.setBandLevel(
                                    band,
                                    (progress + minLevel).toShort()
                                )
                                eq.enabled = true
                            } catch (_: Exception) {}
                        }
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }

            content.addView(slider)
        }

        android.app.AlertDialog.Builder(this)
            .setTitle("Equalizer & Bass Boost")
            .setView(scroll)
            .setPositiveButton("Selesai", null)
            .setNeutralButton("Matikan efek", null)
            .show()
            .apply {
                getButton(android.app.AlertDialog.BUTTON_NEUTRAL)
                    .setOnClickListener {
                        try {
                            eq.enabled = false
                        } catch (_: Exception) {}

                        try {
                            bassEffect?.enabled = false
                        } catch (_: Exception) {}

                        Toast.makeText(
                            this@MainActivity,
                            "Equalizer dan Bass Boost dimatikan",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
            }
    }

    // =========================================================
    // FULL NOW PLAYING
    // =========================================================

    private fun showFullNowPlaying() {
        val c = controller
        val item = c?.currentMediaItem

        if (c == null || item == null) {
            Toast.makeText(
                this,
                "Belum ada lagu yang diputar.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(12), dp(22), dp(8))
        }

        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(android.R.drawable.ic_media_play)

            val current = songs.firstOrNull {
                it.uri == item.localConfiguration?.uri
            }

            if (current != null) {
                setImageURI(albumArt(current.id))
            }
        }

        panel.addView(art, LinearLayout.LayoutParams(dp(250), dp(250)))

        panel.addView(TextView(this).apply {
            text = item.mediaMetadata.title ?: "Muiz Music"
            textSize = 20f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(18), 0, dp(3))
        })

        panel.addView(TextView(this).apply {
            text = item.mediaMetadata.artist ?: "Artis tidak diketahui"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(MUTED)
        })

        val seek = SeekBar(this).apply {
            max = 1000

            progress = if (c.duration > 0) {
                (c.currentPosition * 1000 / c.duration).toInt()
            } else {
                0
            }

            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (c.duration > 0) {
                        c.seekTo(c.duration * (progress / 1000L))
                    }
                }

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {}
            })
        }

        panel.addView(
            seek,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(18)
            }
        )

        // Volume pada tampilan Now Playing.
        val fullVolumeLabel = TextView(this).apply {
            text = "Volume ${(c.volume * 100).toInt()}%"
            textSize = 12f
            setTextColor(MUTED)
            gravity = Gravity.START
        }

        panel.addView(
            fullVolumeLabel,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(12)
            }
        )

        val fullVolumeSlider = SeekBar(this).apply {
            max = 100
            progress = (c.volume * 100).toInt()

            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                override fun onStopTrackingTouch(seekBar: SeekBar?) {}

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    if (fromUser) {
                        setPlayerVolume(progress)
                        fullVolumeLabel.text = "Volume $progress%"
                    }
                }
            })
        }

        panel.addView(fullVolumeSlider)

        val fullMute = Button(this).apply {
            text = if (c.volume <= 0f) "🔇 Mute" else "🔊 Mute"
            setOnClickListener {
                toggleMute()

                fullVolumeSlider.progress = (c.volume * 100).toInt()
                text = if (c.volume <= 0f) "🔇 Mute" else "🔊 Mute"
                fullVolumeLabel.text = "Volume ${(c.volume * 100).toInt()}%"
            }
        }

        panel.addView(fullMute)

        val buttons = LinearLayout(this).apply {
            gravity = Gravity.CENTER
        }

        buttons.addView(control("⏮") {
            c.seekToPreviousMediaItem()
        })

        buttons.addView(control(if (c.isPlaying) "Ⅱ" else "▶") {
            if (c.isPlaying) c.pause() else c.play()
        })

        buttons.addView(control("⏭") {
            c.seekToNextMediaItem()
        })

        panel.addView(buttons)

        android.app.AlertDialog.Builder(this)
            .setTitle("NOW PLAYING")
            .setView(panel)
            .setPositiveButton("Tutup", null)
            .show()
    }

    private fun duration(ms: Long): String {
        if (ms <= 0) return "0:00"

        return "%d:%02d".format(
            ms / 60000,
            (ms / 1000) % 60
        )
    }

    private fun rounded(color: Int, radius: Int) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius.toFloat()
        }

    private fun dp(value: Int) =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFS = "muiz_music"
        private const val KEY_FAVORITES = "favorites"

        private const val BG = 0xFF101014.toInt()
        private const val CARD = 0xFF1D1D25.toInt()
        private const val MUTED = 0xFFA0A0AE.toInt()
        private const val PURPLE = 0xFFBEA0FF.toInt()
    }
}
