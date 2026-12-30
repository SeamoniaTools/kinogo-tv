package com.kinogotv.app.ui

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.kinogotv.app.R
import com.kinogotv.app.data.AppPrefs
import com.kinogotv.app.data.KinogoRepository
import com.kinogotv.app.model.GenreFilter
import com.kinogotv.app.model.MovieCard
import com.kinogotv.app.model.NavSection
import com.kinogotv.app.model.SectionType
import com.kinogotv.app.model.SortOption
import com.kinogotv.app.model.YearFilter
import com.kinogotv.app.update.AppUpdater
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var navRecycler: RecyclerView
    private lateinit var filtersContainer: View
    private lateinit var btnToggleFilters: TextView
    private lateinit var sortRecycler: RecyclerView
    private lateinit var genreRecycler: RecyclerView
    private lateinit var yearRecycler: RecyclerView
    private lateinit var moviesRecycler: RecyclerView
    private lateinit var gridLayoutManager: GridLayoutManager
    private lateinit var tvSectionTitle: TextView
    private lateinit var tvMirrorHint: TextView
    private lateinit var etSearch: EditText
    private lateinit var btnSearchGo: TextView
    private lateinit var loadingOverlay: View
    private lateinit var emptyContainer: View
    private lateinit var tvEmptyMessage: TextView
    private lateinit var btnRetry: TextView

    private lateinit var navAdapter: NavAdapter
    private lateinit var sortAdapter: SortAdapter
    private lateinit var genreAdapter: GenreAdapter
    private lateinit var yearAdapter: YearAdapter
    private lateinit var movieAdapter: MovieCardAdapter

    private var currentSection: NavSection = sections.first()
    private var currentSort: SortOption = sortOptions.first()
    private var currentGenre: GenreFilter = genres.first()
    private var currentYear: YearFilter = years.first()
    private var filtersExpanded: Boolean = true
    private var nextPageUrl: String? = null
    private var activeEfsCookie: String? = null
    private var isLoadingMore: Boolean = false
    private var activeJob: Job? = null
    private var watchProgressMap = mapOf<String, Int>()
    private var lastBackPressMs: Long = 0L

    private val mainHandler = Handler(Looper.getMainLooper())

    companion object {
        private var coilConfigured = false
        private const val GRID_SPAN_COUNT = 5

        val sections = listOf(
            NavSection(
                id = "home",
                title = "🏠 Новинки",
                path = "/",
                type = SectionType.REMOTE_PATH,
                efsPage = "main",
                efsBasePath = "/",
                defaultSort = "popular_3"
            ),
            NavSection(
                id = "top_films",
                title = "🔥 Топ фильмов",
                path = "/top_films.html",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat1",
                efsBasePath = "/filmy/",
                defaultSort = "rate_kp"
            ),
            NavSection(
                id = "films",
                title = "🎬 Фильмы",
                path = "/filmy/",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat1",
                efsBasePath = "/filmy/",
                defaultSort = "date"
            ),
            NavSection(
                id = "ru_films",
                title = "🇷🇺 Российские фильмы",
                path = "/ru-filmy/",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat1",
                efsBasePath = "/filmy/",
                defaultSort = "date",
                presetCountry = "россия"
            ),
            NavSection(
                id = "series",
                title = "📺 Сериалы",
                path = "/serialy/",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat2",
                efsBasePath = "/serialy/",
                defaultSort = "date"
            ),
            NavSection(
                id = "ru_series",
                title = "🇷🇺 Российские сериалы",
                path = "/ru-serialy/",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat2",
                efsBasePath = "/serialy/",
                defaultSort = "date",
                presetCountry = "россия"
            ),
            NavSection(
                id = "top_series",
                title = "🏆 Топ сериалов",
                path = "/topserials.html",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat2",
                efsBasePath = "/serialy/",
                defaultSort = "rate_kp"
            ),
            NavSection(
                id = "cartoons",
                title = "🧸 Мультфильмы",
                path = "/multfilmy/",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat23",
                efsBasePath = "/multfilmy/",
                defaultSort = "date"
            ),
            NavSection(
                id = "anime",
                title = "⛩ Аниме",
                path = "/anime/",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat36",
                efsBasePath = "/anime/",
                defaultSort = "date"
            ),
            NavSection(
                id = "turkish",
                title = "🇹🇷 Турецкие",
                path = "/tureckie-serialy/",
                type = SectionType.REMOTE_PATH,
                efsPage = "cat48",
                efsBasePath = "/tureckie-serialy/",
                defaultSort = "date"
            ),
            NavSection("random", "🎲 Случайные", "/randos", SectionType.RANDOM),
            NavSection("search", "🔍 Поиск", "", SectionType.SEARCH),
            NavSection("favorites", "⭐ Избранное", "", SectionType.FAVORITES),
            NavSection("history", "🕒 История", "", SectionType.HISTORY),
            NavSection("settings", "⚙ Настройки", "", SectionType.SETTINGS)
        )

        val sortOptions = listOf(
            SortOption("Сортировка: По дате", null),
            SortOption("★ Оценка КП", "rate_kp"),
            SortOption("★ Оценка IMDb", "rate_imdb"),
            SortOption("🔥 Хиты КП (по голосам)", "vote_kp"),
            SortOption("🔥 Хиты IMDb (по голосам)", "vote_imdb"),
            SortOption("📈 В тренде", "popular_3"),
            SortOption("👁 По просмотрам", "news_read")
        )

        val genres = listOf(
            GenreFilter("Все жанры", null),
            GenreFilter("Комедия", 2),
            GenreFilter("Боевик", 5),
            GenreFilter("Фантастика", 12),
            GenreFilter("Триллер", 4),
            GenreFilter("Драма", 1),
            GenreFilter("Детектив", 9),
            GenreFilter("Приключения", 8),
            GenreFilter("Фэнтези", 11),
            GenreFilter("Криминал", 6),
            GenreFilter("Мелодрама", 3),
            GenreFilter("Ужасы", 7),
            GenreFilter("Семейные", 13),
            GenreFilter("Исторические", 14),
            GenreFilter("Военные", 15),
            GenreFilter("Биография", 16),
            GenreFilter("Документальные", 18),
            GenreFilter("Спорт", 21),
            GenreFilter("Вестерн", 23)
        )

        val years = listOf(
            YearFilter("Все годы", emptyList()),
            YearFilter("2026", listOf(2026)),
            YearFilter("2025", listOf(2025)),
            YearFilter("2024", listOf(2024)),
            YearFilter("2023", listOf(2023)),
            YearFilter("2022", listOf(2022)),
            YearFilter("2021", listOf(2021)),
            YearFilter("2020", listOf(2020)),
            YearFilter("2019", listOf(2019)),
            YearFilter("2018", listOf(2018)),
            YearFilter("2015–2017", (2015..2017).toList()),
            YearFilter("2010–2014", (2010..2014).toList()),
            YearFilter("2000–2009", (2000..2009).toList()),
            YearFilter("1990–1999", (1990..1999).toList()),
            YearFilter("До 1990", (1960..1989).toList())
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureCoilOnce()
        setContentView(R.layout.activity_main)

        navRecycler = findViewById(R.id.navRecycler)
        filtersContainer = findViewById(R.id.filtersContainer)
        btnToggleFilters = findViewById(R.id.btnToggleFilters)
        sortRecycler = findViewById(R.id.sortRecycler)
        genreRecycler = findViewById(R.id.genreRecycler)
        yearRecycler = findViewById(R.id.yearRecycler)
        moviesRecycler = findViewById(R.id.moviesRecycler)
        tvSectionTitle = findViewById(R.id.tvSectionTitle)
        tvMirrorHint = findViewById(R.id.tvMirrorHint)
        etSearch = findViewById(R.id.etSearch)
        btnSearchGo = findViewById(R.id.btnSearchGo)
        loadingOverlay = findViewById(R.id.loadingOverlay)
        emptyContainer = findViewById(R.id.emptyContainer)
        tvEmptyMessage = findViewById(R.id.tvEmptyMessage)
        btnRetry = findViewById(R.id.btnRetry)

        refreshMirrorLabel()
        refreshWatchProgressMap()

        setupSidebar()
        setupSortBar()
        setupGenreBar()
        setupYearBar()
        setupMoviesGrid()
        setupSearch()

        btnToggleFilters.setOnClickListener {
            setFiltersExpanded(!filtersExpanded, focusFilters = !filtersExpanded)
        }

        btnRetry.setOnClickListener {
            reloadCurrentSection()
        }

        loadActiveSectionAndGenre()

        // Silently check GitHub Releases for OTA cloud updates 1.5s after launch
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed) {
                AppUpdater.checkForUpdates(this, silentIfUpToDate = true)
            }
        }, 1500L)
    }

    override fun onResume() {
        super.onResume()
        AppUpdater.resumePendingInstallIfPermitted(this)
        refreshWatchProgressMap()
        when (currentSection.type) {
            SectionType.FAVORITES -> showFavorites()
            SectionType.HISTORY -> showHistory()
            else -> movieAdapter.notifyDataSetChanged()
        }
    }

    private fun sectionSupportsFilters(section: NavSection = currentSection): Boolean {
        return section.type == SectionType.REMOTE_PATH && section.efsPage != null
    }

    private fun setFiltersExpanded(expanded: Boolean, focusFilters: Boolean = false) {
        if (!sectionSupportsFilters()) {
            filtersExpanded = false
            filtersContainer.visibility = View.GONE
            btnToggleFilters.visibility = View.GONE
            return
        }
        btnToggleFilters.visibility = View.VISIBLE
        filtersExpanded = expanded
        filtersContainer.visibility = if (expanded) View.VISIBLE else View.GONE
        btnToggleFilters.text = if (expanded) "🎛 Фильтры ▲" else "🎛 Фильтры ▼"

        if (expanded && focusFilters) {
            filtersContainer.post {
                val targetVh = genreRecycler.findViewHolderForAdapterPosition(genreAdapter.selectedIndex)
                    ?: sortRecycler.findViewHolderForAdapterPosition(sortAdapter.selectedIndex)
                    ?: yearRecycler.findViewHolderForAdapterPosition(yearAdapter.selectedIndex)
                if (targetVh != null) {
                    targetVh.itemView.requestFocus()
                } else {
                    btnToggleFilters.requestFocus()
                }
            }
        }
    }

    private fun configureCoilOnce() {
        if (coilConfigured) return
        coilConfigured = true
        val loader = ImageLoader.Builder(applicationContext)
            .okHttpClient(KinogoRepository.httpClient)
            .memoryCache {
                MemoryCache.Builder(applicationContext)
                    .maxSizePercent(0.15)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(applicationContext.cacheDir.resolve("posters_cache_v2"))
                    .maxSizeBytes(45L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .build()
        Coil.setImageLoader(loader)
    }

    private fun refreshMirrorLabel() {
        tvMirrorHint.text = AppPrefs.getBaseUrl(this).removePrefix("https://").removePrefix("http://")
    }

    private fun refreshWatchProgressMap() {
        watchProgressMap = AppPrefs.getHistory(this)
            .associate { AppPrefs.pathKey(it.card.url) to it.progressPercent }
    }

    private fun setupSidebar() {
        navAdapter = NavAdapter(sections) { section, _ ->
            if (section.type == SectionType.SETTINGS) {
                showSettingsDialog()
                return@NavAdapter
            }
            currentSection = section
            currentSort = sortOptions.first()
            currentGenre = genres.first()
            currentYear = years.first()
            sortAdapter.setSelected(0)
            genreAdapter.setSelected(0)
            yearAdapter.setSelected(0)
            sortRecycler.scrollToPosition(0)
            genreRecycler.scrollToPosition(0)
            yearRecycler.scrollToPosition(0)

            when (section.type) {
                SectionType.REMOTE_PATH -> {
                    setFiltersExpanded(true)
                    loadActiveSectionAndGenre()
                }
                SectionType.RANDOM -> {
                    setFiltersExpanded(false)
                    loadRandomSelection()
                }
                SectionType.SEARCH -> {
                    setFiltersExpanded(false)
                    tvSectionTitle.text = "🔍 Поиск"
                    etSearch.requestFocus()
                    showKeyboard(etSearch)
                }
                SectionType.FAVORITES -> {
                    setFiltersExpanded(false)
                    showFavorites()
                }
                SectionType.HISTORY -> {
                    setFiltersExpanded(false)
                    showHistory()
                }
                SectionType.SETTINGS -> Unit
            }
        }
        navRecycler.layoutManager = LinearLayoutManager(this)
        navRecycler.adapter = navAdapter
    }

    private fun setupSortBar() {
        sortAdapter = SortAdapter(sortOptions) { sortOpt, _ ->
            currentSort = sortOpt
            loadActiveSectionAndGenre()
        }
        sortRecycler.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        sortRecycler.adapter = sortAdapter
    }

    private fun setupGenreBar() {
        genreAdapter = GenreAdapter(genres) { genre, _ ->
            currentGenre = genre
            loadActiveSectionAndGenre()
        }
        genreRecycler.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        genreRecycler.adapter = genreAdapter
    }

    private fun setupYearBar() {
        yearAdapter = YearAdapter(years) { year, _ ->
            currentYear = year
            loadActiveSectionAndGenre()
        }
        yearRecycler.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        yearRecycler.adapter = yearAdapter
    }

    private fun setupMoviesGrid() {
        movieAdapter = MovieCardAdapter(
            onCardClicked = { card -> openDetail(card) },
            onNearEndReached = { loadNextPageIfAvailable() },
            progressLookup = { url -> watchProgressMap[AppPrefs.pathKey(url)] ?: 0 }
        )
        gridLayoutManager = GridLayoutManager(this, GRID_SPAN_COUNT)
        moviesRecycler.layoutManager = gridLayoutManager
        moviesRecycler.setHasFixedSize(true)
        moviesRecycler.setItemViewCacheSize(15)
        moviesRecycler.adapter = movieAdapter

        // Auto-collapse filter rows when scrolling down through the movie list!
        moviesRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 12 && filtersExpanded && sectionSupportsFilters()) {
                    val firstVisible = gridLayoutManager.findFirstVisibleItemPosition()
                    if (firstVisible >= GRID_SPAN_COUNT || recyclerView.computeVerticalScrollOffset() > 120) {
                        setFiltersExpanded(false)
                    }
                }
            }
        })
    }

    private fun setupSearch() {
        val triggerSearch = {
            val q = etSearch.text?.toString()?.trim().orEmpty()
            if (q.isNotBlank()) {
                hideKeyboard(etSearch)
                performSearch(q)
            } else {
                Toast.makeText(this, "Введите название для поиска", Toast.LENGTH_SHORT).show()
            }
        }

        btnSearchGo.setOnClickListener { triggerSearch() }
        etSearch.setOnEditorActionListener { _, actionId, event ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH ||
                actionId == EditorInfo.IME_ACTION_DONE ||
                (event != null && event.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            ) {
                triggerSearch()
                true
            } else {
                false
            }
        }
    }

    private fun reloadCurrentSection() {
        when (currentSection.type) {
            SectionType.REMOTE_PATH -> loadActiveSectionAndGenre()
            SectionType.RANDOM -> loadRandomSelection()
            SectionType.SEARCH -> {
                val q = etSearch.text?.toString()?.trim().orEmpty()
                if (q.isNotBlank()) performSearch(q)
            }
            SectionType.FAVORITES -> showFavorites()
            SectionType.HISTORY -> showHistory()
            SectionType.SETTINGS -> Unit
        }
    }

    private fun loadActiveSectionAndGenre() {
        val section = currentSection
        val sortOpt = currentSort
        val genre = currentGenre
        val year = currentYear

        activeJob?.cancel()
        nextPageUrl = null
        activeEfsCookie = null
        isLoadingMore = false

        val headerParts = mutableListOf(section.title)
        if (genre.efsGenreId != null) headerParts.add(genre.title)
        if (year.years.isNotEmpty()) headerParts.add(year.title)
        if (sortOpt.efsSortId != null) headerParts.add(sortOpt.title)
        tvSectionTitle.text = headerParts.joinToString(" • ")

        loadingOverlay.visibility = View.VISIBLE
        emptyContainer.visibility = View.GONE
        movieAdapter.submitList(emptyList())

        val hasFilter = sortOpt.efsSortId != null || genre.efsGenreId != null || year.years.isNotEmpty()

        activeJob = lifecycleScope.launch {
            try {
                val page = if (hasFilter && section.efsPage != null) {
                    KinogoRepository.fetchFilteredCatalog(
                        context = this@MainActivity,
                        efsBasePath = section.efsBasePath,
                        efsPage = section.efsPage,
                        sort = sortOpt.efsSortId ?: section.defaultSort,
                        genreId = genre.efsGenreId,
                        years = year.years,
                        countryName = section.presetCountry
                    )
                } else {
                    KinogoRepository.fetchCatalog(
                        context = this@MainActivity,
                        pathOrUrl = section.path,
                        efsCookie = null
                    )
                }

                refreshMirrorLabel()
                loadingOverlay.visibility = View.GONE
                nextPageUrl = page.nextPageUrl
                activeEfsCookie = page.efsCookie

                if (page.items.isEmpty()) {
                    showEmptyState("В выбранной категории ничего не найдено", showRetry = true)
                } else {
                    movieAdapter.submitList(page.items)
                }
            } catch (e: Exception) {
                refreshMirrorLabel()
                loadingOverlay.visibility = View.GONE
                showEmptyState(
                    "Не удалось загрузить каталог (проверены .vip и .vg):\n${e.message}",
                    showRetry = true
                )
            }
        }
    }

    private fun loadRandomSelection() {
        activeJob?.cancel()
        nextPageUrl = null
        activeEfsCookie = null
        isLoadingMore = false
        tvSectionTitle.text = "🎲 Случайная подборка"

        loadingOverlay.visibility = View.VISIBLE
        emptyContainer.visibility = View.GONE
        movieAdapter.submitList(emptyList())

        activeJob = lifecycleScope.launch {
            try {
                val page = KinogoRepository.fetchRandomBatch(this@MainActivity, count = 10)
                refreshMirrorLabel()
                loadingOverlay.visibility = View.GONE
                if (page.items.isEmpty()) {
                    showEmptyState("Не удалось получить случайную подборку", showRetry = true)
                } else {
                    movieAdapter.submitList(page.items)
                }
            } catch (e: Exception) {
                loadingOverlay.visibility = View.GONE
                showEmptyState("Ошибка загрузки: ${e.message}", showRetry = true)
            }
        }
    }

    private fun performSearch(query: String) {
        activeJob?.cancel()
        setFiltersExpanded(false)
        tvSectionTitle.text = "🔍 Поиск: $query"
        nextPageUrl = null
        activeEfsCookie = null
        isLoadingMore = false

        loadingOverlay.visibility = View.VISIBLE
        emptyContainer.visibility = View.GONE
        movieAdapter.submitList(emptyList())

        activeJob = lifecycleScope.launch {
            try {
                val page = KinogoRepository.search(this@MainActivity, query)
                refreshMirrorLabel()
                loadingOverlay.visibility = View.GONE
                nextPageUrl = page.nextPageUrl
                if (page.items.isEmpty()) {
                    showEmptyState("По запросу «$query» ничего не найдено", showRetry = false)
                } else {
                    movieAdapter.submitList(page.items)
                    moviesRecycler.post {
                        moviesRecycler.getChildAt(0)?.requestFocus()
                    }
                }
            } catch (e: Exception) {
                loadingOverlay.visibility = View.GONE
                showEmptyState("Ошибка поиска: ${e.message}", showRetry = true)
            }
        }
    }

    private fun loadNextPageIfAvailable() {
        val next = nextPageUrl ?: return
        if (isLoadingMore) return
        if (currentSection.type != SectionType.REMOTE_PATH && currentSection.type != SectionType.SEARCH) return

        val cookieSnapshot = activeEfsCookie
        isLoadingMore = true
        lifecycleScope.launch {
            try {
                val page = KinogoRepository.fetchCatalog(
                    context = this@MainActivity,
                    pathOrUrl = next,
                    efsCookie = cookieSnapshot
                )
                nextPageUrl = page.nextPageUrl
                movieAdapter.appendList(page.items)
            } catch (_: Exception) {
            } finally {
                isLoadingMore = false
            }
        }
    }

    private fun showFavorites() {
        activeJob?.cancel()
        nextPageUrl = null
        activeEfsCookie = null
        loadingOverlay.visibility = View.GONE
        tvSectionTitle.text = "⭐ Избранное"
        val favs = AppPrefs.getFavorites(this)
        if (favs.isEmpty()) {
            movieAdapter.submitList(emptyList())
            showEmptyState("В избранном пока пусто.\nОткройте карточку фильма и нажмите «☆ Избранное».", false)
        } else {
            emptyContainer.visibility = View.GONE
            movieAdapter.submitList(favs)
        }
    }

    private fun showHistory() {
        activeJob?.cancel()
        nextPageUrl = null
        activeEfsCookie = null
        loadingOverlay.visibility = View.GONE
        tvSectionTitle.text = "🕒 История просмотров"
        val history = AppPrefs.getHistory(this).map { it.card }
        if (history.isEmpty()) {
            movieAdapter.submitList(emptyList())
            showEmptyState("История просмотров пока пуста.", false)
        } else {
            emptyContainer.visibility = View.GONE
            movieAdapter.submitList(history)
        }
    }

    private fun showEmptyState(message: String, showRetry: Boolean) {
        emptyContainer.visibility = View.VISIBLE
        tvEmptyMessage.text = message
        btnRetry.visibility = if (showRetry) View.VISIBLE else View.GONE
    }

    private fun openDetail(card: MovieCard) {
        val intent = Intent(this, DetailActivity::class.java).apply {
            putExtra(DetailActivity.EXTRA_CARD_JSON, card.toJson().toString())
        }
        startActivity(intent)
    }

    private fun showSettingsDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(R.layout.dialog_settings)

        val tvVersion = dialog.findViewById<TextView>(R.id.tvAppVersion)
        val btnCheckUpdates = dialog.findViewById<TextView>(R.id.btnCheckUpdates)
        val etMirror = dialog.findViewById<EditText>(R.id.etMirrorUrl)
        val btnPresetVip = dialog.findViewById<TextView>(R.id.btnPresetVip)
        val btnPresetVg = dialog.findViewById<TextView>(R.id.btnPresetVg)
        val btnClearHistory = dialog.findViewById<TextView>(R.id.btnClearHistory)
        val btnReset = dialog.findViewById<TextView>(R.id.btnResetMirror)
        val btnSave = dialog.findViewById<TextView>(R.id.btnSaveSettings)

        tvVersion.text = "v${AppUpdater.getCurrentVersionName(this)}"
        etMirror.setText(AppPrefs.getBaseUrl(this))

        btnCheckUpdates.setOnClickListener {
            dialog.dismiss()
            AppUpdater.checkForUpdates(this, silentIfUpToDate = false)
        }

        btnPresetVip.setOnClickListener {
            etMirror.setText(AppPrefs.DEFAULT_BASE_URL)
        }

        btnPresetVg.setOnClickListener {
            etMirror.setText(AppPrefs.MIRROR_VG_URL)
        }

        btnClearHistory.setOnClickListener {
            AppPrefs.clearHistory(this)
            refreshWatchProgressMap()
            Toast.makeText(this, "История просмотров очищена", Toast.LENGTH_SHORT).show()
            if (currentSection.type == SectionType.HISTORY) showHistory()
        }

        btnReset.setOnClickListener {
            dialog.dismiss()
        }

        btnSave.setOnClickListener {
            val newUrl = etMirror.text?.toString().orEmpty()
            AppPrefs.setBaseUrl(this, newUrl)
            refreshMirrorLabel()
            dialog.dismiss()
            Toast.makeText(this, "Зеркало сохранено: ${AppPrefs.getBaseUrl(this)}", Toast.LENGTH_SHORT).show()
            reloadCurrentSection()
        }

        dialog.show()
        btnCheckUpdates.requestFocus()
    }

    private fun showKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun focusActiveSidebarItem(): Boolean {
        val idx = navAdapter.selectedIndex
        navRecycler.scrollToPosition(idx)
        val navVh = navRecycler.findViewHolderForAdapterPosition(idx)
        if (navVh != null) {
            navVh.itemView.requestFocus()
            return true
        }
        navRecycler.post {
            navRecycler.findViewHolderForAdapterPosition(idx)?.itemView?.requestFocus()
        }
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val focused = currentFocus

        // 1. Inside Movie Grid: smart Up / Left / Back navigation without tedious scrolling!
        if (focused != null && isDescendantOf(focused, moviesRecycler)) {
            val holder = moviesRecycler.findContainingViewHolder(focused)
            val pos = holder?.bindingAdapterPosition ?: RecyclerView.NO_POSITION

            // Pressing LEFT from Column 1 of ANY row jumps straight to the active Category in the Left Sidebar!
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && pos != RecyclerView.NO_POSITION && pos % GRID_SPAN_COUNT == 0) {
                return focusActiveSidebarItem()
            }

            // Pressing UP from Row 1 when filters are collapsed automatically unfolds the filter bars!
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP && pos in 0 until GRID_SPAN_COUNT &&
                !filtersExpanded && sectionSupportsFilters()
            ) {
                setFiltersExpanded(true, focusFilters = true)
                return true
            }

            // Pressing BACK while scrolled down or with collapsed filters instantly jumps to top & unfolds filters!
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                val firstVisible = gridLayoutManager.findFirstVisibleItemPosition()
                if (firstVisible >= GRID_SPAN_COUNT || (!filtersExpanded && sectionSupportsFilters())) {
                    moviesRecycler.scrollToPosition(0)
                    if (sectionSupportsFilters()) {
                        setFiltersExpanded(true, focusFilters = true)
                    } else {
                        focusActiveSidebarItem()
                    }
                    return true
                }
                return focusActiveSidebarItem()
            }
        }

        // 2. Back from Filters / Header -> return focus to active Sidebar Category
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (focused != null && !isDescendantOf(focused, navRecycler)) {
                return focusActiveSidebarItem()
            }
            // Double-Back guard on Left Sidebar so rapid Back presses never close the app by accident
            val now = System.currentTimeMillis()
            if (now - lastBackPressMs > 2200L) {
                lastBackPressMs = now
                Toast.makeText(this, "Нажмите «Назад» ещё раз для выхода", Toast.LENGTH_SHORT).show()
                return true
            }
        }

        return super.onKeyDown(keyCode, event)
    }

    private fun isDescendantOf(child: View, parent: View): Boolean {
        var cur: Any? = child
        while (cur is View) {
            if (cur === parent) return true
            cur = cur.parent
        }
        return false
    }
}
