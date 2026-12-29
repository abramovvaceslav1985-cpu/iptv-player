package com.alisa.iptvwebplayer

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private lateinit var playerView: PlayerView
    private lateinit var topBar: View
    private lateinit var channelTitle: TextView
    private lateinit var btnQuality: Button

    private var urls: List<String> = emptyList()
    private var names: List<String> = emptyList()
    private var index = 0

    // Заголовки и куки, пришедшие от WebViewActivity (нужны для Lime HD и подобных)
    private var httpHeaders: Map<String, String> = emptyMap()

    private var qualityLabel = "Авто"
    private var retryCount = 0

    private val hideHandler = Handler(Looper.getMainLooper())
    private val hideRunnable = Runnable { hideOverlays() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        intent.getStringArrayListExtra("urls")?.let { urls = it }
        intent.getStringArrayListExtra("names")?.let { names = it }
        index = intent.getIntExtra("index", 0)

        // Собираем заголовки для запроса потока
        val headers = mutableMapOf<String, String>()
        intent.getStringExtra("user_agent")?.let { headers["User-Agent"] = it }
        intent.getStringExtra("referer")?.takeIf { it.isNotBlank() }?.let { headers["Referer"] = it }
        intent.getStringExtra("cookies")?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
        httpHeaders = headers

        playerView = findViewById(R.id.PlayerView)
        topBar = findViewById(R.id.topBar)
        channelTitle = findViewById(R.id.channelTitle)
        btnQuality = findViewById(R.id.btnQuality)

        findViewById<Button>(R.id.btnPrev).setOnClickListener { switchChannel(-1) }
        findViewById<Button>(R.id.btnNext).setOnClickListener { switchChannel(1) }
        findViewById<Button>(R.id.btnClose).setOnClickListener { finish() }
        btnQuality.setOnClickListener { showQualityMenu() }

        playerView.controllerShowTimeoutMs = 4000
        playerView.controllerHideOnTouch = false

        updateTopBar()
        showOverlays()
    }

    override fun onStart() {
        super.onStart()
        if (player == null) {
            // HTTP-источник с нашими заголовками: куки сессии Lime HD уходят вместе с запросом
            val factory = DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(10_000)
                .setReadTimeoutMs(15_000)
                .setDefaultRequestProperties(httpHeaders)

            player = ExoPlayer.Builder(this)
                .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
                .build()
            playerView.player = player
            player?.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    if (retryCount < 3) {
                        retryCount++
                        player?.seekToDefaultPosition()
                        player?.prepare()
                        Toast.makeText(this@PlayerActivity,
                            "Переподключение ($retryCount из 3)...", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@PlayerActivity,
                            "Не удалось воспроизвести канал: " + error.errorCodeName,
                            Toast.LENGTH_LONG).show()
                    }
                }
            })
            playCurrent(currentUrl())
        }
    }

    private fun currentUrl(): String? {
        val fromIntent = intent.getStringExtra("url")
        return if (!fromIntent.isNullOrBlank()) fromIntent else urls.getOrNull(index)
    }

    private fun playCurrent(url: String?) {
        if (url.isNullOrBlank()) return

        // Псевдо-ссылка: каналу нужен свежий токен - снова через перехватчик
        if (url.startsWith("limehd://", true)) {
            startActivity(Intent(this, WebViewActivity::class.java).putExtra("url", url))
            finish()
            return
        }

        val p = player ?: return
        retryCount = 0
        val builder = MediaItem.Builder().setUri(url)
        names.getOrNull(index)?.let { name ->
            builder.setMediaMetadata(MediaMetadata.Builder().setTitle(name).build())
        }
        p.setMediaItem(builder.build())
        p.prepare()
        p.playWhenReady = true
    }

    private fun switchChannel(step: Int) {
        if (urls.isEmpty()) {
            Toast.makeText(this, "Список каналов недоступен", Toast.LENGTH_SHORT).show()
            return
        }
        index = (index + step + urls.size) % urls.size
        playCurrent(urls[index])
        updateTopBar()
        showOverlays()
    }

    private fun updateTopBar() {
        channelTitle.text = names.getOrNull(index)
            ?: if (index >= 0) "Канал ${index + 1}" else "Веб-канал"
        btnQuality.text = "Качество: $qualityLabel"
    }

    private fun seekBy(deltaMs: Long) {
        val p = player ?: return
        p.seekTo((p.currentPosition + deltaMs).coerceAtLeast(0))
    }

    private fun isControllerVisible(): Boolean = playerView.isControllerFullyVisible

    private fun showOverlays() {
        topBar.visibility = View.VISIBLE
        channelTitle.visibility = View.VISIBLE
        hideHandler.removeCallbacks(hideRunnable)
        hideHandler.postDelayed(hideRunnable, 5000)
    }

    private fun hideOverlays() {
        topBar.visibility = View.GONE
        channelTitle.visibility = View.GONE
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        showOverlays()
        val p = player ?: return super.onKeyDown(keyCode, event)
        if (!isControllerVisible()) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                    if (p.isPlaying) p.pause() else p.play()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                    seekBy(-10_000)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    seekBy(10_000)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> {
                    switchChannel(1)
                    return true
                }
                KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> {
                    switchChannel(-1)
                    return true
                }
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                showQualityMenu()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun showQualityMenu() {
        val p = player ?: return
        val heights = LinkedHashSet<Int>()
        for (g in p.currentTracks.groups) {
            if (g.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until g.length) {
                val format = g.getTrackFormat(i)
                if (format.height > 0) heights.add(format.height)
            }
        }
        if (heights.isEmpty()) {
            Toast.makeText(this, "Поток не сообщает о вариантах качества", Toast.LENGTH_LONG).show()
            return
        }
        val sorted = heights.sortedDescending()
        val options = ArrayList<String>()
        options.add("Авто")
        for (h in sorted) {
            options.add(
                when {
                    h >= 1080 -> "$h (Full HD)"
                    h >= 720 -> "$h (HD)"
                    else -> "$h"
                }
            )
        }
        val maxH = p.trackSelectionParameters.maxVideoHeight
        val checked = if (maxH == Int.MAX_VALUE) 0 else {
            val pos = sorted.indexOfFirst { it == maxH }
            if (pos >= 0) pos + 1 else 0
        }
        AlertDialog.Builder(this)
            .setTitle("Выберите качество")
            .setSingleChoiceItems(options.toTypedArray(), checked) { dialog, which ->
                dialog.dismiss()
                qualityLabel = options[which]
                val builder = p.trackSelectionParameters.buildUpon().clearVideoSizeConstraints()
                if (which > 0) builder.setMaxVideoSize(Int.MAX_VALUE, sorted[which - 1])

                p.trackSelectionParameters = builder.build()
                updateTopBar()
                Toast.makeText(this, "Качество: $qualityLabel", Toast.LENGTH_SHORT).show()
                showOverlays()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    override fun onStop() {
        super.onStop()
        hideHandler.removeCallbacks(hideRunnable)
        player?.release()
        player = null
    }
}


  
   
