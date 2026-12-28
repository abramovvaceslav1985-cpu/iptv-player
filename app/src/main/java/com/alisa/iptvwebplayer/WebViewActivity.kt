package com.alisa.iptvwebplayer

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast

class WebViewActivity : Activity() {

    private lateinit var webView: WebView
    private var fullscreenView: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_web)
        webView = findViewById(R.id.webView)
        webView.setBackgroundColor(Color.BLACK)

        // Экран не гаснет, пока играет видео
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            // HTTP-видео с HTTPS-страниц не блокируется — частая история у IPTV-сайтов
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            userAgentString = "Mozilla/5.0 (Linux; Android 10; SMART-TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?, request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString() ?: return false
                // Прямую ссылку на поток, найденную на странице, играем в ExoPlayer
                if (MainActivity.isDirectStream(url)) {
                    startActivity(
                        Intent(this@WebViewActivity, PlayerActivity::class.java)
                            .putExtra("url", url)
                            .putExtra("index", intent.getIntExtra("index", -1))
                            .putStringArrayListExtra("urls", intent.getStringArrayListExtra("urls"))
                            .putStringArrayListExtra("names", intent.getStringArrayListExtra("names"))
                    )
                    return true
                }
                // Телефон, почта, маркет — наружу, в систему
                if (!url.startsWith("http")) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                    } catch (_: Exception) { }
                    return true
                }
                return false
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            // Кнопка "развернуть" в плеере сайта — видео на весь экран
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullscreenView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                webView.visibility = View.INVISIBLE
                fullscreenView = view
                addContentView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                fullscreenCallback = callback
            }

            override fun onHideCustomView() {
                fullscreenView?.let {
                    (it.parent as? ViewGroup)?.removeView(it)
                    fullscreenView = null
                    fullscreenCallback?.onCustomViewHidden()
                    webView.visibility = View.VISIBLE
                }
            }
        }

        val url = intent.getStringExtra("url")
        if (url.isNullOrBlank()) {
            Toast.makeText(this, "Не указана ссылка для открытия", Toast.LENGTH_SHORT).show()
            finish()
        } else {
            webView.loadUrl(url)
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        // Назад первым делом закрывает полноэкранное видео сайта
        if (keyCode == KeyEvent.KEYCODE_BACK && fullscreenView != null) {
            fullscreenCallback?.onCustomViewHidden()
            fullscreenView?.let { (it.parent as? ViewGroup)?.removeView(it) }
            fullscreenView = null
            webView.visibility = View.VISIBLE
            return true
        }
        // Пока видео не на весь экран — пульт листает страницу
        if (fullscreenView == null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_DOWN -> { webView.pageDown(false); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { webView.pageUp(false); return true }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        webView.onPause() // видео и звук ставятся на паузу при уходе с экрана
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        webView.apply {
            loadUrl("about:blank")
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        super.onDestroy()
    }
}
