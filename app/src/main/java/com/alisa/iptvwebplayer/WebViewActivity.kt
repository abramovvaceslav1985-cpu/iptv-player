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
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class WebViewActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var frame: FrameLayout
    private lateinit var loginBtn: Button
    private lateinit var errView: TextView
    private lateinit var statusView: TextView
    private var streamFound = false
    private val handler = Handler(Looper.getMainLooper())
    private var pageUrl: String = ""
    private var clickAttempts = 0
    private var iframeLoaded = false
    private var originalUrl: String = ""
    private var waitingLogin = false

    // Слова в адресе, по которым отсекаем рекламные и служебные плейлисты
    private val junkWords = listOf(
        "advert", "adserv", "/ads/", "vast", "banner", "promo", "trailer",
        "analytic", "doubleclick", "googlesyndication", "serving", "tracker",
        "imosaic", "pixel"
    )

    // Ждём результат экрана входа: куки уже сохранены системой, просто идём за потоком
    private val loginLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            waitingLogin = false
            streamFound = false
            clickAttempts = 0
            loginBtn.visibility = View.VISIBLE
            statusView.visibility = View.VISIBLE
            statusView.text = "Вход выполнен. Открываем эфир…"
            handler.postDelayed({
                if (!isFinishing) {
                    webView.loadUrl(pageUrl)
                    handler.postDelayed({
                        if (!streamFound && !isFinishing) tryClickPlay(webView)
                    }, 1500)
                }
            }, 600)
        } else {
            // Пользователь вышел из окна входа кнопкой «Назад»
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        frame = FrameLayout(this)
        webView = WebView(this)
        loginBtn = Button(this)
        loginBtn.text = "Войти на сайт"

        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.END
        )
        lp.setMargins(0, 40, 24, 0)
        frame.addView(webView)
        frame.addView(loginBtn, lp)

        // Большой экран ошибки: только для сбоя самой страницы, не фоновых ресурсов
        errView = TextView(this)
        errView.setTextColor(Color.WHITE)
        errView.setBackgroundColor(0xCC770000.toInt())
        errView.setPadding(40, 30, 40, 30)
        errView.textSize = 20f
        errView.visibility = View.GONE
        frame.addView(errView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        ))

        // Строка статуса и диагностики внизу экрана
        statusView = TextView(this)
        statusView.setTextColor(Color.WHITE)
        statusView.setBackgroundColor(0x99000000.toInt())
        statusView.setPadding(24, 12, 24, 12)
        statusView.textSize = 14f
        statusView.visibility = View.GONE
        frame.addView(statusView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.START
        ))

        setContentView(frame)

        // Кнопка должна ловить пульт, а не сайт под ней
        loginBtn.isFocusable = true
        loginBtn.isFocusableInTouchMode = true
        loginBtn.setBackgroundColor(0xFF888888.toInt())
        loginBtn.setTextColor(Color.WHITE)
        loginBtn.setOnFocusChangeListener { v, hasFocus ->
            v.setBackgroundColor(if (hasFocus) 0xFF0066FF.toInt() else 0xFF888888.toInt())
        }
        loginBtn.setOnClickListener { openLogin() }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false
        webView.settings.userAgentString =
            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

        webView.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val url = request.url.toString()
                val low = url.lowercase()

                // Ловим любой HLS/DASH-плейлист без мусорных слов.
                // "chunklist" больше не отсекаем: если сайт отдаёт эфир
                // сразу через вариантный список, мастер может не прийти вовсе.
                if (!waitingLogin && !streamFound &&
                    (low.contains(".m3u8") || low.contains(".mpd"))
                ) {
                    if (junkWords.none { low.contains(it) }) {
                        streamFound = true
                        val headers = HashMap(request.requestHeaders)
                        runOnUiThread { playStream(url, headers) }
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                errView.visibility = View.GONE
                if (!waitingLogin && !streamFound) {
                    runOnUiThread {
                        statusView.visibility = View.VISIBLE
                        statusView.text = "Страница загружена, ловим поток…"
                    }
                    tryClickPlay(view)
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                // Красный экран — только если не грузится сама страница.
                if (!request.isForMainFrame) return
                val msg = "Ошибка: ${error.description} (код ${error.errorCode})\nАдрес: ${request.url}"
                runOnUiThread {
                    errView.text = msg
                    errView.visibility = View.VISIBLE
                    Toast.makeText(this@WebViewActivity, msg, Toast.LENGTH_LONG).show()
                }
            }
        }

        var target = intent.getStringExtra("url") ?: ""
        if (target.isEmpty()) { finish(); return }

        if (target.startsWith("login://", true)) {
            // Отдельный вход: открываем экран входа, страницу эфира грузим после
            val raw = target.removePrefix("login://").trimStart('/').takeWhile { it != '/' && it != '?' }
            val host = if (raw.isNotEmpty() && raw.contains('.')) raw else "limehd.tv"
            originalUrl = "https://$host/"
            pageUrl = originalUrl
            waitingLogin = true
            loginBtn.visibility = View.GONE
            openLogin()
            return
        } else if (target.startsWith("page://", true)) {
            target = target.removePrefix("page://").trimStart('/')
            if (!target.startsWith("http")) target = "https://$target"
        } else if (target.startsWith("limehd://", true)) {
            val slug = target.removePrefix("limehd://").trimStart('/')
            target = "https://limehd.tv/channel/$slug"
        } else if (target.startsWith("rutele://", true)) {
            val rest = target.removePrefix("rutele://").trimStart('/')
            target = if (rest.startsWith("http")) rest else "http://$rest"
        }

        originalUrl = target
        pageUrl = target
        webView.loadUrl(target)

        handler.postDelayed({
            if (!streamFound && !isFinishing && !waitingLogin) {
                Toast.makeText(
                    this, "Поток не найден. Попробуйте «Войти на сайт».",
                    Toast.LENGTH_LONG
                ).show()
            }
        }, 20_000)
    }

    private fun openLogin() {
        if (isFinishing) return
        val i = Intent(this, LimeLoginActivity::class.java)
        i.putExtra("url", originalUrl.ifEmpty { "https://limehd.tv/" })
        loginLauncher.launch(i)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return super.onKeyDown(keyCode, event)
    }

    private fun tryClickPlay(view: WebView) {
        if (waitingLogin || streamFound || isFinishing) return

        val js = """
            (function(){
              var out = '';
              var v = document.querySelector('video');
              if (v) { try { v.muted = true; v.play(); } catch(e) {} }
              else {
                var btn = document.querySelector('.vjs-big-play-button, .jw-icon-display, [class*="big-play"], button[class*="play" i], div[class*="play" i]');
                if (btn) btn.click();
                var f = document.querySelector('iframe');
                if (f && f.src && f.src.indexOf('http') === 0) out = f.src;
              }
              return out;
            })();
        """.trimIndent()

        view.evaluateJavascript(js) { result ->
            val src = result?.trim('"')
            if (!waitingLogin && !streamFound && !src.isNullOrEmpty() && src != "null"
                && src != view.url && !iframeLoaded
            ) {
                iframeLoaded = true
                view.loadUrl(src)
                return@evaluateJavascript
            }
            clickAttempts++
            runOnUiThread {
                statusView.visibility = View.VISIBLE
                statusView.text = "Ловим поток… попытка $clickAttempts из 15"
            }
            if (clickAttempts < 15 && !streamFound && !waitingLogin && !isFinishing) {
                handler.postDelayed({ tryClickPlay(view) }, 1200)
            } else if (!streamFound && !waitingLogin && !isFinishing) {
                diagnose(view)
            }
        }
    }

    private fun diagnose(view: WebView) {
        val js = """
            (function(){
              var f = document.querySelector('iframe');
              return JSON.stringify({
                title: document.title,
                href: location.href,
                video: !!document.querySelector('video'),
                iframe: f ? f.src : '',
                playBtn: !!document.querySelector('[class*="play" i]'),
                cookies: document.cookie.length
              });
            })();
        """.trimIndent()
        view.evaluateJavascript(js) { r ->
            runOnUiThread {
                statusView.text = "Поток не найден. Диагностика:\n${r ?: "нет данных"}"
            }
        }
    }

    private fun playStream(url: String, headers: Map<String, String>) {
        val siteUrl = webView.url ?: pageUrl

        // Куки берём для домена ПОТОКА, а не страницы: именно их проверяет CDN.
        val streamCookies = CookieManager.getInstance().getCookie(url) ?: ""
        val cookies = if (streamCookies.isNotEmpty()) streamCookies
                      else CookieManager.getInstance().getCookie(siteUrl) ?: ""
        // Если в самом перехваченном запросе ехала кука — она приоритетнее всего
        val requestCookie = headers["Cookie"]
        val finalCookies = requestCookie ?: cookies

        StreamCache.put(
            pageUrl,
            ResolvedStream(
                url = url,
                referer = headers["Referer"] ?: pageUrl,
                expiresAt = System.currentTimeMillis() + 3 * 3600_000L
            )
        )

        val i = Intent(this, PlayerActivity::class.java)
        i.putExtra("url", url)
        i.putExtra("referer", headers["Referer"] ?: pageUrl)
        i.putExtra("user_agent", webView.settings.userAgentString)
        if (finalCookies.isNotEmpty()) i.putExtra("cookies", finalCookies)
        intent.getStringArrayListExtra("urls")?.let { i.putStringArrayListExtra("urls", it) }
        intent.getStringArrayListExtra("names")?.let { i.putStringArrayListExtra("names", it) }
        intent.getIntegerArrayListExtra("isPages")?.let { i.putIntegerArrayListExtra("isPages", it) }
        i.putExtra("index", intent.getIntExtra("index", 0))
        startActivity(i)
        finish()
    }

    override fun onBackPressed() {
        if (waitingLogin) { super.onBackPressed(); return }
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        webView.destroy()
        super.onDestroy()
    }
}

