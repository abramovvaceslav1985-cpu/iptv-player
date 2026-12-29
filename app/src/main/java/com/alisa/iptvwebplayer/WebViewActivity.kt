package com.alisa.iptvwebplayer

import android.content.Intent
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity

class WebViewActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var streamFound = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.mediaPlaybackRequiresUserGesture = false

        webView.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val url = request.url.toString()
                val low = url.lowercase()

                if (!streamFound && (low.contains(".m3u8") || low.contains(".mpd"))) {
                    streamFound = true
                    runOnUiThread { playStream(url) }
                }
                return super.shouldInterceptRequest(view, request)
            }
        }

        val target = intent.getStringExtra("url") ?: "https://fonmusic.ru"
        webView.loadUrl(target)
    }

    private fun playStream(url: String) {
        val i = Intent(this, PlayerActivity::class.java)
        i.putExtra("url", url)
        startActivity(i)
        finish()
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }
}
