package com.kinogotv.app.data

import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Replicates kinogo-films.vip external domain actualizer scripts:
 * - https://kodir2.github.io/actualize.js (updates CCDN / Collaps domains like api.datavex.ws -> api.corevia.ws)
 * - https://allohatv.github.io/replace.min.js (updates ACDN / Alloha domains if rotated)
 */
object BalancerActualizer {

    @Volatile
    private var initialized = false

    @Volatile
    private var collapsTargetHost: String = "api.corevia.ws"

    private val knownCollapsHosts = mutableSetOf(
        "api.datavex.ws",
        "api.namy.ws",
        "api.kinogram.best",
        "api.embess.ws",
        "api.delivembd.ws",
        "api.tobaco.ws",
        "api.luxembd.ws",
        "api.voidboost.cc"
    )

    private val allohaReplacements = mutableMapOf<String, String>()

    private val shortClient by lazy {
        KinogoRepository.httpClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .build()
    }

    fun ensureLoaded() {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            try {
                loadCollapsActualizer()
            } catch (_: Exception) {
            }
            try {
                loadAllohaReplacer()
            } catch (_: Exception) {
            }
            initialized = true
        }
    }

    private fun loadCollapsActualizer() {
        val req = Request.Builder()
            .url("https://kodir2.github.io/actualize.js")
            .header("User-Agent", KinogoRepository.USER_AGENT)
            .build()
        shortClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val js = resp.body?.string().orEmpty()
            // Look for api.<domain>.ws or similar replacement host inside actualize.js
            // Typically actualize.js defines an actual domain like "https://api.corevia.ws" or host "api.corevia.ws"
            val hostMatches = Regex("""api\.[a-z0-9\-]+\.[a-z]{2,6}""", RegexOption.IGNORE_CASE)
                .findAll(js)
                .map { it.value.lowercase() }
                .distinct()
                .toList()

            // Often actualize.js lists old domains in an array and the target domain in a variable (e.g. actualDomain / newDomain / replace)
            val targetRegex = Regex(
                """(?:actual|new|target|domain|host|replace\([^,]+,\s*)['"](?:https?://)?(api\.[a-z0-9\-]+\.[a-z]{2,6})""",
                RegexOption.IGNORE_CASE
            )
            val explicitTarget = targetRegex.find(js)?.groupValues?.getOrNull(1)?.lowercase()
            if (!explicitTarget.isNullOrBlank()) {
                collapsTargetHost = explicitTarget
            } else if (hostMatches.isNotEmpty()) {
                // If api.corevia.ws is in the script, prefer it or the last host defined
                collapsTargetHost = if ("api.corevia.ws" in hostMatches) "api.corevia.ws" else hostMatches.last()
            }
            hostMatches.forEach { h ->
                if (h != collapsTargetHost) knownCollapsHosts.add(h)
            }
        }
    }

    private fun loadAllohaReplacer() {
        val req = Request.Builder()
            .url("https://allohatv.github.io/replace.min.js")
            .header("User-Agent", KinogoRepository.USER_AGENT)
            .build()
        shortClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val js = resp.body?.string().orEmpty()
            // Look for explicit .replace("old.host", "new.host") pairs if present
            val pairRegex = Regex("""replace\(\s*['"]([a-z0-9.\-]+\.[a-z]{2,6})['"]\s*,\s*['"]([a-z0-9.\-]+\.[a-z]{2,6})['"]\s*\)""")
            pairRegex.findAll(js).forEach { m ->
                val from = m.groupValues[1].lowercase()
                val to = m.groupValues[2].lowercase()
                if (from != to) {
                    allohaReplacements[from] = to
                }
            }
        }
    }

    fun actualizeUrl(rawUrl: String, sourceKey: String): String {
        if (rawUrl.isBlank()) return rawUrl
        val normalized = when {
            rawUrl.startsWith("//") -> "https:$rawUrl"
            else -> rawUrl
        }
        ensureLoaded()
        return try {
            val uri = URI(normalized)
            val host = uri.host?.lowercase() ?: return normalized

            if (sourceKey.contains("collapse", true) || host in knownCollapsHosts || host == "api.datavex.ws") {
                if (host != collapsTargetHost && (host in knownCollapsHosts || host.startsWith("api."))) {
                    return normalized.replaceFirst(uri.host, collapsTargetHost)
                }
            }

            val mappedAlloha = allohaReplacements[host]
            if (!mappedAlloha.isNullOrBlank()) {
                return normalized.replaceFirst(uri.host, mappedAlloha)
            }

            normalized
        } catch (_: Exception) {
            normalized
        }
    }
}
