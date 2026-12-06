
package com.muiz.music

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.app.Dialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.ColorDrawable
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

    // Kontrol khusus halaman Now Playing layar penuh.
    private var nowPlayingDialog: Dialog? = null
    private var fullTitle: TextView? = null
    private var fullArtist: TextView? = null
    private var fullArt: ImageView? = null
    private var fullPlayButton: Button? = null
    private var fullFavoriteButton: Button? = null
    private var fullModeButton: Button? = null
    private var fullSeek: SeekBar? = null
    private var fullElapsed: TextView? = null
    private var fullTotal: TextView? = null
    private var fullVolumeSlider: SeekBar? = null
    private var fullVolumeLabel: TextView? = null
    private var fullMuteButton: Button? = null
    private var fullUserSeeking = false

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var playerListener: Player.Listener? = null

    private var showFavorites = false
    private var playbackMode = PlaybackMode.SHUFFLE_OFF
    private var changingPlaybackMode = false
    private var userSeeking = false
    private var userChangingVolume = false
    private var previousVolume = 1f
    private var pendingExternalUri: Uri? = null
    private var pendingExternalTitle: String = ""
    private var pendingExternalArtist: String = ""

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
        pendingExternalUri = intent.getStringExtra(EXTRA_MEDIA_URI)?.let { Uri.parse(it) }
        pendingExternalTitle = intent.getStringExtra(EXTRA_MEDIA_TITLE).orEmpty()
        pendingExternalArtist = intent.getStringExtra(EXTRA_MEDIA_ARTIST).orEmpty()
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
                playPendingExternalMedia()
            } catch (e: Exception) {
                status.text = "Gagal menghubungkan pemutar: ${e.cause?.message ?: e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingExternalUri = intent.getStringExtra(EXTRA_MEDIA_URI)?.let { Uri.parse(it) }
        pendingExternalTitle = intent.getStringExtra(EXTRA_MEDIA_TITLE).orEmpty()
        pendingExternalArtist = intent.getStringExtra(EXTRA_MEDIA_ARTIST).orEmpty()
        playPendingExternalMedia()
    }

    private fun playPendingExternalMedia() {
        val uri = pendingExternalUri ?: return
        val c = controller ?: return
        val item = MediaItem.Builder()
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(pendingExternalTitle.ifBlank { "Musik" })
                    .setArtist(pendingExternalArtist.ifBlank { "Artis tidak diketahui" })
                    .build()
            )
            .build()
        pendingExternalUri = null
        c.setMediaItem(item)
        c.prepare()
        c.play()
        refreshNowPlaying()
        mainHandler.postDelayed({ showFullNowPlaying() }, 350)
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
        val libraryButton = Button(this).apply {
            text = "▣ VIDEO / FOLDER"
            textSize = 10f
            setPadding(dp(5), 0, dp(5), 0)
            setOnClickListener {
                startActivity(Intent(this@MainActivity, MediaLibraryActivity::class.java))
            }
        }
        header.addView(libraryButton)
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

        // Kontrol pemutaran dipusatkan di halaman Now Playing layar penuh.
        // Komponen mini di atas tetap dibuat untuk menjaga sinkronisasi state lama,
        // tetapi tidak ditampilkan pada halaman daftar lagu.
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

            texts.setOnClickListener { playQueue(index) }
            row.setOnClickListener { playQueue(index) }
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
        showFullNowPlaying()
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
        updateFullNowPlaying()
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

        fullElapsed?.text = duration(position)
        fullTotal?.text = duration(duration)

        fullSeek?.let { seek ->
            if (!fullUserSeeking) {
                seek.progress = if (duration > 0) {
                    ((position * 1000) / duration).toInt()
                } else {
                    0
                }
            }
        }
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

        fullVolumeSlider?.let { slider ->
            if (!slider.isPressed) slider.progress = percent
        }
        fullVolumeLabel?.text = "VOLUME  $percent%"
        fullMuteButton?.text = if (currentVolume <= 0f) "🔇" else "🔊"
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

        val label = when (playbackMode) {
            PlaybackMode.SHUFFLE_OFF -> "🔀  SHUFFLE OFF"
            PlaybackMode.SHUFFLE_ON -> "🔀  SHUFFLE ON"
            PlaybackMode.REPEAT_ONE -> "🔂  REPEAT ONE"
            PlaybackMode.REPEAT_ALL -> "🔁  REPEAT ALL"
        }

        shuffleButton.text = label
        fullModeButton?.text = label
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
    // Efek audio dikelola oleh MusicService.
    // Pengaturan disimpan otomatis.
    // =========================================================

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

        val service = MusicService.instance

        if (service == null || !service.ensureAudioEffects()) {
            mainHandler.postDelayed({
                if (isFinishing) return@postDelayed

                val retryService = MusicService.instance

                if (
                    retryService != null &&
                    retryService.ensureAudioEffects()
                ) {
                    showEqualizerDialog()
                } else {
                    Toast.makeText(
                        this,
                        "Sesi audio belum siap. Coba lagi saat lagu berjalan.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }, 500)

            return
        }

        showEqualizerDialog()
    }

    private fun showEqualizerDialog() {
        val service = MusicService.instance ?: return

        if (!service.ensureAudioEffects()) return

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
            progress = service.getBassStrength()

            bassLabel.text = "Kekuatan bass: ${progress / 10}%"

            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        seekBar: SeekBar?,
                        progress: Int,
                        fromUser: Boolean
                    ) {
                        if (fromUser) {
                            service.setBassStrength(progress)
                            bassLabel.text =
                                "Kekuatan bass: ${progress / 10}%"
                        }
                    }

                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                }
            )
        }

        content.addView(bassSlider)

        content.addView(TextView(this).apply {
            text = "EQUALIZER"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(12), 0, dp(3))
        })

        val range = service.getEqualizerBandRange()
        val bandCount = service.getEqualizerBandCount()

        for (bandIndex in 0 until bandCount) {
            val frequency = service.getEqualizerFrequency(bandIndex)

            content.addView(TextView(this).apply {
                text = "$frequency Hz"
                textSize = 11f
                setTextColor(MUTED)
            })

            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()

            val slider = SeekBar(this).apply {
                max = (maxLevel - minLevel).coerceAtLeast(1)

                progress = (
                    service.getEqualizerBandLevel(bandIndex) - minLevel
                ).coerceIn(0, max)

                setOnSeekBarChangeListener(
                    object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(
                            seekBar: SeekBar?,
                            progress: Int,
                            fromUser: Boolean
                        ) {
                            if (fromUser) {
                                service.setEqualizerBandLevel(
                                    bandIndex,
                                    progress + minLevel
                                )
                            }
                        }

                        override fun onStartTrackingTouch(seekBar: SeekBar?) {}

                        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                    }
                )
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
                        service.disableAudioEffects()

                        Toast.makeText(
                            this@MainActivity,
                            "Equalizer dan Bass Boost dimatikan",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
            }
    }

    // =========================================================
    // FULL SCREEN NOW PLAYING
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

        if (nowPlayingDialog?.isShowing == true) {
            updateFullNowPlaying()
            return
        }

        val dialog = Dialog(this)
        nowPlayingDialog = dialog

        val screen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    0xFF24183D.toInt(),
                    0xFF11121D.toInt(),
                    BG
                )
            )
        }

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(screen)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }

        val listButton = Button(this).apply {
            text = "☰"
            textSize = 21f
            setTextColor(Color.WHITE)
            background = rounded(0xFF33264D.toInt(), dp(14))
            setOnClickListener {
                dialog.dismiss()
            }
        }

        header.addView(listButton, LinearLayout.LayoutParams(dp(52), dp(46)))

        val headerTitle = TextView(this).apply {
            text = "NOW PLAYING"
            textSize = 13f
            letterSpacing = 0.18f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(0xFFD8C8FF.toInt())
        }

        header.addView(headerTitle, LinearLayout.LayoutParams(0, -2, 1f))

        val headerSpacer = TextView(this).apply { text = " " }
        header.addView(headerSpacer, LinearLayout.LayoutParams(dp(52), dp(46)))
        screen.addView(header)

        val artFrame = FrameLayout(this).apply {
            background = rounded(0xFF29213A.toInt(), dp(26))
            clipToOutline = true
            elevation = dp(12).toFloat()
        }

        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(android.R.drawable.ic_media_play)
        }

        artFrame.addView(
            art,
            FrameLayout.LayoutParams(-1, -1)
        )

        val artSize = minOf(
            resources.displayMetrics.widthPixels - dp(72),
            dp(330)
        )

        screen.addView(
            artFrame,
            LinearLayout.LayoutParams(artSize, artSize).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(25)
            }
        )
        fullArt = art

        val title = TextView(this).apply {
            text = item.mediaMetadata.title ?: "Muiz Music"
            textSize = 23f
            gravity = Gravity.CENTER
            maxLines = 2
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        fullTitle = title
        screen.addView(title)

        val artist = TextView(this).apply {
            text = item.mediaMetadata.artist ?: "Artis tidak diketahui"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFFB8B0C9.toInt())
            setPadding(0, dp(6), 0, dp(18))
        }
        fullArtist = artist
        screen.addView(artist)

        val timeRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
        }

        val elapsed = TextView(this).apply {
            text = "0:00"
            textSize = 11f
            setTextColor(0xFFB8B0C9.toInt())
        }
        fullElapsed = elapsed

        val total = TextView(this).apply {
            text = "0:00"
            textSize = 11f
            gravity = Gravity.END
            setTextColor(0xFFB8B0C9.toInt())
        }
        fullTotal = total

        timeRow.addView(elapsed)
        timeRow.addView(total, LinearLayout.LayoutParams(0, -2, 1f))
        screen.addView(timeRow)

        val seek = SeekBar(this).apply {
            max = 1000
            progress = if (c.duration > 0) {
                (c.currentPosition * 1000 / c.duration).toInt()
            } else {
                0
            }

            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    fullUserSeeking = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    if (c.duration > 0) {
                        c.seekTo(c.duration * (progress / 1000L))
                    }
                    fullUserSeeking = false
                }

                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {}
            })
        }
        fullSeek = seek
        screen.addView(
            seek,
            LinearLayout.LayoutParams(-1, dp(38))
        )

        val modeButton = Button(this).apply {
            textSize = 11f
            setTextColor(0xFFE4D8FF.toInt())
            background = rounded(0xFF33264D.toInt(), dp(18))
            setPadding(dp(14), 0, dp(14), 0)
            setOnClickListener { cyclePlaybackMode() }
        }
        fullModeButton = modeButton
        screen.addView(
            modeButton,
            LinearLayout.LayoutParams(-2, dp(42)).apply {
                gravity = Gravity.CENTER
                topMargin = dp(8)
                bottomMargin = dp(12)
            }
        )

        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
        }

        val previous = control("⏮") {
            c.seekToPreviousMediaItem()
        }
        val play = control(if (c.isPlaying) "Ⅱ" else "▶") {
            if (c.isPlaying) c.pause() else c.play()
            updateFullNowPlaying()
        }.apply {
            textSize = 25f
            setTextColor(Color.WHITE)
            background = rounded(0xFF8054D8.toInt(), dp(30))
        }
        val next = control("⏭") {
            c.seekToNextMediaItem()
        }
        val favorite = control("♡") {
            toggleCurrentFavorite()
            updateFullNowPlaying()
        }.apply {
            textSize = 22f
        }

        fullPlayButton = play
        fullFavoriteButton = favorite

        listOf(previous, play, next, favorite).forEachIndexed { index, button ->
            val size = if (index == 1) dp(66) else dp(52)
            controls.addView(
                button,
                LinearLayout.LayoutParams(size, size).apply {
                    leftMargin = dp(5)
                    rightMargin = dp(5)
                }
            )
        }
        screen.addView(
            controls,
            LinearLayout.LayoutParams(-1, dp(72)).apply {
                bottomMargin = dp(15)
            }
        )

        val effectsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val equalizerButton = Button(this).apply {
            text = "♫  EQUALIZER"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = rounded(0xFF30283F.toInt(), dp(15))
            setOnClickListener { showEqualizer() }
        }

        val bassButton = Button(this).apply {
            text = "〰  BASS BOOST"
            textSize = 12f
            setTextColor(Color.WHITE)
            background = rounded(0xFF30283F.toInt(), dp(15))
            setOnClickListener { showEqualizer() }
        }

        effectsRow.addView(
            equalizerButton,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                rightMargin = dp(5)
            }
        )
        effectsRow.addView(
            bassButton,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                leftMargin = dp(5)
            }
        )
        screen.addView(effectsRow)

        val volumeLabel = TextView(this).apply {
            text = "VOLUME  ${(c.volume * 100).toInt()}%"
            textSize = 11f
            setTextColor(0xFFB8B0C9.toInt())
            setPadding(0, dp(15), 0, 0)
        }
        fullVolumeLabel = volumeLabel
        screen.addView(volumeLabel)

        val volumeRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
        }

        val mute = control(if (c.volume <= 0f) "🔇" else "🔊") {
            toggleMute()
        }
        fullMuteButton = mute

        val volumeSlider = SeekBar(this).apply {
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
                    if (fromUser) setPlayerVolume(progress)
                }
            })
        }
        fullVolumeSlider = volumeSlider

        volumeRow.addView(
            volumeSlider,
            LinearLayout.LayoutParams(0, dp(42), 1f)
        )
        volumeRow.addView(mute)
        screen.addView(volumeRow)

        dialog.setContentView(scroll)
        dialog.setOnDismissListener {
            if (nowPlayingDialog === dialog) {
                nowPlayingDialog = null
                fullTitle = null
                fullArtist = null
                fullArt = null
                fullPlayButton = null
                fullFavoriteButton = null
                fullModeButton = null
                fullSeek = null
                fullElapsed = null
                fullTotal = null
                fullVolumeSlider = null
                fullVolumeLabel = null
                fullMuteButton = null
                fullUserSeeking = false
            }
        }

        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(BG))
            setLayout(
                android.view.WindowManager.LayoutParams.MATCH_PARENT,
                android.view.WindowManager.LayoutParams.MATCH_PARENT
            )
            setDimAmount(0.96f)
        }

        updateModeButton()
        updateFullNowPlaying()
        updateProgress()
        updateVolumeUi()
    }

    private fun updateFullNowPlaying() {
        val c = controller ?: return
        val item = c.currentMediaItem ?: return

        fullTitle?.text = item.mediaMetadata.title ?: "Muiz Music"
        fullArtist?.text = item.mediaMetadata.artist ?: "Artis tidak diketahui"
        fullPlayButton?.text = if (c.isPlaying) "Ⅱ" else "▶"

        val current = songs.firstOrNull {
            it.uri == item.localConfiguration?.uri
        }

        fullFavoriteButton?.let { button ->
            val isFavorite = current != null && favorites.contains(current.id)
            button.text = if (isFavorite) "♥" else "♡"
            button.setTextColor(if (isFavorite) PURPLE else Color.WHITE)
        }

        if (current != null) {
            fullArt?.setImageURI(albumArt(current.id))
            if (fullArt?.drawable == null) {
                fullArt?.setImageResource(android.R.drawable.ic_media_play)
            }
        }

        updateModeButton()
        updateProgress()
        updateVolumeUi()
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
        const val EXTRA_MEDIA_URI = "external_media_uri"
        const val EXTRA_MEDIA_TITLE = "external_media_title"
        const val EXTRA_MEDIA_ARTIST = "external_media_artist"
        private const val PREFS = "muiz_music"
        private const val KEY_FAVORITES = "favorites"

        private const val BG = 0xFF101014.toInt()
        private const val CARD = 0xFF1D1D25.toInt()
        private const val MUTED = 0xFFA0A0AE.toInt()
        private const val PURPLE = 0xFFBEA0FF.toInt()
    }
}
