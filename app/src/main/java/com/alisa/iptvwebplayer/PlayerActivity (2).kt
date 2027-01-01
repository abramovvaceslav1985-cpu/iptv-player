package com.alisa.iptvwebplayer

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory

@UnstableApi
class PlayerActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var surfaceView: SurfaceView
    private lateinit var statusView: TextView
    private lateinit var progressBar: ProgressBar
    private val handler = Handler(Looper.getMainLooper())

    private var startedPlayback = false
    private var index = 0
    private var urls: ArrayList<String> = arrayListOf()
    private var names: ArrayList<String> = arrayListOf()
    private var isPages: ArrayList<Int> = arrayListOf()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Экран не гаснет во время эфира
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        surfaceView = SurfaceView(this)
        progressBar = ProgressBar(this)
        statusView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            setPadding(24, 12, 24, 12)
            textSize = 14f
        }

        val frame = FrameLayout(this)
        frame.addView(surfaceView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        frame.addView(progressBar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))
        frame.addView(statusView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ))
        setContentView(frame)

        urls = intent.getStringArrayListExtra("urls") ?: arrayListOf()
        names = intent.getStringArrayListExtra("names") ?: arrayListOf()
        isPages = intent.getIntegerArrayListExtra("isPages") ?: arrayListOf()
        index = intent.getIntExtra("index", 0)

        player = ExoPlayer.Builder(this)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    // Терпимая буферизация: старт через 4-8 секунд, запас до минуты
                    .setBufferDurationsMs(30_000, 60_000, 4_000, 8_000)
                    .build()
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(buildDataSourceFactory()))
            .build()

        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                progressBar.visibility =
                    if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                when (state) {
                    Player.STATE_READY -> {
                        if (!startedPlayback) {
                            startedPlayback = true
                            statusView.visibility = View.GONE
                        }
                    }
                    Player.STATE_ENDED -> switchTo(index + 1)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                progressBar.visibility = View.GONE
                statusView.visibility = View.VISIBLE
                statusView.text = "Ошибка воспроизведения:\n${error.errorCodeName}\nСсылка, возможно, устарела - вернитесь и откройте канал заново."
            }
        })

        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                player.setVideoSurfaceView(surfaceView)
            }
            override fun surfaceChanged(holder: SurfaceHolder, f: Int, w: Int, h: Int) {}
            override fun surfaceDestroyed(holder: SurfaceHolder) {
                player.clearVideoSurfaceView(surfaceView)
            }
        })

        val url = intent.getStringExtra("url") ?: ""
        if (url.isEmpty()) { finish(); return }
        open(url)

        // Если за минуту эфир так и не заиграл - не висим молча, объясняем
        handler.postDelayed({
            if (!startedPlayback && !isFinishing) {
                progressBar.visibility = View.GONE
                statusView.visibility = View.VISIBLE
                statusView.text = "Поток не отвечает более минуты.\nВозможно, не хватает заголовков (Referer/Cookie) - откройте канал через кнопку Войти на сайт."
            }
        }, 60_000)
    }

    // К потоку едем все заголовки, которые выловил перехватчик
    private fun buildDataSourceFactory(): DataSource.Factory {
        val ua = intent.getStringExtra("user_agent")
            ?: "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        val referer = intent.getStringExtra("referer")
        val cookies = intent.getStringExtra("cookies") ?: ""

        val factory = DefaultHttpDataSource.Factory()
            .setUserAgent(ua)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
            .setAllowCrossProtocolRedirects(true)

        referer?.let { factory.setDefaultRequestProperty("Referer", it) }
        if (cookies.isNotEmpty()) factory.setDefaultRequestProperty("Cookie", cookies)

        return factory
    }

    private fun open(url: String) {
        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true
    }

    // Переключение каналов на пульте: влево/вправо
    private fun switchTo(i: Int) {
        if (i < 0 || i >= urls.size) return
        index = i
        val target = urls[i]

        // Канал-страница: его снова ловим через WebView, а не плеером
        if (isPages.getOrNull(i) == 1) {
            val j = Intent(this, WebViewActivity::class.java)
                .putExtra("url", target)
                .putExtra("index", i)
                .putStringArrayListExtra("urls", urls)
                .putStringArrayListExtra("names", names)
                .putIntegerArrayListExtra("isPages", isPages)
            startActivity(j)
            finish()
            return
        }

        startedPlayback = false
        progressBar.visibility = View.VISIBLE
        statusView.visibility = View.GONE
        open(target)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> { switchTo(index + 1); return true }
            KeyEvent.KEYCODE_DPAD_LEFT -> { switchTo(index - 1); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player.release()
        super.onDestroy()
    }
}
