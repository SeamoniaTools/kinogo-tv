package com.kinogotv.app.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.media3.common.MimeTypes
import com.kinogotv.app.data.KinogoRepository
import com.kinogotv.app.model.CapturedStream
import java.io.File
import java.net.URI

class StreamSnifferHelper(
    private val context: Context,
    private val refererPageUrl: String,
    private val autoClickPlay: Boolean,
    private val onStreamCaptured: (CapturedStream) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastDeliveredUrl: String = ""

    @SuppressLint("SetJavaScriptEnabled")
    fun attachToWebView(webView: WebView, embedUrl: String) {
        webView.setBackgroundColor(Color.BLACK)

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            userAgentString = KinogoRepository.USER_AGENT
            setSupportMultipleWindows(false) // Block popups & clickunders!
            javaScriptCanOpenWindowsAutomatically = false
            loadWithOverviewMode = true
            useWideViewPort = true
            cacheMode = WebSettings.LOAD_DEFAULT
        }

        webView.addJavascriptInterface(JsBridge(), "KinogoBridge")

        webView.webChromeClient = object : WebChromeClient() {
            override fun getDefaultVideoPoster(): Bitmap =
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }

        webView.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (AdBlocker.isBlocked(url)) return true
                // Prevent top-level navigation to external ad/casino landing pages
                if (request.isForMainFrame) {
                    val embedHost = try { Uri.parse(embedUrl).host.orEmpty() } catch (_: Exception) { "" }
                    val targetHost = request.url.host.orEmpty()
                    if (embedHost.isNotBlank() && targetHost.isNotBlank() && targetHost != embedHost) {
                        // Allow known balancer redirect mirrors (.ws, .cc, .live, .me), block arbitrary popups
                        val looksLikeBalancer = url.contains("/embed/") || url.contains("token_movie=")
                        if (!looksLikeBalancer) return true
                    }
                }
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? {
                val url = request.url.toString()

                if (AdBlocker.isBlocked(url)) {
                    return AdBlocker.createDummyResponse(request)
                }

                checkAndDeliverNetworkStream(url, request.requestHeaders)
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                injectHooks(view)
            }

            override fun onPageFinished(view: WebView, url: String?) {
                super.onPageFinished(view, url)
                injectHooks(view)
                if (autoClickPlay) {
                    scheduleAutoPlayClicks(view)
                }
            }
        }

        val headers = mapOf(
            "Referer" to refererPageUrl
        )
        webView.loadUrl(embedUrl, headers)
    }

    private fun checkAndDeliverNetworkStream(url: String, reqHeaders: Map<String, String>?) {
        val lower = url.lowercase()
        val pathOnly = lower.substringBefore("?")

        val isHls = pathOnly.endsWith(".m3u8") || lower.contains(".m3u8?")
        val isDash = pathOnly.endsWith(".mpd") || lower.contains(".mpd?")
        val isMp4 = (pathOnly.endsWith(".mp4") || lower.contains(".mp4?")) &&
            !lower.contains("thumb") &&
            !lower.contains("preview") &&
            !lower.contains("vpaid") &&
            !lower.contains("preroll")

        if (!isHls && !isDash && !isMp4) return

        // Avoid overwriting a master HLS playlist with a single chunklist sub-variant right after
        if (isHls && lastDeliveredUrl.contains("master", true) && !lower.contains("master")) {
            return
        }
        if (url == lastDeliveredUrl) return
        lastDeliveredUrl = url

        val mime = when {
            isHls -> MimeTypes.APPLICATION_M3U8
            isDash -> MimeTypes.APPLICATION_MPD
            else -> null
        }

        val cleanHeaders = mutableMapOf<String, String>()
        reqHeaders?.forEach { (k, v) ->
            if (k.equals("Referer", true) ||
                k.equals("Origin", true) ||
                k.equals("User-Agent", true)
            ) {
                cleanHeaders[k] = v
            }
        }
        if ("User-Agent" !in cleanHeaders) {
            cleanHeaders["User-Agent"] = KinogoRepository.USER_AGENT
        }

        val captured = CapturedStream(
            streamUrl = url,
            mimeType = mime,
            headers = cleanHeaders,
            isLocalFile = false
        )
        mainHandler.post { onStreamCaptured(captured) }
    }

    private fun injectHooks(webView: WebView) {
        val js = """
            (function() {
                if (window.__kinogoHooked) return;
                window.__kinogoHooked = true;

                // Hide annoying overlay banners inside player iframes
                try {
                    const style = document.createElement('style');
                    style.textContent = `
                        a[target="_blank"]:not([class*="player"]),
                        [id*="adfox"], [class*="vast"], [class*="vpaid"], [class*="preroll"] {
                            display: none !important;
                            pointer-events: none !important;
                        }
                    `;
                    (document.head || document.documentElement).appendChild(style);
                } catch(e) {}

                // Block window.open popups
                window.open = function() { return null; };

                // Hook Blob creation to catch in-memory decrypted HLS (#EXTM3U) or DASH (<MPD) manifests!
                const OrigBlob = window.Blob;
                window.Blob = function(parts, options) {
                    try {
                        if (parts && parts.length) {
                            let text = '';
                            for (let i = 0; i < parts.length; i++) {
                                if (typeof parts[i] === 'string') text += parts[i];
                            }
                            if (text.indexOf('#EXTM3U') !== -1) {
                                window.KinogoBridge.onInlineManifest('hls', text, window.location.href);
                            } else if (text.indexOf('<MPD') !== -1 && text.indexOf('</MPD>') !== -1) {
                                window.KinogoBridge.onInlineManifest('dash', text, window.location.href);
                            }
                        }
                    } catch (e) {}
                    return new OrigBlob(parts, options);
                };
                window.Blob.prototype = OrigBlob.prototype;
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
    }

    private fun scheduleAutoPlayClicks(webView: WebView) {
        val clickJs = """
            (function() {
                try {
                    const selectors = [
                        '.play', '.play-btn', '.play-button', '.vjs-big-play-button',
                        '[class*="big-play"]', '[class*="play_button"]', '[aria-label*="Play"]',
                        '[aria-label*="Воспроизвести"]', 'button[class*="play"]', '.venom-play'
                    ];
                    for (const sel of selectors) {
                        const el = document.querySelector(sel);
                        if (el) { el.click(); }
                    }
                    const vid = document.querySelector('video');
                    if (vid && vid.paused) {
                        vid.muted = false;
                        const p = vid.play();
                        if (p && p.catch) p.catch(function(){});
                    }
                    // Fallback: click center of player container
                    const cx = window.innerWidth / 2;
                    const cy = window.innerHeight / 2;
                    const centerEl = document.elementFromPoint(cx, cy);
                    if (centerEl && centerEl.tagName !== 'VIDEO') {
                        centerEl.click();
                    }
                } catch(e) {}
            })();
        """.trimIndent()

        listOf(500L, 1400L, 2600L).forEach { delay ->
            mainHandler.postDelayed({
                if (lastDeliveredUrl.isBlank()) {
                    try {
                        webView.evaluateJavascript(clickJs, null)
                    } catch (_: Exception) {
                    }
                }
            }, delay)
        }
    }

    inner class JsBridge {
        @JavascriptInterface
        fun onInlineManifest(type: String, manifestText: String, pageUrl: String) {
            if (manifestText.isBlank()) return
            try {
                val origin = try {
                    val u = URI(pageUrl)
                    "${u.scheme}://${u.host}"
                } catch (_: Exception) {
                    ""
                }

                val ext = if (type == "dash") "mpd" else "m3u8"
                val outFile = File(context.cacheDir, "captured_inline_${System.currentTimeMillis()}.$ext")
                val normalizedText = if (type == "hls") {
                    resolveRelativeHlsLines(manifestText, pageUrl)
                } else {
                    manifestText
                }
                outFile.writeText(normalizedText, Charsets.UTF_8)

                val fileUri = Uri.fromFile(outFile).toString()
                lastDeliveredUrl = fileUri

                val headers = mutableMapOf(
                    "User-Agent" to KinogoRepository.USER_AGENT
                )
                if (pageUrl.isNotBlank()) headers["Referer"] = pageUrl
                if (origin.isNotBlank()) headers["Origin"] = origin

                val captured = CapturedStream(
                    streamUrl = fileUri,
                    mimeType = if (type == "dash") MimeTypes.APPLICATION_MPD else MimeTypes.APPLICATION_M3U8,
                    headers = headers,
                    isLocalFile = true
                )
                mainHandler.post { onStreamCaptured(captured) }
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveRelativeHlsLines(m3u8: String, basePageUrl: String): String {
        val baseUri = try { URI(basePageUrl) } catch (_: Exception) { return m3u8 }
        return m3u8.lineSequence().joinToString("\n") { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") ||
                trimmed.startsWith("http://") || trimmed.startsWith("https://")
            ) {
                line
            } else {
                try {
                    baseUri.resolve(trimmed).toString()
                } catch (_: Exception) {
                    line
                }
            }
        }
    }

    companion object {
        fun destroyWebViewSafely(webView: WebView?) {
            if (webView == null) return
            try {
                (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.clearHistory()
                webView.removeAllViews()
                webView.destroy()
            } catch (_: Exception) {
            }
        }
    }
}
