package com.muiz.music

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.audiofx.Equalizer
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.Locale

private class SimpleTextWatcher(val changed: (String) -> Unit) : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
        changed(s?.toString().orEmpty())
    }
    override fun afterTextChanged(s: Editable?) {}
}

class MainActivity : AppCompatActivity() {
    private val songs = mutableListOf<Song>()
    private val visibleSongs = mutableListOf<Song>()
    private val favorites = linkedSetOf<Long>()
    private lateinit var root: LinearLayout
    private lateinit var songList: LinearLayout
    private lateinit var status: TextView
    private lateinit var search: EditText
    private lateinit var nowTitle: TextView
    private lateinit var nowArtist: TextView
    private lateinit var playButton: Button
    private lateinit var favoriteButton: Button
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private var equalizer: Equalizer? = null
    private var showFavorites = false
    private var repeatMode = 0
    private var shuffle = false
    private val requestCode = 501

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        favorites.addAll(getSharedPreferences("muiz_music", MODE_PRIVATE)
            .getStringSet("favorites", emptySet())!!.mapNotNull { it.toLongOrNull() })
        buildUi()
        connectController()
        if (hasAudioPermission()) scanSongs() else requestAudioPermission()
        requestNotificationPermission()
    }

    override fun onStart() { super.onStart(); connectController() }

    override fun onStop() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        equalizer?.release()
        equalizer = null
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
                controller = future.get()
                refreshNowPlaying()
            } catch (e: Exception) {
                status.text = "Gagal menghubungkan pemutar: ${e.cause?.message ?: e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(12))
            setBackgroundColor(BG)
        }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val heading = TextView(this).apply {
            text = "Muiz Music"; textSize = 28f; setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        val favTab = Button(this).apply {
            text = "♡"; setOnClickListener {
                showFavorites = !showFavorites
                text = if (showFavorites) "♥" else "♡"
                renderSongs()
            }
        }
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(favTab)
        root.addView(header)
        root.addView(TextView(this).apply {
            text = "OFFLINE PLAYER  •  TANPA IKLAN"; textSize = 11f
            setTextColor(PURPLE); setPadding(0, dp(3), 0, dp(14))
        })
        search = EditText(this).apply {
            hint = "Cari lagu, artis, album..."
            setHintTextColor(MUTED); setTextColor(Color.WHITE); textSize = 14f
            setSingleLine(true); imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(dp(14), 0, dp(14), 0)
            background = rounded(CARD, dp(13))
            addTextChangedListener(SimpleTextWatcher { renderSongs() })
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(48)))
        status = TextView(this).apply {
            text = "Memindai koleksi musik..."; textSize = 12f
            setTextColor(PURPLE); setPadding(0, dp(12), 0, dp(8))
        }
        root.addView(status)
        songList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(songList); isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val now = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(10))
            background = rounded(Color.rgb(39, 30, 58), dp(18))
        }
        nowTitle = TextView(this).apply {
            text = "Belum ada lagu diputar"; textSize = 15f
            setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        }
        nowArtist = TextView(this).apply { text = "Pilih lagu dari koleksi"; textSize = 12f; setTextColor(MUTED) }
        now.addView(nowTitle); now.addView(nowArtist)
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        val prev = control("⏮") { controller?.seekToPreviousMediaItem() }
        playButton = control("▶") { togglePlay() }
        val next = control("⏭") { controller?.seekToNextMediaItem() }
        favoriteButton = control("♡") { toggleCurrentFavorite() }
        val shuffleButton = control("🔀") {
            shuffle = !shuffle; controller?.shuffleModeEnabled = shuffle
            Toast.makeText(this, if (shuffle) "Shuffle aktif" else "Shuffle nonaktif", Toast.LENGTH_SHORT).show()
        }
        val repeatButton = control("↻") {
            repeatMode = (repeatMode + 1) % 3
            controller?.repeatMode = when (repeatMode) { 1 -> androidx.media3.common.Player.REPEAT_MODE_ONE; 2 -> androidx.media3.common.Player.REPEAT_MODE_ALL; else -> androidx.media3.common.Player.REPEAT_MODE_OFF }
            Toast.makeText(this, listOf("Repeat mati", "Ulangi lagu", "Ulangi daftar")[repeatMode], Toast.LENGTH_SHORT).show()
        }
        listOf(shuffleButton, prev, playButton, next, favoriteButton, repeatButton).forEach { controls.addView(it) }
        now.addView(controls)
        root.addView(now, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val tools = Button(this).apply { text = "EQUALIZER & BASS"; setOnClickListener { showEqualizer() } }
        root.addView(tools)
        setContentView(root)
    }

    private fun control(label: String, action: () -> Unit) = Button(this).apply {
        text = label; textSize = 16f; minWidth = dp(42); setPadding(dp(3), 0, dp(3), 0)
        setOnClickListener { action() }
    }

    private fun hasAudioPermission(): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestAudioPermission() {
        val p = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        ActivityCompat.requestPermissions(this, arrayOf(p), requestCode)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 502)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == this.requestCode && results.firstOrNull() == PackageManager.PERMISSION_GRANTED) scanSongs()
        else if (requestCode == this.requestCode) status.text = "Izin audio diperlukan untuk membaca lagu."
    }

    private fun scanSongs() {
        songs.clear()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.ALBUM_ID)
        try {
            contentResolver.query(collection, projection,
                "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC")?.use { c ->
                val id = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val title = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artist = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val album = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val duration = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                while (c.moveToNext()) {
                    val songId = c.getLong(id)
                    songs.add(Song(songId, c.getString(title) ?: "Tanpa judul",
                        c.getString(artist)?.takeIf { it != "<unknown>" } ?: "Artis tidak diketahui",
                        c.getString(album) ?: "", android.content.ContentUris.withAppendedId(collection, songId),
                        c.getLong(duration)))
                }
            }
            status.text = "${songs.size} lagu ditemukan • diperbarui otomatis saat aplikasi dibuka"
            renderSongs()
        } catch (e: Exception) {
            status.text = "Gagal scan: ${e.localizedMessage}"
        }
    }

    private fun renderSongs() {
        if (!::songList.isInitialized) return
        songList.removeAllViews()
        val query = search.text?.toString()?.trim()?.lowercase(Locale.getDefault()).orEmpty()
        visibleSongs.clear()
        visibleSongs.addAll(songs.filter {
            (!showFavorites || favorites.contains(it.id)) &&
                (query.isEmpty() || it.title.lowercase().contains(query) ||
                 it.artist.lowercase().contains(query) || it.album.lowercase().contains(query))
        })
        if (visibleSongs.isEmpty()) {
            songList.addView(TextView(this).apply {
                text = if (songs.isEmpty()) "Belum ada lagu. Simpan MP3 di memori HP." else "Lagu tidak ditemukan."
                setTextColor(MUTED); setPadding(dp(8), dp(20), dp(8), dp(20))
            }); return
        }
        visibleSongs.forEachIndexed { index, song ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(12), dp(12), dp(12)); background = rounded(CARD, dp(14))
                setOnClickListener { playQueue(index) }
            }
            val art = ImageView(this).apply {
                setImageURI(albumArt(song.id)); scaleType = ImageView.ScaleType.CENTER_CROP
                if (drawable == null) setImageResource(android.R.drawable.ic_media_play)
            }
            row.addView(art, LinearLayout.LayoutParams(dp(48), dp(48)))
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0) }
            texts.addView(TextView(this).apply {
                text = song.title; textSize = 14f; maxLines = 1; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            })
            texts.addView(TextView(this).apply {
                text = "${song.artist} • ${duration(song.duration)}"; textSize = 11f; maxLines = 1; setTextColor(MUTED)
            })
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
            val params = LinearLayout.LayoutParams(-1, -2); params.bottomMargin = dp(8)
            songList.addView(row, params)
        }
    }

    private fun albumArt(id: Long): Uri = Uri.parse("content://media/external/audio/albumart/${
        songs.firstOrNull { it.id == id }?.let { song ->
            // Resolve album ID from MediaStore for this track.
            val c = contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Audio.Media.ALBUM_ID), "${MediaStore.Audio.Media._ID}=?", arrayOf(id.toString()), null)
            c?.use { if (it.moveToFirst()) it.getLong(0) else -1L } ?: -1L
        } ?: -1L}")

    private fun playQueue(selectedIndex: Int) {
        val c = controller ?: run { connectController(); Toast.makeText(this, "Pemutar sedang disiapkan, coba lagi sebentar.", Toast.LENGTH_SHORT).show(); return }
        val items = visibleSongs.map { song ->
            MediaItem.Builder().setUri(song.uri).setMediaMetadata(
                MediaMetadata.Builder().setTitle(song.title).setArtist(song.artist)
                    .setAlbumTitle(song.album).build()
            ).build()
        }
        c.setMediaItems(items, selectedIndex, 0L)
        c.prepare()
        c.play()
        refreshNowPlaying()
    }

    private fun togglePlay() {
        controller?.let { if (it.isPlaying) it.pause() else it.play() }
        refreshNowPlaying()
    }

    private fun refreshNowPlaying() {
        val c = controller ?: return
        val item = c.currentMediaItem ?: return
        nowTitle.text = item.mediaMetadata.title ?: "Muiz Music"
        nowArtist.text = item.mediaMetadata.artist ?: "Artis tidak diketahui"
        playButton.text = if (c.isPlaying) "Ⅱ" else "▶"
        val current = songs.firstOrNull { it.uri == item.localConfiguration?.uri }
        favoriteButton.text = if (current != null && favorites.contains(current.id)) "♥" else "♡"
        if (equalizer == null) {
            try { equalizer = Equalizer(0, 0) } catch (_: Exception) { }
        }
    }

    private fun toggleCurrentFavorite() {
        val uri = controller?.currentMediaItem?.localConfiguration?.uri ?: return
        val song = songs.firstOrNull { it.uri == uri } ?: return
        if (!favorites.add(song.id)) favorites.remove(song.id)
        getSharedPreferences("muiz_music", MODE_PRIVATE).edit()
            .putStringSet("favorites", favorites.map { it.toString() }.toSet()).apply()
        refreshNowPlaying()
        renderSongs()
    }

    private fun showEqualizer() {
        val eq = equalizer ?: run {
            Toast.makeText(this, "Putar lagu terlebih dahulu untuk mengaktifkan equalizer.", Toast.LENGTH_LONG).show()
            return
        }
        val bands = eq.numberOfBands.toInt()
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val bass = SeekBar(this).apply {
            max = 1000
            progress = try { eq.getBandLevel(0).toInt() - eq.bandLevelRange[0] } catch (_: Exception) { 500 }
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) try { eq.setBandLevel(0, (p + eq.bandLevelRange[0]).toShort()) } catch (_: Exception) {}
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        layout.addView(TextView(this).apply { text = "Bass / Equalizer"; setTextColor(Color.WHITE) })
        layout.addView(bass)
        for (band in 1 until bands) {
            val seek = SeekBar(this).apply {
                max = 1000
                progress = try { eq.getBandLevel(band.toShort()).toInt() - eq.bandLevelRange[0] } catch (_: Exception) { 500 }
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) try { eq.setBandLevel(band.toShort(), (p + eq.bandLevelRange[0]).toShort()) } catch (_: Exception) {}
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }
            layout.addView(TextView(this).apply { text = "${eq.getCenterFreq(band.toShort()) / 1000} Hz"; setTextColor(Color.LTGRAY) })
            layout.addView(seek)
        }
        android.app.AlertDialog.Builder(this).setTitle("Equalizer & Bass Boost")
            .setView(layout).setPositiveButton("Selesai", null).show()
    }

    private fun duration(ms: Long): String = "%d:%02d".format(ms / 60000, (ms / 1000) % 60)
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val BG = 0xFF101014.toInt()
        private const val CARD = 0xFF1D1D25.toInt()
        private const val MUTED = 0xFFA0A0AE.toInt()
        private const val PURPLE = 0xFFBEA0FF.toInt()
    }
}
