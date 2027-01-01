package com.alisa.iptvwebplayer

import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LimeLoginActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private val cookieManager by lazy { CookieManager.getInstance() }
    private var pollJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        cookieManager.setAcceptThirdPartyCookies(webView, true)
        setContentView(webView)
        webView.loadUrl("https://limehd.tv/login")

        startCookiePolling()
    }

    private fun startCookiePolling() {
        pollJob = lifecycleScope.launch {
            while (isActive) {
                val raw = cookieManager.getCookie("https://limehd.tv") ?: ""
                android.util.Log.d("LimeCookies", raw)
                val loggedIn = raw.split(";").any {
                    it.substringBefore("=").trim().lowercase()
                        .let { n -> n.contains("sess") || n.contains("token") || n.contains("auth") }
                }
                if (loggedIn) {
                    setResult(RESULT_OK, Intent().putExtra("cookies", raw))
                    finish()
                    return@launch
                }
                delay(1000)
            }
        }
    }

    override fun onBackPressed() {
        pollJob?.cancel()
        setResult(RESULT_CANCELED)
        super.onBackPressed()
    }
}
