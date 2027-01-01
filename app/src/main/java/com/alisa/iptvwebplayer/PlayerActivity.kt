package com.alisa.iptvwebplayer

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.launch

class PlayerActivity : AppCompatActivity() {

    private var player: ExoPlayer? = null
    private var urls: List<String> = emptyList()
    private var names: List<String> = emptyList()
    private var currentIndex = 0

    private var isPages: List<Boolean> = emptyList()
    private var retryCount = 0
    private var currentReferer = ""
    private var isLoadingStream = false
    private val resolver by lazy { StreamResolver(this) }

    private var referer: String = ""
    private var userAgent: String = ""
    private var cookies: String = ""

    private var playerView: PlayerView? = null
    private lateinit var titleView: TextView
    private lateinit var statusView: TextView
    private val adKeywords = mutableListOf<String>()

    private var topBar: View? = null
    private var btnQuality: Button? = null
    private var selectedMaxHeight = Int.MAX_VALUE
    private val uiHandler = Handler(Looper.getMainLooper())
    private val hideMenuRunnable = Runnable { topBar?.visibility = View.GONE }

    // Сторож буферизации: если поток не стартует за 30 сек — показываем адрес
    private val bufferingWatchdog = Runnable { showBufferTimeout() }
    private var currentStreamUrl: String = ""

    private val adListener = object : AdFilteringDataSource.Listener {
        override fun onAdRemoved(count: Int) {
            // silent
        }

        override fun onAdBlockStart() {
            runOnUiThread {
                player?.volume = 0f
            }
        }

        override fun onAdBlockEnd() {
            runOnUiThread {
                player?.volume = 1f
            }
        }

        override fun onAutoLearned(keyword: String) {
            runOnUiThread { rememberKeyword(keyword) }
        }
    }

    private fun rememberKeyword(keyword: String) {
        val kw = keyword.trim().lowercase()
        if (kw.isEmpty() || adKeywords.contains(kw)) return
        adKeywords.add(kw)
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val cur = prefs.getString("ad_keywords", "") ?: ""
        val parts = cur.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        if (!parts.contains(kw)) {
            val joined = if (parts.isEmpty()) kw else cur.trimEnd(',') + "," + kw
            prefs.edit().putString("ad_keywords", joined).apply()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        val container = findViewById<FrameLayout>(android.R.id.content)
        playerView = findPlayerView(container) ?: PlayerView(this).also {
            container.addView(it, 0, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }

        titleView = TextView(this)
        titleView.setTextColor(Color.WHITE)
        titleView.setBackgroundColor(0x88000000.toInt())
        titleView.setPadding(28, 16, 28, 16)
        titleView.textSize = 18f
        titleView.visibility = View.GONE
        container.addView(titleView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        ))

        // Строка статуса внизу: видно, на каком шаге канал
        statusView = TextView(this)
        statusView.setTextColor(Color.WHITE)
        statusView.setBackgroundColor(0x99000000.toInt())
        statusView.setPadding(24, 12, 24, 12)
        statusView.textSize = 14f
        statusView.visibility = View.GONE
        container.addView(statusView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ))

        topBar = findViewById(R.id.topBar)
        btnQuality = findViewById(R.id.btnQuality)
        btnQuality?.setOnClickListener { showQualityDialog() }

        urls = intent.getStringArrayListExtra("urls") ?: arrayListOf()
        names = intent.getStringArrayListExtra("names") ?: arrayListOf()
        currentIndex = intent.getIntExtra("index", 0)
        isPages = (intent.getIntegerArrayListExtra("isPages") ?: arrayListOf())
            .map { it == 1 }
        referer = intent.getStringExtra("referer") ?: ""
        userAgent = intent.getStringExtra("user_agent") ?: ""
        cookies = intent.getStringExtra("cookies") ?: ""

        playCurrent(intent.getStringExtra("url"))
    }

    override fun onResume() {
        super.onResume()
        reloadKeywords()
    }

    private fun reloadKeywords() {
        adKeywords.clear()
        val raw = getSharedPreferences("prefs", MODE_PRIVATE)
            .getString("ad_keywords", "") ?: ""
        adKeywords.addAll(raw.split(",").map { it.trim() }.filter { it.isNotEmpty() })
    }

