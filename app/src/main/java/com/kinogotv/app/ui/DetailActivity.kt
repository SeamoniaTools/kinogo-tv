package com.kinogotv.app.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.kinogotv.app.R
import com.kinogotv.app.data.AppPrefs
import com.kinogotv.app.data.KinogoRepository
import com.kinogotv.app.model.MovieCard
import com.kinogotv.app.model.MovieDetail
import com.kinogotv.app.model.PlayerSource
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class DetailActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_CARD_JSON = "extra_card_json"
    }

    private lateinit var ivPoster: ImageView
    private lateinit var tvResumeStatus: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvKpBadge: TextView
    private lateinit var tvImdbBadge: TextView
    private lateinit var tvQuality: TextView
    private lateinit var tvMetaShort: TextView
    private lateinit var balancerContainer: LinearLayout
    private lateinit var btnPlayExo: TextView
    private lateinit var btnPlayBalancer: TextView
    private lateinit var btnFavorite: TextView
    private lateinit var btnBack: TextView
    private lateinit var tvInfoLines: TextView
    private lateinit var tvDescription: TextView
    private lateinit var loadingView: View

    private lateinit var initialCard: MovieCard
    private var loadedDetail: MovieDetail? = null
    private var selectedSourceIndex: Int = 0
    private val chipViews = mutableListOf<TextView>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)

        val rawJson = intent.getStringExtra(EXTRA_CARD_JSON).orEmpty()
        initialCard = try {
            MovieCard.fromJson(JSONObject(rawJson))
        } catch (_: Exception) {
            finish()
            return
        }

        ivPoster = findViewById(R.id.ivDetailPoster)
        tvResumeStatus = findViewById(R.id.tvResumeStatus)
        tvTitle = findViewById(R.id.tvDetailTitle)
        tvKpBadge = findViewById(R.id.tvKpBadge)
        tvImdbBadge = findViewById(R.id.tvImdbBadge)
        tvQuality = findViewById(R.id.tvDetailQuality)
        tvMetaShort = findViewById(R.id.tvDetailMetaShort)
        balancerContainer = findViewById(R.id.balancerChipsContainer)
        btnPlayExo = findViewById(R.id.btnPlayExo)
        btnPlayBalancer = findViewById(R.id.btnPlayBalancer)
        btnFavorite = findViewById(R.id.btnFavorite)
        btnBack = findViewById(R.id.btnBackDetail)
        tvInfoLines = findViewById(R.id.tvDetailInfoLines)
        tvDescription = findViewById(R.id.tvDetailDescription)
        loadingView = findViewById(R.id.detailLoading)

        // Pre-populate from card immediately
        tvTitle.text = initialCard.title
        if (initialCard.posterUrl.isNotBlank()) {
            ivPoster.load(initialCard.posterUrl) { crossfade(true) }
        }
        updateFavoriteButton()
        updateResumeStatus()

        btnFavorite.setOnClickListener {
            val cardToSave = loadedDetail?.toCard() ?: initialCard
            val added = AppPrefs.toggleFavorite(this, cardToSave)
            updateFavoriteButton()
            Toast.makeText(
                this,
                if (added) "Добавлено в избранное" else "Удалено из избранного",
                Toast.LENGTH_SHORT
            ).show()
        }

        btnBack.setOnClickListener { finish() }

        btnPlayExo.setOnClickListener { launchExoPlayer() }
        btnPlayBalancer.setOnClickListener { launchWebBalancerPlayer() }

        fetchFullDetails()
    }

    override fun onResume() {
        super.onResume()
        updateResumeStatus()
        updateFavoriteButton()
    }

    private fun updateFavoriteButton() {
        val isFav = AppPrefs.isFavorite(this, initialCard.url)
        btnFavorite.text = if (isFav) "★ В избранном" else "☆ Избранное"
    }

    private fun updateResumeStatus() {
        val entry = AppPrefs.getWatchEntry(this, initialCard.url)
        if (entry != null && entry.positionMs > 5_000L) {
            tvResumeStatus.visibility = View.VISIBLE
            val posText = formatTime(entry.positionMs)
            val durText = if (entry.durationMs > 0) " / ${formatTime(entry.durationMs)}" else ""
            tvResumeStatus.text = "▶ Остановились: $posText$durText"
            btnPlayExo.text = "▶ Продолжить ($posText)"
        } else {
            tvResumeStatus.visibility = View.GONE
            btnPlayExo.text = "▶ Смотреть (ExoPlayer)"
        }
    }

    private fun fetchFullDetails() {
        loadingView.visibility = View.VISIBLE
        lifecycleScope.launch {
            try {
                val detail = KinogoRepository.fetchDetail(this@DetailActivity, initialCard.url)
                loadedDetail = detail
                loadingView.visibility = View.GONE
                bindDetail(detail)
            } catch (e: Exception) {
                loadingView.visibility = View.GONE
                Toast.makeText(
                    this@DetailActivity,
                    "Ошибка загрузки карточки: ${e.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun bindDetail(d: MovieDetail) {
        tvTitle.text = d.title
        if (d.posterUrl.isNotBlank()) {
            ivPoster.load(d.posterUrl) { crossfade(true) }
        }

        if (d.kpRating.isNotBlank()) {
            tvKpBadge.visibility = View.VISIBLE
            tvKpBadge.text = "КП ${d.kpRating}"
        }
        if (d.imdbRating.isNotBlank()) {
            tvImdbBadge.visibility = View.VISIBLE
            tvImdbBadge.text = "IMDb ${d.imdbRating}"
        }
        if (d.qualityOrSeries.isNotBlank()) {
            tvQuality.visibility = View.VISIBLE
            tvQuality.text = d.qualityOrSeries
        }

        val shortParts = buildList {
            if (d.year.isNotBlank()) add(d.year)
            if (d.country.isNotBlank()) add(d.country)
            if (d.duration.isNotBlank()) add(d.duration)
        }
        tvMetaShort.text = shortParts.joinToString(" • ")

        val infoLines = buildList {
            if (d.genre.isNotBlank()) add("Жанр: ${d.genre}")
            if (d.dubbing.isNotBlank()) add("Озвучка: ${d.dubbing}")
            if (d.director.isNotBlank()) add("Режиссер: ${d.director}")
            if (d.actors.isNotBlank()) add("В ролях: ${d.actors}")
        }
        tvInfoLines.text = infoLines.joinToString("\n")
        tvDescription.text = d.description.ifBlank { "Описание отсутствует." }

        buildBalancerChips(d.sources)

        // For TV series, highlight that season/episode selection is in the balancer button,
        // while keeping primary focus convenient
        if (d.isSeries) {
            btnPlayBalancer.text = "📺 Выбрать сезон и серию"
            btnPlayBalancer.requestFocus()
        } else {
            btnPlayExo.requestFocus()
        }
    }

    private fun buildBalancerChips(sources: List<PlayerSource>) {
        balancerContainer.removeAllViews()
        chipViews.clear()

        if (sources.isEmpty()) {
            val tv = TextView(this).apply {
                text = "Плееры не найдены"
                setTextColor(resources.getColor(R.color.danger, theme))
            }
            balancerContainer.addView(tv)
            return
        }

        // Default to last watched balancer for this title, or global preferred non-trailer balancer
        val savedEntry = AppPrefs.getWatchEntry(this, initialCard.url)
        val preferredKey = savedEntry?.lastBalancerKey?.ifBlank { null }
            ?: AppPrefs.getPreferredBalancer(this)

        val matchedIdx = sources.indexOfFirst { !it.isTrailer && it.sourceKey.equals(preferredKey, true) }
        val firstNonTrailer = sources.indexOfFirst { !it.isTrailer }
        selectedSourceIndex = when {
            matchedIdx >= 0 -> matchedIdx
            firstNonTrailer >= 0 -> firstNonTrailer
            else -> 0
        }

        val inflater = LayoutInflater.from(this)
        sources.forEachIndexed { idx, src ->
            val chip = inflater.inflate(R.layout.item_genre, balancerContainer, false) as TextView
            chip.text = src.label
            chip.isSelected = (idx == selectedSourceIndex)
            chip.setOnClickListener {
                selectBalancer(idx, sources)
            }
            chipViews.add(chip)
            balancerContainer.addView(chip)
        }
    }

    private fun selectBalancer(index: Int, sources: List<PlayerSource>) {
        selectedSourceIndex = index
        chipViews.forEachIndexed { i, tv -> tv.isSelected = (i == index) }
        val chosen = sources.getOrNull(index) ?: return
        if (!chosen.isTrailer) {
            AppPrefs.setPreferredBalancer(this, chosen.sourceKey)
        }
    }

    private fun getActiveSource(): PlayerSource? {
        val sources = loadedDetail?.sources ?: return null
        return sources.getOrNull(selectedSourceIndex) ?: sources.firstOrNull()
    }

    private fun encodeSourcesJson(sources: List<PlayerSource>): String {
        val arr = JSONArray()
        sources.filter { !it.isTrailer }.forEach { arr.put(it.toJson()) }
        if (arr.length() == 0) {
            sources.forEach { arr.put(it.toJson()) }
        }
        return arr.toString()
    }

    private fun launchExoPlayer() {
        val detail = loadedDetail
        val src = getActiveSource()
        if (detail == null || src == null) {
            Toast.makeText(this, "Плеер ещё не загружен", Toast.LENGTH_SHORT).show()
            return
        }
        if (src.isTrailer) {
            // YouTube/trailer embeds open best in WebPlayer container
            launchWebBalancerPlayer()
            return
        }
        val card = detail.toCard()
        val entry = AppPrefs.getWatchEntry(this, card.url)
        AppPrefs.saveWatchProgress(
            this,
            card = card,
            positionMs = entry?.positionMs ?: 0L,
            durationMs = entry?.durationMs ?: 0L,
            balancerKey = src.sourceKey
        )

        val intent = Intent(this, ExoPlayerActivity::class.java).apply {
            putExtra(ExoPlayerActivity.EXTRA_CARD_JSON, card.toJson().toString())
            putExtra(ExoPlayerActivity.EXTRA_SOURCE_JSON, src.toJson().toString())
            putExtra(ExoPlayerActivity.EXTRA_ALL_SOURCES_JSON, encodeSourcesJson(detail.sources))
            putExtra(ExoPlayerActivity.EXTRA_RESUME_MS, entry?.positionMs ?: 0L)
        }
        startActivity(intent)
    }

    private fun launchWebBalancerPlayer() {
        val detail = loadedDetail
        val src = getActiveSource()
        if (detail == null || src == null) {
            Toast.makeText(this, "Плеер ещё не загружен", Toast.LENGTH_SHORT).show()
            return
        }
        val card = detail.toCard()
        val entry = AppPrefs.getWatchEntry(this, card.url)
        if (!src.isTrailer) {
            AppPrefs.saveWatchProgress(
                this,
                card = card,
                positionMs = entry?.positionMs ?: 0L,
                durationMs = entry?.durationMs ?: 0L,
                balancerKey = src.sourceKey
            )
        }

        val intent = Intent(this, WebPlayerActivity::class.java).apply {
            putExtra(WebPlayerActivity.EXTRA_CARD_JSON, card.toJson().toString())
            putExtra(WebPlayerActivity.EXTRA_SOURCE_JSON, src.toJson().toString())
            putExtra(WebPlayerActivity.EXTRA_ALL_SOURCES_JSON, encodeSourcesJson(detail.sources))
        }
        startActivity(intent)
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }
}
