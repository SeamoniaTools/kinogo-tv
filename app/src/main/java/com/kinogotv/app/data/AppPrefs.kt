package com.kinogotv.app.data

import android.content.Context
import com.kinogotv.app.model.MovieCard
import com.kinogotv.app.model.WatchEntry
import org.json.JSONArray

object AppPrefs {
    private const val PREFS_NAME = "kinogo_tv_prefs"
    const val DEFAULT_BASE_URL = "https://kinogo-films.vip"
    const val MIRROR_VG_URL = "https://kinogo-films.vg"

    val BUILT_IN_MIRRORS = listOf(
        DEFAULT_BASE_URL,
        MIRROR_VG_URL
    )

    private const val KEY_BASE_URL = "base_url"
    private const val KEY_FAVORITES = "favorites_v1"
    private const val KEY_HISTORY = "history_v1"
    private const val KEY_AUTO_EXO = "auto_exo_handoff"
    private const val KEY_PREFERRED_BALANCER = "preferred_balancer"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getBaseUrl(context: Context): String {
        val raw = prefs(context).getString(KEY_BASE_URL, DEFAULT_BASE_URL)?.trim().orEmpty()
        if (raw.isBlank()) return DEFAULT_BASE_URL
        val withScheme = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        return withScheme.trimEnd('/')
    }

    fun setBaseUrl(context: Context, url: String) {
        val cleaned = url.trim().trimEnd('/')
        val normalized = when {
            cleaned.isBlank() -> DEFAULT_BASE_URL
            cleaned.startsWith("http://") || cleaned.startsWith("https://") -> cleaned
            else -> "https://$cleaned"
        }
        prefs(context).edit().putString(KEY_BASE_URL, normalized).apply()
    }

    fun isAutoExoEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_EXO, false)

    fun setAutoExoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_EXO, enabled).apply()
    }

    fun getPreferredBalancer(context: Context): String =
        prefs(context).getString(KEY_PREFERRED_BALANCER, "collapse") ?: "collapse"

    fun setPreferredBalancer(context: Context, sourceKey: String) {
        if (sourceKey.isNotBlank()) {
            prefs(context).edit().putString(KEY_PREFERRED_BALANCER, sourceKey).apply()
        }
    }

    // Normalize path key so favorites & history survive mirror domain changes!
    fun pathKey(url: String): String {
        val idx = url.indexOf("://")
        val afterScheme = if (idx >= 0) url.substring(idx + 3) else url
        val slashIdx = afterScheme.indexOf('/')
        return if (slashIdx >= 0) afterScheme.substring(slashIdx) else "/$afterScheme"
    }

    fun resolveWithCurrentMirror(context: Context, storedUrl: String): String {
        if (storedUrl.isBlank()) return ""
        val key = pathKey(storedUrl)
        return "${getBaseUrl(context)}$key"
    }

    // --- Favorites ---
    fun getFavorites(context: Context): List<MovieCard> {
        val raw = prefs(context).getString(KEY_FAVORITES, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val base = getBaseUrl(context)
            buildList {
                for (i in 0 until arr.length()) {
                    val c = MovieCard.fromJson(arr.getJSONObject(i))
                    val fixedPoster = if (c.posterUrl.isNotBlank()) "${base}${pathKey(c.posterUrl)}" else ""
                    add(c.copy(url = "$base${pathKey(c.url)}", posterUrl = fixedPoster))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun isFavorite(context: Context, movieUrl: String): Boolean {
        val target = pathKey(movieUrl)
        return getFavorites(context).any { pathKey(it.url) == target }
    }

    fun toggleFavorite(context: Context, card: MovieCard): Boolean {
        val current = getFavorites(context).toMutableList()
        val target = pathKey(card.url)
        val existingIdx = current.indexOfFirst { pathKey(it.url) == target }
        val added = if (existingIdx >= 0) {
            current.removeAt(existingIdx)
            false
        } else {
            current.add(0, card)
            true
        }
        val arr = JSONArray()
        current.take(200).forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(KEY_FAVORITES, arr.toString()).apply()
        return added
    }

    // --- Watch History & Playback Position ---
    fun getHistory(context: Context): List<WatchEntry> {
        val raw = prefs(context).getString(KEY_HISTORY, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val base = getBaseUrl(context)
            buildList {
                for (i in 0 until arr.length()) {
                    val entry = WatchEntry.fromJson(arr.getJSONObject(i))
                    val c = entry.card
                    val fixedPoster = if (c.posterUrl.isNotBlank()) "$base${pathKey(c.posterUrl)}" else ""
                    add(entry.copy(card = c.copy(url = "$base${pathKey(c.url)}", posterUrl = fixedPoster)))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getWatchEntry(context: Context, movieUrl: String): WatchEntry? {
        val target = pathKey(movieUrl)
        return getHistory(context).firstOrNull { pathKey(it.card.url) == target }
    }

    fun saveWatchProgress(
        context: Context,
        card: MovieCard,
        positionMs: Long,
        durationMs: Long,
        balancerKey: String
    ) {
        val current = getHistory(context).toMutableList()
        val target = pathKey(card.url)
        val prev = current.firstOrNull { pathKey(it.card.url) == target }
        current.removeAll { pathKey(it.card.url) == target }

        val finalPos = if (positionMs > 0L) positionMs else (prev?.positionMs ?: 0L)
        val finalDur = if (durationMs > 0L) durationMs else (prev?.durationMs ?: 0L)
        val finalBalancer = balancerKey.ifBlank { prev?.lastBalancerKey ?: "" }

        current.add(
            0,
            WatchEntry(
                card = card,
                positionMs = finalPos,
                durationMs = finalDur,
                lastBalancerKey = finalBalancer,
                updatedAt = System.currentTimeMillis()
            )
        )
        val arr = JSONArray()
        current.take(150).forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun clearHistory(context: Context) {
        prefs(context).edit().remove(KEY_HISTORY).apply()
    }
}