    private fun findPlayerView(root: ViewGroup): PlayerView? {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is PlayerView) return child
            if (child is ViewGroup) {
                val found = findPlayerView(child)
                if (found != null) return found
            }
        }
        return null
    }

    private fun setStatus(text: String) {
        runOnUiThread {
            statusView.visibility = View.VISIBLE
            statusView.text = text
        }
    }

    private fun showBufferTimeout() {
        val host = try {
            val u = android.net.Uri.parse(currentStreamUrl)
            "${u.host}${u.path ?: ""}"
        } catch (e: Exception) { currentStreamUrl }
        // Не затираем то, что успела показать проверка потока: дописываем к ней
        val existing = statusView.text?.toString() ?: ""
        val probePart = if (existing.isNotEmpty()) existing + "\n---\n" else ""
        setStatus(
            probePart +
            "Буферизация не завершена за 30 сек.\n" +
            "Адрес потока: ${host.take(120)}\n" +
            "Referer: ${currentReferer.take(80)}\n" +
            "Кук передано: ${if (cookies.isEmpty()) 0 else cookies.split(";").size}"
        )
    }

    private fun playCurrent(url: String?) {
        if (url.isNullOrBlank()) return

        // Pseudo-link: channel needs a fresh token - go through the interceptor again
        if (url.startsWith("page://", true) || url.startsWith("limehd://", true) || url.startsWith("rutele://", true) || url.startsWith("login://", true)) {
            val i = Intent(this, WebViewActivity::class.java)
                .putExtra("url", url)
                .putExtra("index", currentIndex)
                .putStringArrayListExtra("urls", ArrayList(urls))
                .putStringArrayListExtra("names", ArrayList(names))
                .putIntegerArrayListExtra(
                    "isPages",
                    ArrayList(isPages.map { if (it) 1 else 0 })
                )
            startActivity(i)
            finish()
            return
        }

        titleView.visibility = View.GONE
        retryCount = 0

        topBar?.visibility = View.GONE
        uiHandler.removeCallbacks(hideMenuRunnable)

        try {
            if (isPages.getOrElse(currentIndex) { false }) {
                resolveAndPlay(url)
            } else {
                playDirect(url, referer)
            }
        } catch (e: Exception) {
            showError("Сбой запуска канала: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun resolveAndPlay(pageUrl: String) {
        if (isLoadingStream) return
        isLoadingStream = true
        setStatus("Получаем поток с сайта… (шаг 1 из 3)")

        lifecycleScope.launch {
            try {
                val stream = StreamCache.get(pageUrl) ?: resolver.resolve(pageUrl)
                isLoadingStream = false
                if (stream != null) {
                    StreamCache.put(pageUrl, stream)
                    setStatus("Поток получен, подключаемся… (шаг 2 из 3)")
                    playDirect(stream.url, stream.referer)
                    probeStream(stream.url)
                } else {
                    titleView.visibility = View.GONE
                    showError("Не удалось получить поток: канал отвечает без видео")
                }
            } catch (e: Exception) {
                isLoadingStream = false
                titleView.visibility = View.GONE
                showError("Сбой получения потока: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    // Пошаговая проверка: DNS → плейлист → вариант → сегмент. Каждый шаг отчитывается сразу
    private fun probeStream(streamUrl: String) {
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val host = try { java.net.URL(streamUrl).host } catch (e: Exception) { "" }
            var msg = "Проверка потока:\n"

            fun report() = runOnUiThread {
                statusView.visibility = View.VISIBLE
                statusView.text = msg
            }

            // Шаг 1: DNS отдельно с жёстким таймаутом — обычные таймауты его не ловят
            msg += "Шаг 1: ищем «$host» в DNS…"
            report()

            val pool = java.util.concurrent.Executors.newSingleThreadExecutor()
            val dnsFuture = pool.submit(java.util.concurrent.Callable {
                java.net.InetAddress.getByName(host)
            })
            val addr = try {
                dnsFuture.get(8, java.util.concurrent.TimeUnit.SECONDS)
            } catch (e: Exception) {
                dnsFuture.cancel(true)
                null
            } finally {
                pool.shutdownNow()
            }

            if (addr == null) {
                msg = "Проверка потока:\nDNS не отвечает ($host).\n" +
                      "Сервер потока недоступен с твоей сети — канал не запустится, пока сеть не пропустит этот адрес"
                report()
                return@launch
            }
            msg = msg.replace("ищем «$host» в DNS…", "DNS ок: $host → ${addr.hostAddress}")
            report()

            // Шаг 2: плейлист
            msg += "\nШаг 2: запрашиваем плейлист…"
            report()

            fun open(u: String): java.net.HttpURLConnection {
                val c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 6000
                c.readTimeout = 6000
                c.instanceFollowRedirects = true
                if (userAgent.isNotEmpty()) c.setRequestProperty("User-Agent", userAgent)
                if (currentReferer.isNotEmpty()) c.setRequestProperty("Referer", currentReferer)
                if (cookies.isNotEmpty()) c.setRequestProperty("Cookie", cookies)
                return c
            }

            val c1 = try { open(streamUrl) } catch (e: Exception) {
                msg += "\nПодключение не удалось: ${e.message?.take(70) ?: e.javaClass.simpleName}"
                report()
                return@launch
            }
            val code = try { c1.responseCode } catch (e: Exception) {
                msg += "\nПлейлист не отвечает: ${e.message?.take(70) ?: e.javaClass.simpleName}"
                report()
                return@launch
            }
            val body = if (code in 200..299)
                c1.inputStream.bufferedReader().readText() else ""
            c1.disconnect()
            msg = msg.replace("запрашиваем плейлист…", "плейлист HTTP $code")
            if (code != 200) { report(); return@launch }

            val variants = body.lines().filter {
                val t = it.trim()
                t.isNotEmpty() && !t.startsWith("#") && t.contains(".m3u8")
            }
            if (variants.isEmpty()) {
                msg += "\nВариантов нет — плейлист медиа, пробую воспроизведение"
                report()
                return@launch
            }
            val v0 = variants.first().trim()
            val vUrl = try {
                java.net.URL(java.net.URL(streamUrl), v0).toString()
            } catch (e: Exception) { v0 }
            msg += "\nШаг 3: вариант ${vUrl.take(100)}…"
            report()

            val c2 = open(vUrl)
            val code2 = try { c2.responseCode } catch (e: Exception) {
                msg += "\nВариант не отвечает: ${e.message?.take(70) ?: e.javaClass.simpleName}"
                report()
                return@launch
            }
            val body2 = if (code2 in 200..299)
                c2.inputStream.bufferedReader().readText() else ""
            c2.disconnect()
            msg += " → HTTP $code2"
            if (code2 != 200) { report(); return@launch }

            val seg = body2.lines().firstOrNull {
                val t = it.trim()
                t.isNotEmpty() && !t.startsWith("#") &&
                    (t.contains(".ts") || t.contains(".mp4") || t.contains(".m4s"))
            }
            if (seg == null) {
                msg += "\nСегментов не найдено"
                report()
                return@launch
            }
            val segUrl = try {
                java.net.URL(java.net.URL(vUrl), seg.trim()).toString()
            } catch (e: Exception) { seg.trim() }
            msg += "\nШаг 4: сегмент ${segUrl.take(100)}…"
            report()

            val c3 = open(segUrl)
            val code3 = try { c3.responseCode } catch (e: Exception) {
                msg += "\nСегмент не отвечает: ${e.message?.take(70) ?: e.javaClass.simpleName}"
                report()
                return@launch
            }
            var bytes = 0
            if (code3 in 200..299) {
                try { c3.inputStream.use { s -> bytes = s.read(ByteArray(1024)) } }
                catch (e: Exception) { /* данные не пошли */ }
            }
            c3.disconnect()
            msg += " → HTTP $code3, данные: ${if (bytes > 0) "есть" else "пусто"}"
            if (code3 == 200 && bytes > 0) {
                msg += "\nСеть в порядке — если плеер молчит, виноват фильтр рекламы"
            }
            report()
        }
    }

    private fun playDirect(url: String, referer: String) {
        val p: ExoPlayer
        if (referer == currentReferer && player != null) {
            p = player!!
        } else {
            currentReferer = referer
            player?.release()
            p = createPlayer(referer).also { player = it }
        }

        p.stop()
        p.clearMediaItems()
        currentStreamUrl = url
        p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        p.playWhenReady = true
    }

    private fun createPlayer(referer: String): ExoPlayer {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(30000)
        if (userAgent.isNotEmpty()) httpFactory.setUserAgent(userAgent)
        val headers = mutableMapOf<String, String>()
        if (referer.isNotEmpty()) headers["Referer"] = referer
        if (cookies.isNotEmpty()) headers["Cookie"] = cookies
        if (headers.isNotEmpty()) httpFactory.setDefaultRequestProperties(headers)

        val filterFactory = object : DataSource.Factory {
            override fun createDataSource(): DataSource {
                val ds = AdFilteringDataSource(httpFactory.createDataSource())
                ds.extraKeywords = adKeywords
                ds.listener = adListener
                return ds
            }
        }

        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(filterFactory))
            .build()
        playerView?.player = p
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                when (state) {
                    Player.STATE_READY -> {
                        retryCount = 0
                        uiHandler.removeCallbacks(bufferingWatchdog)
                        statusView.visibility = View.GONE
                        titleView.visibility = View.GONE
                    }
                    Player.STATE_BUFFERING -> {
                        setStatus("Загружаем поток… буферизация (шаг 3 из 3)")
                        uiHandler.removeCallbacks(bufferingWatchdog)
                        uiHandler.postDelayed(bufferingWatchdog, 30_000)
                    }
                    Player.STATE_IDLE -> setStatus("Плеер готов, поток ещё не запущен")
                    Player.STATE_ENDED -> setStatus("Поток закончился")
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                runOnUiThread { handleError(error) }
            }
        })
        applyQuality(selectedMaxHeight)
        return p
    }

    private fun handleError(error: PlaybackException? = null) {
        uiHandler.removeCallbacks(bufferingWatchdog)
        val url = urls.getOrNull(currentIndex) ?: return
        val cause = error?.cause?.message ?: error?.errorCodeName ?: "неизвестная ошибка"
        if (isPages.getOrElse(currentIndex) { false }) {
            if (retryCount < 2) {
                retryCount++
                setStatus("Ошибка потока ($cause), пробуем ещё раз ($retryCount из 2)…")
                StreamCache.invalidate(url)
                resolveAndPlay(url)
            } else {
                showError("Канал не воспроизводится: $cause")
            }
        } else {
            if (retryCount < 1) {
                retryCount++
                setStatus("Ошибка потока ($cause), пробуем ещё раз…")
                playDirect(url, currentReferer)
            } else {
                showError("Канал не воспроизводится: $cause")
            }
        }
    }

    private fun showError(text: String) {
        titleView.text = text
        titleView.textSize = 20f
        titleView.setBackgroundColor(0xCC770000.toInt())
        titleView.visibility = View.VISIBLE
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    // ===== Меню качества =====

    private fun toggleMenu() {
        if (topBar?.visibility == View.VISIBLE) {
            uiHandler.removeCallbacks(hideMenuRunnable)
            topBar?.visibility = View.GONE
        } else {
            showMenu()
        }
    }

    private fun showMenu() {
        topBar?.visibility = View.VISIBLE
        btnQuality?.requestFocus()
        scheduleHide()
    }

    private fun scheduleHide() {
        uiHandler.removeCallbacks(hideMenuRunnable)
        uiHandler.postDelayed(hideMenuRunnable, 4000)
    }

    private fun showQualityDialog() {
        uiHandler.removeCallbacks(hideMenuRunnable)
        val p = player ?: return
        val heights = availableHeights()
        val items = mutableListOf("Авто (лучшее)")
        heights.forEach { items.add("${it}p") }
        val checked = if (selectedMaxHeight == Int.MAX_VALUE) 0
        else heights.indexOf(selectedMaxHeight).takeIf { it >= 0 }?.plus(1) ?: 0

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Качество")
            .setSingleChoiceItems(items.toTypedArray(), checked) { dlg, which ->
                selectedMaxHeight = if (which == 0) Int.MAX_VALUE else heights[which - 1]
                applyQuality(selectedMaxHeight)
                dlg.dismiss()
                showMenu()
            }
            .setNegativeButton("Закрыть") { dlg, _ ->
                dlg.dismiss()
                showMenu()
            }
            .show()
    }

    private fun availableHeights(): List<Int> {
        val p = player ?: return emptyList()
        val heights = mutableSetOf<Int>()
        for (group in p.currentTracks.groups) {
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (i in 0 until group.length) {
                val h = group.getTrackFormat(i).height
                if (h > 0) heights.add(h)
            }
        }
        return heights.sortedDescending()
    }

    private fun applyQuality(maxHeight: Int) {
        val p = player ?: return
        val b = p.trackSelectionParameters.buildUpon()
        if (maxHeight == Int.MAX_VALUE) {
            b.clearVideoSizeConstraints()
        } else {
            b.setMaxVideoSize(Int.MAX_VALUE, maxHeight)
        }
        p.trackSelectionParameters = b.build()
        btnQuality?.text = if (maxHeight == Int.MAX_VALUE) "Качество: Авто" else "Качество: ${maxHeight}p"
    }

    // ===== Кнопки пульта =====

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                toggleMenu()
                return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (topBar?.visibility == View.VISIBLE && currentFocus != null) return false
                switchBy(currentIndex + 1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (topBar?.visibility == View.VISIBLE && currentFocus != null) return false
                switchBy(currentIndex - 1)
                return true
            }
            KeyEvent.KEYCODE_BACK -> {
                if (topBar?.visibility == View.VISIBLE) {
                    uiHandler.removeCallbacks(hideMenuRunnable)
                    topBar?.visibility = View.GONE
                    return true
                }
                return super.onKeyDown(keyCode, event)
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun switchBy(index: Int) {
        if (urls.isEmpty()) return
        val newIndex = (index + urls.size) % urls.size
        currentIndex = newIndex
        playCurrent(urls[newIndex])
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacks(hideMenuRunnable)
        uiHandler.removeCallbacks(bufferingWatchdog)
        player?.release()
        player = null
    }
}
