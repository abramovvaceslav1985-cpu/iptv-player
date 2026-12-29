
package com.alisa.iptvwebplayer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val channels = mutableListOf<Channel>()
    private lateinit var adapter: ChannelAdapter
    private lateinit var urlInput: EditText
    private lateinit var progressBar: ProgressBar
    private lateinit var recyclerView: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlInput = findViewById(R.id.urlInput)
        progressBar = findViewById(R.id.progressBar)
        recyclerView = findViewById(R.id.recyclerViewChannels)

        adapter = ChannelAdapter(channels) { channel -> openChannel(channel) }
        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.adapter = adapter

        // Долгое нажатие на канале - меню удаления плейлиста
        val gesture = android.view.GestureDetector(this,
            object : android.view.GestureDetector.SimpleOnGestureListener() {
                override fun onLongPress(e: android.view.MotionEvent) {
                    val child = recyclerView.findChildViewUnder(e.x, e.y) ?: return
                    val pos = recyclerView.getChildAdapterPosition(child)
                    if (pos != RecyclerView.NO_POSITION) confirmDeletePlaylist()
                }
            })
        recyclerView.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: android.view.MotionEvent): Boolean {
                gesture.onTouchEvent(e)
                return false
            }
        })

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        urlInput.setText(prefs.getString("last_url", ""))

        findViewById<Button>(R.id.btnLoad).setOnClickListener { loadPlaylist() }
        findViewById<Button>(R.id.btnPickFile).setOnClickListener { openFilePicker() }

        // Кнопка "Плейлисты" - переход на экран управления плейлистами
        findViewById<Button>(R.id.btnPlaylists).setOnClickListener {
            startActivity(Intent(this, PlaylistsActivity::class.java))
        }

        urlInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                loadPlaylist()
                true
            } else {
                false
            }
        }

        val lastFileUri = prefs.getString("last_file_uri", null)
        if (!lastFileUri.isNullOrEmpty()) {
            try {
                val uri = Uri.parse(lastFileUri)
                contentResolver.openInputStream(uri)?.close()
                loadFromUri(uri)
            } catch (e: Exception) {
                // Файл стал недоступен (флешку вынули) - просто ждём действий пользователя
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Если плейлист изменили на экране "Плейлисты" - перезагружаем список каналов
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        if (prefs.getBoolean("playlist_changed", false)) {
            prefs.edit().putBoolean("playlist_changed", false).apply()

            val lastFileUri = prefs.getString("last_file_uri", null)
            if (!lastFileUri.isNullOrEmpty()) {
                try {
                    val uri = Uri.parse(lastFileUri)
                    contentResolver.openInputStream(uri)?.close()
                    loadFromUri(uri)
                } catch (e: Exception) {
                    channels.clear()
                    adapter.notifyDataSetChanged()
                }
            } else {
                val lastUrl = prefs.getString("last_url", null)
                if (!lastUrl.isNullOrEmpty()) {
                    urlInput.setText(lastUrl)
                    loadPlaylist()
                } else {
                    channels.clear()
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun loadPlaylist() {
        val raw = urlInput.text.toString().trim()
        if (raw.isEmpty()) {
            Toast.makeText(this, "Введите ссылку на плейлист", Toast.LENGTH_SHORT).show()
            return
        }

        val url = if (raw.startsWith("http") || raw.startsWith("content://")) raw else "https://" + raw
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("last_url", url).apply()
        progressBar.visibility = View.VISIBLE

        val request = Request.Builder().url(url).build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    Toast.makeText(this@MainActivity, "Ошибка загрузки: " + e.message, Toast.LENGTH_LONG).show()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val body = response.body?.string() ?: ""
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    applyPlaylist(body)
                }
            }
        })
    }

    private fun openFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        try {
            startActivityForResult(intent, REQUEST_PICK_PLAYLIST)
        } catch (e: Exception) {
            Toast.makeText(this, "Файловый менеджер не найден - установите проводник из Google Play на ТВ", Toast.LENGTH_LONG).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PICK_PLAYLIST && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                // Не критично: доступ может быть и без сохранения
            }
            getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("last_file_uri", uri.toString()).apply()
            loadFromUri(uri)
        }
    }

    private fun loadFromUri(uri: Uri) {
        progressBar.visibility = View.VISIBLE
        thread {
            var text: String? = null
            var error: String? = null
            try {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                    text = reader.readText()
                }
            } catch (e: Exception) {
                error = e.message
            }
            runOnUiThread {
                progressBar.visibility = View.GONE
                if (text == null) {
                    Toast.makeText(this@MainActivity, "Ошибка чтения файла: $error", Toast.LENGTH_LONG).show()
                } else {
                    applyPlaylist(text!!)
                }
            }
        }
    }

    private fun applyPlaylist(body: String) {
        val parsed = M3UParser.parse(body)
        channels.clear()
        channels.addAll(parsed)
        adapter.notifyDataSetChanged()
        if (parsed.isEmpty()) {
            Toast.makeText(this@MainActivity, "Каналы не найдены - проверьте файл или ссылку", Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmDeletePlaylist() {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Удалить плейлист?")
            .setMessage("Список каналов будет очищен, сохранённая ссылка удалена.")
            .setPositiveButton("Удалить") { _, _ -> deletePlaylist() }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun deletePlaylist() {
        channels.clear()
        adapter.notifyDataSetChanged()
        getSharedPreferences("prefs", MODE_PRIVATE).edit()
            .remove("last_url")
            .remove("last_file_uri")
            .apply()
        urlInput.setText("")
        Toast.makeText(this, "Плейлист удалён", Toast.LENGTH_SHORT).show()
    }

    private fun openChannel(channel: Channel) {
        val url = channel.url
        if (url.startsWith("udp:", true) || url.startsWith("rtp:", true) || url.startsWith("rtmp:", true)) {
            openInExternalPlayer(url)
        } else if (isDirectStream(url)) {
            val intent = Intent(this, PlayerActivity::class.java)
                .putExtra("url", url)
                .putExtra("index", channels.indexOf(channel))
                .putStringArrayListExtra("urls", ArrayList(channels.map { it.url }))
                .putStringArrayListExtra("names", ArrayList(channels.map { it.name }))
            startActivity(intent)
        } else {
            // WebView-канал: передаём весь список, чтобы переключение каналов работало и там
            val intent = Intent(this, WebViewActivity::class.java)
                .putExtra("url", url)
                .putExtra("index", channels.indexOf(channel))
                .putStringArrayListExtra("urls", ArrayList(channels.map { it.url }))
                .putStringArrayListExtra("names", ArrayList(channels.map { it.name }))
            startActivity(intent)
        }
    }

    private fun openInExternalPlayer(url: String) {
        val base = Intent(Intent.ACTION_VIEW)
        base.setDataAndType(Uri.parse(url), "video/*")
        if (isPackageInstalled("org.videolan.vlc")) {
            base.setPackage("org.videolan.vlc")
        }
        try {
            startActivity(base)
        } catch (e: Exception) {
            Toast.makeText(this, "Не найден проигрыватель для UDP/RTP-ссылок - установите VLC", Toast.LENGTH_LONG).show()
        }
    }

    private fun isPackageInstalled(pkg: String): Boolean {
        return try {
            packageManager.getPackageInfo(pkg, 0)
            true
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        private const val REQUEST_PICK_PLAYLIST = 1001
        private val STREAM_EXTENSIONS = listOf(
            ".m3u8", ".mpd", ".ts", ".mp4", ".m4v", ".mkv", ".aac", ".flv", ".mp3", ".m3u"
        )

        fun isDirectStream(url: String): Boolean {
            val u = url.trim().lowercase()
            if (u.startsWith("rtsp")) return true
            if (!u.startsWith("http")) return false
            val path = u.substringBefore('?').substringBefore('#')
            val query = u.substringAfter('?', "")
            val byExtension = STREAM_EXTENSIONS.any { path.endsWith(it) || query.contains(it) }
            val hlsLike = path.contains(".m3u8") || path.contains("/hls/") || query.contains("type=m3u8")
            return byExtension || hlsLike
        }
    }
}
