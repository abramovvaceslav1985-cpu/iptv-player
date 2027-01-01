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
    private var pendingUrl: String? = null
    private var pendingHeaders: MutableMap<String, String> = mutableMapOf()
    private var pageUrl: String = ""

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
                    // Заголовки запроса нужны для потоков с проверкой Referer
                    val headers = HashMap(request.requestHeaders)
                    runOnUiThread { playStream(url, headers) }
                }
                return super.shouldInterceptRequest(view, request)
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
            if (!rest.startsWith("http")) target = "http://$rest" else target = rest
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

    private fun playStream(url: String, headers: Map<String, String>) {
        // Куки — с домена текущей страницы, а не жёстко с одного сайта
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
        // Передаём список каналов - кнопки prev/next продолжат работать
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
