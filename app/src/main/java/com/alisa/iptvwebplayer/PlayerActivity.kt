package com.alisa.iptvwebplayer

import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private var urls: List<String> = emptyList()
    private var names: List<String> = emptyList()
    private var currentIndex = 0

    private var referer: String = ""
    private var userAgent: String = ""
    private var cookies: String = ""

    private lateinit var titleView: TextView
    private lateinit var errorView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        titleView = findViewById(R.id.channelTitle)
        errorView = findViewById(R.id.errorText)

        urls = intent.getStringArrayListExtra("urls") ?: arrayListOf()
        names = intent.getStringArrayListExtra("names") ?: arrayListOf()
        currentIndex = intent.getIntExtra("index", 0)
        referer = intent.getStringExtra("referer") ?: ""
        userAgent = intent.getStringExtra("user_agent") ?: ""
        cookies = intent.getStringExtra("cookies") ?: ""

        playCurrent(intent.getStringExtra("url"))
    }

    private fun playCurrent(url: String?) {
        if (url.isNullOrBlank()) return

        // Psевдо-ссылка: каналу нужен свежий токен - снова через перехватчик
        if (url.startsWith("limehd://", true)) {
            val i = Intent(this, WebViewActivity::class.java)
                .putExtra("url", url)
                .putExtra("index", currentIndex)
                .putStringArrayListExtra("urls", ArrayList(urls))
                .putStringArrayListExtra("names", ArrayList(names))
            startActivity(i)
            finish()
            return
        }

        if (currentIndex in names.indices) {
            titleView.text = names[currentIndex]
        } else {
            titleView.text = "Канал"
        }
        errorView.visibility = View.GONE

        val headers = mutableMapOf<String, String>()
        if (referer.isNotEmpty()) headers["Referer"] = referer
        if (cookies.isNotEmpty()) headers["Cookie"] = cookies

        val dataSourceFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(30000)
        if (userAgent.isNotEmpty()) dataSourceFactory.setUserAgent(userAgent)
        if (headers.isNotEmpty()) dataSourceFactory.setDefaultRequestProperties(headers)

        val p = player ?: createPlayer(dataSourceFactory).also { player = it }
        p.stop()
        p.clearMediaItems()
        p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        p.playWhenReady = true
    }

    private fun createPlayer(dataSourceFactory: DefaultHttpDataSource.Factory): ExoPlayer {
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .build()
        val playerView = findViewById<PlayerView>(R.id.playerView)
        playerView.player = p
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                runOnUiThread {
                    errorView.visibility = View.VISIBLE
                    errorView.text = "Ошибка воспроизведения: " + (error.message ?: "неизвестная ошибка")
                }
            }
        })
        return p
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                switchBy(currentIndex + 1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                switchBy(currentIndex - 1)
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun switchBy(index: Int) {
        if (urls.isEmpty()) {
            Toast.makeText(this, "Список каналов недоступен", Toast.LENGTH_SHORT).show()
            return
        }
        val newIndex = (index + urls.size) % urls.size
        currentIndex = newIndex
        playCurrent(urls[newIndex])
    }

    override fun onDestroy() {
        super.onDestroy()
        player?.release()
        player = null
    }
}
