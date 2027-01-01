package com.alisa.iptvwebplayer

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class StreamResolver(private val context: Context) {

    suspend fun resolve(pageUrl: String, timeoutMs: Long = 12_000): ResolvedStream? =
        withContext(Dispatchers.Main) {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    val webView = WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.mediaPlaybackRequiresUserGesture = false
                        settings.domStorageEnabled = true
                        settings.userAgentString =
                            "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                    }

                    webView.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(
                            view: WebView, request: WebResourceRequest
                        ): WebResourceResponse? {
                            val url = request.url.toString()
                            if (url.contains(".m3u8") && !url.contains("chunklist")) {
                                val stream = ResolvedStream(
                                    url = url,
                                    referer = pageUrl,
                                    expiresAt = System.currentTimeMillis() + 3 * 3600_000L
                                )
                                StreamCache.put(pageUrl, stream)
                                if (cont.isActive) {
                                    cont.resume(stream)
                                    view.stopLoading()
                                }
                            }
                            return super.shouldInterceptRequest(view, request)
                        }
                    }

                    webView.loadUrl(pageUrl)
                    cont.invokeOnCancellation { webView.stopLoading(); webView.destroy() }
                }
            }
        }
}

               
         
