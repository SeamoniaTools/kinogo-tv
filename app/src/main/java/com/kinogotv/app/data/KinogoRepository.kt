package com.kinogotv.app.data

import android.content.Context
import android.util.Base64
import com.kinogotv.app.model.CatalogPage
import com.kinogotv.app.model.MovieCard
import com.kinogotv.app.model.MovieDetail
import com.kinogotv.app.model.PlayerSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object KinogoRepository {

    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 11; Mi TV Stick) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    private val yearToEfsId = ConcurrentHashMap<Int, Int>()
    private val countryToEfsId = ConcurrentHashMap<String, Int>().apply {
        put("сша", 1)
        put("россия", 2)
        put("великобритания", 3)
    }

    private val bootstrapClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private val googleDoh: DnsOverHttps by lazy {
        DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url("https://8.8.8.8/dns-query".toHttpUrl())
            .bootstrapDnsHosts(
                InetAddress.getByName("8.8.8.8"),
                InetAddress.getByName("8.8.4.4")
            )
            .includeIPv6(false)
            .build()
    }

    private val cloudflareDoh: DnsOverHttps by lazy {
        DnsOverHttps.Builder()
            .client(bootstrapClient)
            .url("https://1.1.1.1/dns-query".toHttpUrl())
            .bootstrapDnsHosts(
                InetAddress.getByName("1.1.1.1"),
                InetAddress.getByName("1.0.0.1")
            )
            .includeIPv6(false)
            .build()
    }

    /**
     * Router-friendly DNS resolver (OpenWrt Podkop/Forkop compatible):
     * 1. Queries System/Router DNS FIRST so OpenWrt dnsmasq nftset / FakeIP rules trigger properly!
     * 2. Falls back to Google / Cloudflare DoH only if system DNS fails to resolve.
     */
    private val smartDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            try {
                val sys = Dns.SYSTEM.lookup(hostname)
                if (sys.isNotEmpty()) {
                    val v4 = sys.filterIsInstance<Inet4Address>()
                    return v4.ifEmpty { sys }
                }
            } catch (_: Exception) {
            }
            try {
                val res = googleDoh.lookup(hostname).filterIsInstance<Inet4Address>()
                if (res.isNotEmpty()) return res
            } catch (_: Exception) {
            }
            try {
                val res = cloudflareDoh.lookup(hostname).filterIsInstance<Inet4Address>()
                if (res.isNotEmpty()) return res
            } catch (_: Exception) {
            }
            throw UnknownHostException(hostname)
        }
    }

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(smartDns)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private fun resolveUrl(baseUrl: String, href: String): String {
        val clean = href.trim()
        return when {
            clean.isBlank() -> ""
            clean.startsWith("http://") || clean.startsWith("https://") -> clean
            clean.startsWith("//") -> "https:$clean"
            clean.startsWith("/") -> "$baseUrl$clean"
            else -> "$baseUrl/$clean"
        }
    }

    private fun rawImgCandidate(img: Element?): String {
        if (img == null) return ""
        val candidates = listOf(
            img.attr("data-media-src"),
            img.attr("data-src"),
            img.attr("data-original"),
            img.attr("data-lazy-src"),
            img.attr("src")
        ).map { it.trim() }.filter { it.isNotBlank() && !it.startsWith("data:") }

        // Prefer real uploaded movie posters (/uploads/...) over any template icon/placeholder
        return candidates.firstOrNull { it.contains("/uploads/") } ?: candidates.firstOrNull().orEmpty()
    }

    private fun extractImageUrl(baseUrl: String, img: Element?): String {
        return resolveUrl(baseUrl, rawImgCandidate(img))
    }

    /**
     * Evaluates poster selectors strictly in priority order (NOT comma-joined CSS order,
     * which would accidentally match small rating/status <img> icons inside .s-top!).
     */
    private fun findPosterElement(container: Element): Element? {
        return container.selectFirst("a.s-img2 img")
            ?: container.selectFirst(".s-img2 img")
            ?: container.selectFirst("img.kinogo-lazy-image")
            ?: container.selectFirst(".r-img img")
            ?: container.selectFirst(".s-img img")
            ?: container.select("img").firstOrNull { rawImgCandidate(it).contains("/uploads/") }
    }

    private fun fetchDocument(
        url: String,
        referer: String? = null,
        efsCookie: String? = null,
        postEfsAjax: Boolean = false
    ): Document {
        fun buildReq(): Request {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.7,en;q=0.6")
            if (!referer.isNullOrBlank()) {
                builder.header("Referer", referer)
            }
            if (!efsCookie.isNullOrBlank()) {
                builder.header("Cookie", "efs=$efsCookie")
            }
            if (postEfsAjax) {
                builder.header("X-Requested-With", "XMLHttpRequest")
                builder.post(FormBody.Builder().add("efs", "1").build())
            }
            return builder.build()
        }

        httpClient.newCall(buildReq()).execute().use { resp ->
            val html = resp.body?.string().orEmpty()
            // DLE EasyFS sometimes returns HTTP 503 right after an AJAX filter POST even though the HTML body is complete!
            if (resp.isSuccessful || (resp.code == 503 && (html.contains("dle-content") || html.contains("article")))) {
                return Jsoup.parse(html, resp.request.url.toString())
            }
            if (resp.code == 503) {
                Thread.sleep(350)
                httpClient.newCall(buildReq()).execute().use { retryResp ->
                    val retryHtml = retryResp.body?.string().orEmpty()
                    if (retryResp.isSuccessful || retryHtml.contains("dle-content") || retryHtml.contains("article")) {
                        return Jsoup.parse(retryHtml, retryResp.request.url.toString())
                    }
                    throw IllegalStateException("HTTP ${retryResp.code}: ${retryResp.message}")
                }
            }
            throw IllegalStateException("HTTP ${resp.code}: ${resp.message}")
        }
    }

    private fun updateEfsYearMapFromDoc(doc: Document) {
        try {
            val b64 = doc.selectFirst("meta[name=efs]")?.attr("content")?.trim().orEmpty()
            if (b64.isBlank()) return
            val jsonStr = String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
            val root = JSONObject(jsonStr)
            val filterRoot = root.optJSONObject("filter") ?: return

            // Group 3: Years
            val yearsAvail = filterRoot.optJSONObject("3")?.optJSONObject("available")
            if (yearsAvail != null) {
                val keys = yearsAvail.keys()
                while (keys.hasNext()) {
                    val idStr = keys.next()
                    val yearVal = yearsAvail.optString(idStr).trim().toIntOrNull()
                    val idVal = idStr.toIntOrNull()
                    if (yearVal != null && idVal != null) {
                        yearToEfsId[yearVal] = idVal
                    }
                }
            }

            // Group 4: Countries (e.g. "2": "Россия")
            val countriesAvail = filterRoot.optJSONObject("4")?.optJSONObject("available")
            if (countriesAvail != null) {
                val keys = countriesAvail.keys()
                while (keys.hasNext()) {
                    val idStr = keys.next()
                    val nameVal = countriesAvail.optString(idStr).trim().lowercase()
                    val idVal = idStr.toIntOrNull()
                    if (nameVal.isNotBlank() && idVal != null) {
                        countryToEfsId[nameVal] = idVal
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    fun buildEfsCookie(
        efsPage: String,
        sort: String,
        genreId: Int?,
        years: List<Int> = emptyList(),
        countryName: String? = null
    ): String {
        val filterObj = JSONObject()
        if (efsPage == "main") {
            filterObj.put("1", JSONObject().put("current", JSONArray()).put("currentStrict", false))
        }
        val genreArr = JSONArray().apply {
            if (genreId != null) put(genreId)
        }
        val yearArr = JSONArray().apply {
            for (y in years) {
                val id = yearToEfsId[y] ?: (2027 - y)
                if (id > 0) put(id)
            }
        }
        val countryArr = JSONArray().apply {
            if (!countryName.isNullOrBlank()) {
                val cId = countryToEfsId[countryName.trim().lowercase()] ?: 2
                put(cId)
            }
        }
        filterObj.put("2", JSONObject().put("current", genreArr).put("currentStrict", false))
        filterObj.put("3", JSONObject().put("current", yearArr).put("currentStrict", false))
        filterObj.put("4", JSONObject().put("current", countryArr).put("currentStrict", false))
        filterObj.put("9", JSONObject().put("current", JSONArray()).put("currentStrict", false))

        val root = JSONObject()
            .put("page", efsPage)
            .put("sort", sort)
            .put("filter", filterObj)

        return Base64.encodeToString(root.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    suspend fun fetchCatalog(
        context: Context,
        pathOrUrl: String,
        efsCookie: String? = null
    ): CatalogPage = withContext(Dispatchers.IO) {
        executeWithMirrorFallback(context, pathOrUrl) { baseUrl, fullUrl ->
            val doc = fetchDocument(fullUrl, referer = baseUrl, efsCookie = efsCookie, postEfsAjax = false)
            parseCatalogDocument(baseUrl, doc, efsCookie)
        }
    }

    /**
     * Category-scoped Genre, Year, Country & Sort (KP/IMDb) filtering via DLE EasyFS.
     */
    suspend fun fetchFilteredCatalog(
        context: Context,
        efsBasePath: String,
        efsPage: String,
        sort: String,
        genreId: Int?,
        years: List<Int> = emptyList(),
        countryName: String? = null
    ): CatalogPage = withContext(Dispatchers.IO) {
        val cookie = buildEfsCookie(
            efsPage = efsPage,
            sort = sort,
            genreId = genreId,
            years = years,
            countryName = countryName
        )
        executeWithMirrorFallback(context, efsBasePath) { baseUrl, fullUrl ->
            val doc = fetchDocument(
                url = fullUrl,
                referer = fullUrl,
                efsCookie = cookie,
                postEfsAjax = true
            )
            parseCatalogDocument(baseUrl, doc, efsCookie = cookie)
        }
    }

    /**
     * Fetches a batch of random movies/series via /randos (which 302-redirects to a random detail page).
     */
    suspend fun fetchRandomBatch(context: Context, count: Int = 10): CatalogPage = withContext(Dispatchers.IO) {
        coroutineScope {
            val cards = (1..count).map {
                async {
                    try {
                        executeWithMirrorFallback(context, "/randos") { baseUrl, fullUrl ->
                            val detail = fetchDetailInternal(baseUrl, fullUrl)
                            detail.toCard()
                        }
                    } catch (_: Exception) {
                        null
                    }
                }
            }.awaitAll().filterNotNull().distinctBy { it.url }

            CatalogPage(items = cards, nextPageUrl = null, efsCookie = null)
        }
    }

    suspend fun search(context: Context, query: String): CatalogPage = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val searchPath = "/index.php?do=xsearch&q=$encoded"
        executeWithMirrorFallback(context, searchPath) { baseUrl, fullUrl ->
            val doc = fetchDocument(fullUrl, baseUrl)
            parseCatalogDocument(baseUrl, doc, efsCookie = null)
        }
    }

    /**
     * Tries the active mirror first; on network/connection failure, automatically checks fallback mirrors
     * (https://kinogo-films.vip <-> https://kinogo-films.vg) and switches active mirror if reachable!
     */
    private fun <T> executeWithMirrorFallback(
        context: Context,
        pathOrUrl: String,
        block: (baseUrl: String, fullUrl: String) -> T
    ): T {
        val primaryBase = AppPrefs.getBaseUrl(context)
        val relativePath = if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) {
            val matchedMirror = (listOf(primaryBase) + AppPrefs.BUILT_IN_MIRRORS)
                .firstOrNull { pathOrUrl.startsWith(it, ignoreCase = true) }
            if (matchedMirror != null) {
                pathOrUrl.substring(matchedMirror.length).ifBlank { "/" }
            } else {
                null
            }
        } else {
            if (pathOrUrl.startsWith("/")) pathOrUrl else "/$pathOrUrl"
        }

        val candidates = buildList {
            add(primaryBase)
            if (relativePath != null) {
                for (m in AppPrefs.BUILT_IN_MIRRORS) {
                    if (!m.equals(primaryBase, ignoreCase = true)) add(m)
                }
            }
        }

        var lastError: Exception? = null
        for ((index, candidateBase) in candidates.withIndex()) {
            val targetUrl = if (relativePath != null) "$candidateBase$relativePath" else resolveUrl(candidateBase, pathOrUrl)
            try {
                val result = block(candidateBase, targetUrl)
                if (index > 0) {
                    AppPrefs.setBaseUrl(context, candidateBase)
                }
                return result
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw (lastError ?: IllegalStateException("Все зеркала недоступны"))
    }

    private fun parseCatalogDocument(baseUrl: String, doc: Document, efsCookie: String?): CatalogPage {
        updateEfsYearMapFromDoc(doc)
        val cards = mutableListOf<MovieCard>()

        // 1. Standard DLE listing cards (#dle-content article.short)
        val articles = doc.select("#dle-content article.short, article.short")
        for (art in articles) {
            val linkEl = art.selectFirst(".s-top h2 a")
                ?: art.selectFirst("h2 a")
                ?: art.selectFirst(".s-title a")
                ?: continue
            val movieUrl = resolveUrl(baseUrl, linkEl.attr("href"))
            val rawTitle = linkEl.text().trim()
            if (movieUrl.isBlank() || rawTitle.isBlank()) continue

            val posterUrl = extractImageUrl(baseUrl, findPosterElement(art))

            var year = ""
            var genre = ""
            var kpRating = ""
            var imdbRating = ""
            var qualityOrSeries = ""

            for (line in art.select(".st-line")) {
                val text = line.text().trim()
                val greenBadge = line.selectFirst("span[style*=92c980]")?.text()?.trim().orEmpty()
                if (greenBadge.isNotBlank() && qualityOrSeries.isBlank()) {
                    qualityOrSeries = greenBadge
                }
                when {
                    text.startsWith("Год выхода:", ignoreCase = true) -> {
                        year = text.substringAfter(":").trim()
                    }
                    text.startsWith("Жанр:", ignoreCase = true) -> {
                        genre = text.substringAfter(":").trim()
                    }
                    text.contains("КиноПоиск:", ignoreCase = true) -> {
                        val rawRate = text.substringAfter("КиноПоиск:").trim().substringBefore(" ").trim()
                        if (rawRate.isNotBlank()) kpRating = rawRate
                    }
                    text.contains("IMDb:", ignoreCase = true) -> {
                        val rawRate = text.substringAfter("IMDb:").trim().substringBefore(" ").trim()
                        if (rawRate.isNotBlank()) imdbRating = rawRate
                    }
                    text.startsWith("Качество:", ignoreCase = true) && qualityOrSeries.isBlank() -> {
                        qualityOrSeries = text.substringAfter(":").trim()
                    }
                }
            }

            val ratingLabel = when {
                kpRating.isNotBlank() -> "КП $kpRating"
                imdbRating.isNotBlank() -> "IMDb $imdbRating"
                else -> {
                    val siteRate = art.selectFirst(".s-rate-real")?.text()?.substringBefore("/")?.trim().orEmpty()
                    if (siteRate.isNotBlank()) "★ $siteRate" else ""
                }
            }

            val isSeries = qualityOrSeries.contains("сезон", ignoreCase = true) ||
                qualityOrSeries.contains("серия", ignoreCase = true) ||
                rawTitle.contains("сезон", ignoreCase = true)

            val secondaryImdb = if (kpRating.isNotBlank() && imdbRating.isNotBlank()) {
                "IMDb $imdbRating"
            } else {
                ""
            }

            cards.add(
                MovieCard(
                    url = movieUrl,
                    title = rawTitle,
                    posterUrl = posterUrl,
                    year = year,
                    genre = genre,
                    rating = ratingLabel,
                    imdbRating = secondaryImdb,
                    qualityOrSeries = qualityOrSeries,
                    isSeries = isSeries
                )
            )
        }

        // 2. Curated Top Lists (/top_films.html, /topserials.html, etc. -> .rels-c a.rel-item2)
        if (cards.isEmpty()) {
            val rankedItems = doc.select(".rels-c a.rel-item2, a.rel-item2")
            rankedItems.forEachIndexed { idx, item ->
                val movieUrl = resolveUrl(baseUrl, item.attr("href"))
                val titleEl = item.selectFirst(".r-title")
                val spanBadge = titleEl?.selectFirst("span")?.text()?.trim()?.trim('(', ')').orEmpty()
                val fullTitle = titleEl?.text()?.trim().orEmpty().ifBlank {
                    item.selectFirst("img")?.attr("alt")?.trim().orEmpty()
                }
                if (movieUrl.isBlank() || fullTitle.isBlank()) return@forEachIndexed

                val posterUrl = extractImageUrl(baseUrl, findPosterElement(item))
                val isSeries = spanBadge.contains("сезон", true) || fullTitle.contains("сезон", true)

                cards.add(
                    MovieCard(
                        url = movieUrl,
                        title = fullTitle,
                        posterUrl = posterUrl,
                        year = "",
                        genre = if (isSeries) "Топ сериалов" else "Топ фильмов",
                        rating = "#${idx + 1}",
                        qualityOrSeries = spanBadge,
                        isSeries = isSeries
                    )
                )
            }
        }

        // 3. Single Detail Page fallback (e.g. direct redirect)
        if (cards.isEmpty() && doc.selectFirst("article.full, article.short2.full") != null) {
            val detail = parseDetailDocument(baseUrl, doc.location().ifBlank { baseUrl }, doc)
            if (detail.title.isNotBlank()) {
                cards.add(detail.toCard())
            }
        }

        // Parse pagination (.bottom-nav): find active <span>N</span> and pick the link for N+1
        var nextPageUrl: String? = null
        val nav = doc.selectFirst(".bottom-nav")
        if (nav != null) {
            val currentSpan = nav.select("span").firstOrNull { it.text().trim().all(Char::isDigit) }
            val currentNum = currentSpan?.text()?.trim()?.toIntOrNull()
            if (currentNum != null) {
                val targetStr = (currentNum + 1).toString()
                val nextLink = nav.select("a[href]").firstOrNull { it.text().trim() == targetStr }
                if (nextLink != null) {
                    nextPageUrl = resolveUrl(baseUrl, nextLink.attr("href"))
                }
            }
        }

        return CatalogPage(items = cards, nextPageUrl = nextPageUrl, efsCookie = efsCookie)
    }

    suspend fun fetchDetail(context: Context, movieUrl: String): MovieDetail = withContext(Dispatchers.IO) {
        executeWithMirrorFallback(context, movieUrl) { baseUrl, fullUrl ->
            fetchDetailInternal(baseUrl, fullUrl)
        }
    }

    private fun fetchDetailInternal(baseUrl: String, fullUrl: String): MovieDetail {
        val doc = fetchDocument(fullUrl, baseUrl)
        val effectiveUrl = doc.location().takeIf { it.startsWith("http") } ?: fullUrl
        return parseDetailDocument(baseUrl, effectiveUrl, doc)
    }

    private fun parseDetailDocument(baseUrl: String, fullUrl: String, doc: Document): MovieDetail {
        val root = doc.selectFirst("article.full, article.short2, #dle-content") ?: doc
        val title = root.selectFirst(".s-top h1, h1")?.text()?.trim().orEmpty().ifBlank { doc.title() }

        val posterUrl = extractImageUrl(baseUrl, findPosterElement(root))

        var year = ""
        var country = ""
        var genre = ""
        var qualityOrSeries = ""
        var kpRating = ""
        var imdbRating = ""
        var duration = ""
        var dubbing = ""
        var director = ""
        var actors = ""

        val metaElements = root.select(".f-cols .st-line, .razmer .st-line, .st-desc-list")
        for (el in metaElements) {
            val green = el.selectFirst("span[style*=92c980]")?.text()?.trim().orEmpty()
            if (green.isNotBlank() && qualityOrSeries.isBlank()) {
                qualityOrSeries = green
            }

            val rawHtmlLines = el.html().split(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE))
            for (fragment in rawHtmlLines) {
                val text = Jsoup.parse(fragment).text().trim()
                when {
                    text.startsWith("Год выхода:", true) -> year = text.substringAfter(":").trim()
                    text.startsWith("Страна:", true) -> country = text.substringAfter(":").trim()
                    text.startsWith("Жанр:", true) -> genre = text.substringAfter(":").trim()
                    text.startsWith("Качество:", true) && qualityOrSeries.isBlank() ->
                        qualityOrSeries = text.substringAfter(":").trim()
                    text.startsWith("КиноПоиск:", true) ->
                        kpRating = text.substringAfter(":").trim().substringBefore(" ").trim()
                    text.startsWith("IMDb:", true) ->
                        imdbRating = text.substringAfter(":").trim().substringBefore(" ").trim()
                    text.startsWith("Продолжительность:", true) ->
                        duration = text.substringAfter(":").trim()
                    text.startsWith("Перевод:", true) ->
                        dubbing = text.substringAfter(":").trim()
                    text.startsWith("Режиссер:", true) ->
                        director = text.substringAfter(":").trim()
                    text.startsWith("Актеры:", true) ->
                        actors = text.substringAfter(":").trim()
                }
            }
        }

        val descEl = root.selectFirst(".f-text > .st-line.st-desc > div, .f-text .st-line.st-desc, .st-desc")
        val description = descEl?.text()?.trim().orEmpty()

        val sources = mutableListOf<PlayerSource>()
        val tabElements = root.select("ul.js-player-tabs li, .player-tabs li")
        for (tab in tabElements) {
            val rawSrc = tab.attr("data-src").ifBlank { tab.attr("data-url") }.trim()
            if (rawSrc.isBlank()) continue
            val label = tab.text().trim().ifBlank { "Плеер ${sources.size + 1}" }
            val sourceKey = tab.attr("data-kinogo-source").trim().ifBlank { label.lowercase() }
            val providerId = tab.attr("data-provider").trim()
            val isTrailer = providerId == "5" ||
                label.contains("трейлер", ignoreCase = true) ||
                rawSrc.contains("youtube.com", ignoreCase = true) ||
                rawSrc.contains("/trailer/", ignoreCase = true)

            val actualUrl = BalancerActualizer.actualizeUrl(rawSrc, sourceKey)
            sources.add(
                PlayerSource(
                    label = label,
                    sourceKey = sourceKey,
                    embedUrl = actualUrl,
                    isTrailer = isTrailer
                )
            )
        }

        if (sources.isEmpty()) {
            val iframe = root.selectFirst(".js-player-container iframe, .f-player iframe, iframe.kinogo-lazy-frame")
            if (iframe != null) {
                val rawSrc = iframe.attr("data-media-src").ifBlank { iframe.attr("src") }.trim()
                if (rawSrc.isNotBlank()) {
                    sources.add(
                        PlayerSource(
                            label = "Основной плеер",
                            sourceKey = "default",
                            embedUrl = BalancerActualizer.actualizeUrl(rawSrc, "collapse"),
                            isTrailer = false
                        )
                    )
                }
            }
        }

        val isSeries = qualityOrSeries.contains("сезон", true) ||
            qualityOrSeries.contains("серия", true) ||
            title.contains("сезон", true) ||
            root.selectFirst(".kge-area, table.release-schedule__table") != null

        return MovieDetail(
            url = fullUrl,
            title = title,
            posterUrl = posterUrl,
            year = year,
            country = country,
            genre = genre,
            qualityOrSeries = qualityOrSeries,
            kpRating = kpRating,
            imdbRating = imdbRating,
            duration = duration,
            dubbing = dubbing,
            director = director,
            actors = actors,
            description = description,
            sources = sources,
            isSeries = isSeries
        )
    }
}
