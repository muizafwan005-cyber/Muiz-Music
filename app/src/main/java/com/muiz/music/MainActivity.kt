package com.muiz.music

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.PermissionChecker
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable

class MainActivity : AppCompatActivity() {
    private lateinit var list: LinearLayout
    private lateinit var count: TextView
    private val songs = mutableListOf<Song>()
    private val requestCode = 501

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.rgb(16, 16, 20)
        window.navigationBarColor = Color.rgb(16, 16, 20)
        buildScreen()
        if (hasAudioPermission()) loadSongs() else requestAudioPermission()
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized && hasAudioPermission()) loadSongs()
    }

    private fun buildScreen() {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(12))
            setBackgroundColor(Color.rgb(16, 16, 20))
        }
        val heading = TextView(this).apply {
            text = "Muiz Music"
            textSize = 29f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        val subtitle = TextView(this).apply {
            text = "Musik lokal • Offline • Tanpa iklan"
            textSize = 14f
            setTextColor(Color.rgb(166, 166, 178))
            setPadding(0, dp(4), 0, dp(18))
        }
        count = TextView(this).apply {
            text = "Memindai lagu..."
            textSize = 13f
            setTextColor(Color.rgb(190, 160, 255))
            setPadding(0, 0, 0, dp(12))
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = android.widget.ScrollView(this).apply {
            addView(list)
            isFillViewport = true
        }
        page.addView(heading)
        page.addView(subtitle)
        page.addView(count)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(page)
    }

    private fun hasAudioPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= 33)
            Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestAudioPermission() {
        val permission = if (Build.VERSION.SDK_INT >= 33)
            Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        ActivityCompat.requestPermissions(this, arrayOf(permission), requestCode)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == this.requestCode && grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) loadSongs()
        else count.text = "Izin akses audio diperlukan untuk menampilkan lagu."
    }

    private fun loadSongs() {
        songs.clear()
        list.removeAllViews()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION
        )
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sort = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"
        try {
            contentResolver.query(collection, projection, selection, null, sort)?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val uri = android.content.ContentUris.withAppendedId(collection, id)
                    songs.add(Song(
                        id,
                        cursor.getString(titleCol) ?: "Tanpa judul",
                        cursor.getString(artistCol)?.takeIf { it != "<unknown>" } ?: "Artis tidak diketahui",
                        cursor.getString(albumCol) ?: "",
                        uri,
                        cursor.getLong(durationCol)
                    ))
                }
            }
            count.text = if (songs.isEmpty()) "Belum ada lagu ditemukan. Simpan file MP3 atau audio di HP." else "${songs.size} lagu ditemukan"
            songs.forEachIndexed { index, song -> addSongRow(song, index) }
        } catch (e: Exception) {
            count.text = "Gagal membaca koleksi musik: ${e.localizedMessage ?: "kesalahan tidak diketahui"}"
        }
    }

    private fun addSongRow(song: Song, index: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(Color.rgb(29, 29, 37), dp(14))
            isClickable = true
            isFocusable = true
            setOnClickListener { playSong(song) }
        }
        val number = TextView(this).apply {
            text = "♫"
            textSize = 22f
            setTextColor(Color.rgb(190, 160, 255))
            gravity = Gravity.CENTER
        }
        row.addView(number, LinearLayout.LayoutParams(dp(42), dp(42)))
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = TextView(this).apply {
            text = song.title
            textSize = 15f
            maxLines = 1
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }
        val artist = TextView(this).apply {
            text = song.artist + "  •  " + formatDuration(song.duration)
            textSize = 12f
            maxLines = 1
            setTextColor(Color.rgb(160, 160, 174))
            setPadding(0, dp(4), 0, 0)
        }
        texts.addView(title)
        texts.addView(artist)
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        val params = LinearLayout.LayoutParams(-1, -2)
        params.bottomMargin = dp(9)
        list.addView(row, params)
    }

    private fun playSong(song: Song) {
        val intent = Intent(this, MusicService::class.java).apply {
            action = MusicService.ACTION_PLAY
            putExtra(MusicService.EXTRA_URI, song.uri.toString())
            putExtra(MusicService.EXTRA_TITLE, song.title)
            putExtra(MusicService.EXTRA_ARTIST, song.artist)
        }
        try {
            ContextCompat.startForegroundService(this, intent)
            Toast.makeText(this, "Memutar: ${song.title}", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Tidak dapat memutar lagu: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
        }
    }

    private fun formatDuration(ms: Long): String {
        val total = ms / 1000
        return "%d:%02d".format(total / 60, total % 60)
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
