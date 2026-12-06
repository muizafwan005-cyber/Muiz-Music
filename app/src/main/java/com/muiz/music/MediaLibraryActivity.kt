package com.muiz.music

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.util.Locale

private data class LibraryEntry(
    val id: Long,
    val title: String,
    val artist: String,
    val uri: Uri,
    val relativePath: String,
    val isVideo: Boolean
)

class MediaLibraryActivity : AppCompatActivity() {
    private enum class Page { AUDIO, VIDEO, FOLDERS }

    private val entries = mutableListOf<LibraryEntry>()
    private var page = Page.AUDIO
    private var selectedFolder: String? = null
    private lateinit var content: LinearLayout
    private lateinit var heading: TextView
    private lateinit var search: EditText
    private lateinit var pageButtons: LinearLayout

    private val permissionRequest = 710

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF101014.toInt()
        window.navigationBarColor = 0xFF101014.toInt()
        buildScreen()
        if (hasMediaPermissions()) scanMedia() else requestMediaPermissions()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
            setBackgroundColor(0xFF101014.toInt())
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val back = Button(this).apply {
            text = "‹"
            textSize = 25f
            setOnClickListener {
                if (selectedFolder != null) {
                    selectedFolder = null
                    render()
                } else finish()
            }
        }
        top.addView(back, LinearLayout.LayoutParams(dp(52), dp(48)))
        heading = TextView(this).apply {
            text = "PERPUSTAKAAN"
            textSize = 19f
            setTextColor(-1)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(top)

        pageButtons = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(pageButtons)
        addTab("♫ Musik", Page.AUDIO)
        addTab("▣ Video", Page.VIDEO)
        addTab("▤ Folder", Page.FOLDERS)

        search = EditText(this).apply {
            hint = "Cari nama atau folder..."
            setSingleLine(true)
            setTextColor(-1)
            setHintTextColor(0xFF9999A5.toInt())
            setPadding(dp(13), 0, dp(13), 0)
            background = rounded(0xFF24242D.toInt(), dp(12))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        root.addView(search, LinearLayout.LayoutParams(-1, dp(46)))

        val scroll = ScrollView(this)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun addTab(label: String, target: Page) {
        val button = Button(this).apply {
            text = label
            textSize = 11f
            setOnClickListener {
                page = target
                selectedFolder = null
                render()
            }
        }
        pageButtons.addView(button, LinearLayout.LayoutParams(0, dp(44), 1f))
    }

    private fun hasMediaPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= 33) {
            val audio = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
            val video = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
                (Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)
            audio || video
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasAudioPermission(): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    private fun hasVideoPermission(): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)
    } else {
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestMediaPermissions() {
        val required = if (Build.VERSION.SDK_INT >= 34) {
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        } else if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO, Manifest.permission.READ_MEDIA_VIDEO)
        } else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        ActivityCompat.requestPermissions(this, required, permissionRequest)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequest) {
            if (hasMediaPermissions()) scanMedia()
            else Toast.makeText(this, "Izin musik dan video diperlukan untuk membaca koleksi.", Toast.LENGTH_LONG).show()
        }
    }

    private fun scanMedia() {
        entries.clear()
        if (hasAudioPermission()) scanAudio()
        if (hasVideoPermission()) scanVideo()
        render()
    }

    private fun scanAudio() {
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val pathColumn = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Media.RELATIVE_PATH else MediaStore.Audio.Media.DATA
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            pathColumn
        )
        try {
            contentResolver.query(collection, projection, "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
                "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC")?.use { cursor ->
                val id = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val title = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artist = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val path = cursor.getColumnIndex(pathColumn)
                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(id)
                    entries.add(LibraryEntry(mediaId, cursor.getString(title) ?: "Tanpa judul",
                        cursor.getString(artist)?.takeIf { it != "<unknown>" } ?: "Artis tidak diketahui",
                        Uri.withAppendedPath(collection, mediaId.toString()),
                        if (path >= 0) {
                            val storedPath = cursor.getString(path).orEmpty()
                            if (Build.VERSION.SDK_INT >= 29) storedPath else storedPath.substringBeforeLast('/', "") + "/"
                        } else "", false))
                }
            }
        } catch (_: Exception) { }
    }

    private fun scanVideo() {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val pathColumn = if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.RELATIVE_PATH else MediaStore.Video.Media.DATA
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.TITLE,
            MediaStore.Video.Media.DISPLAY_NAME,
            pathColumn
        )
        try {
            contentResolver.query(collection, projection, null, null,
                "${MediaStore.Video.Media.DATE_ADDED} DESC")?.use { cursor ->
                val id = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val title = cursor.getColumnIndex(MediaStore.Video.Media.TITLE)
                val name = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                val path = cursor.getColumnIndex(pathColumn)
                while (cursor.moveToNext()) {
                    val mediaId = cursor.getLong(id)
                    val display = if (title >= 0) cursor.getString(title) else null
                    val fileName = if (name >= 0) cursor.getString(name) else null
                    entries.add(LibraryEntry(mediaId, display?.takeIf { it.isNotBlank() } ?: fileName ?: "Video",
                        "Video", Uri.withAppendedPath(collection, mediaId.toString()),
                        if (path >= 0) {
                            val storedPath = cursor.getString(path).orEmpty()
                            if (Build.VERSION.SDK_INT >= 29) storedPath else storedPath.substringBeforeLast('/', "") + "/"
                        } else "", true))
                }
            }
        } catch (_: Exception) { }
    }

    private fun render() {
        if (!::content.isInitialized) return
        content.removeAllViews()
        val query = if (::search.isInitialized) search.text.toString().trim().lowercase(Locale.getDefault()) else ""
        heading.text = selectedFolder?.substringAfterLast('/', selectedFolder ?: "FOLDER") ?: when (page) {
            Page.AUDIO -> "SEMUA MUSIK"
            Page.VIDEO -> "SEMUA VIDEO"
            Page.FOLDERS -> "FOLDER PENYIMPANAN"
        }

        if (page == Page.FOLDERS && selectedFolder == null) {
            val folders = entries.groupBy { it.relativePath.ifBlank { "Penyimpanan internal/ (lokasi tidak tersedia)" } }
                .filterKeys { it.lowercase(Locale.getDefault()).contains(query) }
                .toSortedMap()
            if (folders.isEmpty()) { empty("Belum ada folder media yang ditemukan."); return }
            folders.forEach { (folder, files) ->
                val audioCount = files.count { !it.isVideo }
                val videoCount = files.count { it.isVideo }
                addRow("📁  ${folder.trimEnd('/')}", "$audioCount musik • $videoCount video • ${files.size} file") {
                    selectedFolder = folder
                    search.setText("")
                    render()
                }
            }
            return
        }

        val shown = entries.filter { entry ->
            val typeMatches = when (page) {
                Page.AUDIO -> !entry.isVideo
                Page.VIDEO -> entry.isVideo
                Page.FOLDERS -> selectedFolder == null || entry.relativePath.ifBlank { "Penyimpanan internal/ (lokasi tidak tersedia)" } == selectedFolder
            }
            typeMatches && (query.isEmpty() || entry.title.lowercase().contains(query) || entry.relativePath.lowercase().contains(query))
        }
        if (shown.isEmpty()) { empty("Tidak ada file pada tampilan ini."); return }
        shown.forEach { entry ->
            val path = entry.relativePath.ifBlank { "Lokasi folder tidak tersedia pada perangkat ini" }
            addRow((if (entry.isVideo) "▶  " else "♫  ") + entry.title, path) {
                if (entry.isVideo) {
                    startActivity(Intent(this, VideoPlayerActivity::class.java).apply {
                        putExtra(VideoPlayerActivity.EXTRA_URI, entry.uri.toString())
                        putExtra(VideoPlayerActivity.EXTRA_TITLE, entry.title)
                    })
                } else {
                    startActivity(Intent(this, MainActivity::class.java).apply {
                        putExtra(MainActivity.EXTRA_MEDIA_URI, entry.uri.toString())
                        putExtra(MainActivity.EXTRA_MEDIA_TITLE, entry.title)
                        putExtra(MainActivity.EXTRA_MEDIA_ARTIST, entry.artist)
                        addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    })
                    finish()
                }
            }
        }
    }

    private fun addRow(title: String, subtitle: String, action: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = rounded(0xFF20202A.toInt(), dp(13))
            setOnClickListener { action() }
        }
        row.addView(TextView(this).apply {
            text = title; textSize = 14f; setTextColor(-1); typeface = android.graphics.Typeface.DEFAULT_BOLD; maxLines = 2
        })
        row.addView(TextView(this).apply {
            text = subtitle; textSize = 11f; setTextColor(0xFFAAAAB8.toInt()); setPadding(0, dp(4), 0, 0); maxLines = 2
        })
        content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
    }

    private fun empty(message: String) {
        content.addView(TextView(this).apply {
            text = message; textSize = 13f; setTextColor(0xFFAAAAAA.toInt()); setPadding(dp(8), dp(22), dp(8), dp(22))
        })
    }

    private fun rounded(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = radius.toFloat()
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
