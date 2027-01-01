package com.alisa.iptvwebplayer

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity

class WebViewActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var streamFound = false
    private val handler = Handler(Looper.getMainLooper())
    private var pageUrl: String = ""
    private var clickAttempts = 0
    private var iframeLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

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

                // Ловим только плейлист, не сегменты потока
                val isPlaylist = low.contains(".m3u8") && !low.contains(".ts") && !low.contains("chunklist")
                        || low.contains(".mpd")
                if (!streamFound && isPlaylist) {
                    streamFound = true
                    val headers = HashMap(request.requestHeaders)
                    runOnUiThread { playStream(url, headers) }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                if (!streamFound) tryClickPlay(view)
            }
        }

        var target = intent.getStringExtra("url") ?: ""
        if (target.isEmpty()) { finish(); return }

        // Псевдо-ссылки из плейлиста превращаем в адреса сайтов
        if (target.startsWith("page://", true)) {
            target = target.removePrefix("page://").trimStart('/')
            if (!target.startsWith("http")) target = "https://$target"
        } else if (target.startsWith("limehd://", true)) {
            val slug = target.removePrefix("limehd://").trimStart('/')
            target = "https://limehd.tv/channel/$slug"
        } else if (target.startsWith("rutele://", true)) {
            val rest = target.removePrefix("rutele://").trimStart('/')
            target = if (rest.startsWith("http")) rest else "http://$rest"
        }

        pageUrl = target
        webView.loadUrl(target)

        // 20 секунд на поиск потока - потом честно выходим
        handler.postDelayed({
            if (!streamFound && !isFinishing) {
                android.widget.Toast.makeText(
                    this, "Поток не найден. Убедитесь, что вы вошли в аккаунт на сайте.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                finish()
            }
        }, 20_000)
    }

    private fun tryClickPlay(view: WebView) {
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
            // Если видео спрятано в iframe - один раз заходим прямо в него
            val src = result?.trim('"')
            if (!src.isNullOrEmpty() && src != "null" && src != view.url && !iframeLoaded) {
                iframeLoaded = true
                view.loadUrl(src)
                return@evaluateJavascript
            }
            clickAttempts++
            if (clickAttempts < 15 && !streamFound && !isFinishing) {
                handler.postDelayed({ if (!streamFound && !isFinishing) tryClickPlay(view) }, 1200)
            }
        }
    }

    private fun playStream(url: String, headers: Map<String, String>) {
        val siteUrl = webView.url ?: pageUrl
        val cookies = CookieManager.getInstance().getCookie(siteUrl) ?: ""

        // Кэшируем добытый поток: повторное включение канала будет мгновенным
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
        if (cookies.isNotEmpty()) i.putExtra("cookies", cookies)
        intent.getStringArrayListExtra("urls")?.let { i.putStringArrayListExtra("urls", it) }
        intent.getStringArrayListExtra("names")?.let { i.putStringArrayListExtra("names", it) }
        intent.getIntegerArrayListExtra("isPages")?.let { i.putIntegerArrayListExtra("isPages", it) }
        i.putExtra("index", intent.getIntExtra("index", 0))
        startActivity(i)
        finish()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        webView.destroy()
        super.onDestroy()
    }
}


     

 
