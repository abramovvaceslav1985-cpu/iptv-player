package com.alisa.iptvwebplayer

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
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
    private lateinit var progressBar: ProgressBar
    private lateinit var recyclerView: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        progressBar = findViewById(R.id.progressBar)
        recyclerView = findViewById(R.id.recyclerViewChannels)

        adapter = ChannelAdapter(channels) { channel -> openChannel(channel) }
        recyclerView.layoutManager = GridLayoutManager(this, 3)
        recyclerView.adapter = adapter

        // Шестерёнка: переход к настройкам плейлиста
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, PlaylistsActivity::class.java))
        }

        loadSavedPlaylist()
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        if (prefs.getBoolean("playlist_changed", false)) {
            prefs.edit().putBoolean("playlist_changed", false).apply()
            loadSavedPlaylist()
        }
    }

    private fun loadSavedPlaylist() {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val lastFileUri = prefs.getString("last_file_uri", null)
        val lastUrl = prefs.getString("last_url", null)

        // Ссылка, сохранённая последней, имеет приоритет над файлом с флешки
        val urlIsNewer = prefs.getLong("url_saved_at", 0L) >= prefs.getLong("file_saved_at", 0L)

        if (!lastUrl.isNullOrEmpty() && urlIsNewer) {
            loadPlaylist(lastUrl)
            return
        }

        if (!lastFileUri.isNullOrEmpty()) {
            try {
                val uri = Uri.parse(lastFileUri)
                contentResolver.openInputStream(uri)?.close()
                loadFromUri(uri)
                return
            } catch (e: Exception) {
                // Файл стал недоступен - пробуем ссылку, если есть
            }
        }

        if (!lastUrl.isNullOrEmpty()) {
            loadPlaylist(lastUrl)
        } else if (channels.isNotEmpty()) {
            channels.clear()
            adapter.notifyDataSetChanged()
        }
    }

    private fun loadPlaylist(url: String) {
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

    private fun openChannel(channel: Channel) {
        val url = channel.url
        if (url.startsWith("udp:", true) || url.startsWith("rtp:", true) || url.startsWith("rtmp:", true)) {
            openInExternalPlayer(url)
            return
        }

        val isPage = channel.isPageUrl || !isDirectStream(url)

        val target = if (isPage) WebViewActivity::class.java else PlayerActivity::class.java
        val intent = Intent(this, target)
            .putExtra("url", url)
            .putExtra("index", channels.indexOf(channel))
            .putStringArrayListExtra("urls", ArrayList(channels.map { it.url }))
            .putStringArrayListExtra("names", ArrayList(channels.map { it.name }))
            .putIntegerArrayListExtra("isPages", ArrayList(channels.map { if (it.isPageUrl) 1 else 0 }))
        startActivity(intent)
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
