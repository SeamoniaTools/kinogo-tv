package com.kinogotv.app.player

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream

object AdBlocker {

    private val blockedHostSuffixes = listOf(
        "21wiz.com",
        "weborama-tech.ru",
        "weborama.fr",
        "weborama.com",
        "adfox.ru",
        "buzzoola.com",
        "getaim.org",
        "distribrey.com",
        "ad-score.com",
        "tns-counter.ru",
        "myangular.life",
        "temptcdn.com",
        "pix-connect.com",
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "googletagmanager.com",
        "google-analytics.com",
        "adriver.ru",
        "betweendigital.com",
        "adhigh.net",
        "viadata.store",
        "beseed.ru",
        "nativeroll.tv",
        "pladform.ru",
        "videonow.ru",
        "moe.video",
        "adspyglass.com",
        "exoclick.com",
        "popads.net",
        "acint.net",
        "digitaltarget.ru",
        "hybrid.ai",
        "otm-r.com",
        "sape.ru",
        "mgid.com",
        "lentainform.com",
        "smi2.ru",
        "marketgid.com",
        "traforet.com",
        "kadam.net",
        "an.yandex.ru",
        "mc.yandex.ru",
        "bs.yandex.ru",
        "yabs.yandex.ru"
    )

    private val blockedUrlPatterns = listOf(
        "/vpaid",
        "vpaid2.js",
        "vpaid.js",
        "/vast.xml",
        "/vast?",
        "adfox",
        "yandex.ru/ads",
        "/preroll",
        "/midroll",
        "/postroll",
        "/pauseroll",
        "/event/ad",
        "/add-event/"
    )

    private const val EMPTY_VAST_XML =
        """<?xml version="1.0" encoding="UTF-8"?><VAST version="3.0"></VAST>"""

    fun isBlocked(url: String): Boolean {
        val lower = url.lowercase()
        val host = try {
            Uri.parse(lower).host.orEmpty()
        } catch (_: Exception) {
            ""
        }

        if (host.isNotBlank()) {
            for (suffix in blockedHostSuffixes) {
                if (host == suffix || host.endsWith(".$suffix")) {
                    return true
                }
            }
        }

        for (pattern in blockedUrlPatterns) {
            if (lower.contains(pattern)) {
                return true
            }
        }

        return false
    }

    fun createDummyResponse(request: WebResourceRequest): WebResourceResponse {
        val url = request.url.toString().lowercase()
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Credentials" to "true",
            "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
            "Cache-Control" to "no-store"
        )

        val isVastXml = url.contains("vast") ||
            url.contains("adfox") ||
            url.contains(".xml") ||
            request.requestHeaders["Accept"]?.contains("xml", true) == true

        val isJs = url.contains(".js") || url.contains("vpaid")

        return when {
            isVastXml -> WebResourceResponse(
                "application/xml",
                "UTF-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream(EMPTY_VAST_XML.toByteArray(Charsets.UTF_8))
            )
            isJs -> WebResourceResponse(
                "application/javascript",
                "UTF-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream("/* blocked */".toByteArray(Charsets.UTF_8))
            )
            else -> WebResourceResponse(
                "text/plain",
                "UTF-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream(ByteArray(0))
            )
        }
    }
}
