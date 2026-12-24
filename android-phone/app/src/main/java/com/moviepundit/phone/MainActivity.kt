package com.moviepundit.phone

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    private data class FilterState(
        var preset: String = "all",
        var genreId: String = "",
        var genreLabel: String = "All Genres",
        var language: String = "",
        var languageLabel: String = "All Languages",
        var originCountry: String = "",
        var year: String = "",
        var yearLabel: String = "All Years",
        var minRating: String = "",
        var minRatingLabel: String = "Any Rating",
        var includeAdult: Boolean = false,
        var sort: String = "popularity.desc",
        var sortLabel: String = "Popular",
        var page: Int = 1
    )

    private lateinit var heroContainer: View
    private lateinit var heroBackdrop: ImageView
    private lateinit var heroMeta: TextView
    private lateinit var heroTitle: TextView
    private lateinit var heroOverview: TextView
    private lateinit var rowsContainer: LinearLayout
    private lateinit var shieldBadge: TextView

    private lateinit var filterPanel: View
    private lateinit var presetRow: LinearLayout
    private lateinit var chipGenre: Button
    private lateinit var chipLanguage: Button
    private lateinit var chipYear: Button
    private lateinit var chipRating: Button
    private lateinit var chipSort: Button
    private lateinit var chipReset: Button
    private lateinit var filterSummary: TextView

    private lateinit var discoverContainer: View
    private lateinit var discoverProgress: ProgressBar
    private lateinit var discoverGrid: RecyclerView
    private lateinit var discoverEmpty: TextView
    private lateinit var btnLoadMore: Button

    private lateinit var tabHome: Button
    private lateinit var tabMovies: Button
    private lateinit var tabTv: Button
    private lateinit var tabWatchlist: Button

    private var heroItem: MediaItem? = null
    private var currentTab = "home"
    private val movieFilters = FilterState()
    private val tvFilters = FilterState()
    private var movieGenres: List<Pair<String, String>> = emptyList()
    private var tvGenres: List<Pair<String, String>> = emptyList()
    private var discoverAdapter: PosterAdapter? = null
    private val presetButtons = mutableMapOf<String, Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ImageLoader.init(this)
        setContentView(R.layout.activity_main)

        heroContainer = findViewById(R.id.heroContainer)
        heroBackdrop = findViewById(R.id.heroBackdrop)
        heroMeta = findViewById(R.id.heroMeta)
        heroTitle = findViewById(R.id.heroTitle)
        heroOverview = findViewById(R.id.heroOverview)
        rowsContainer = findViewById(R.id.rowsContainer)
        shieldBadge = findViewById(R.id.shieldBadge)

        filterPanel = findViewById(R.id.filterPanel)
        presetRow = findViewById(R.id.presetRow)
        chipGenre = findViewById(R.id.chipGenre)
        chipLanguage = findViewById(R.id.chipLanguage)
        chipYear = findViewById(R.id.chipYear)
        chipRating = findViewById(R.id.chipRating)
        chipSort = findViewById(R.id.chipSort)
        chipReset = findViewById(R.id.chipReset)
        filterSummary = findViewById(R.id.filterSummary)

        discoverContainer = findViewById(R.id.discoverContainer)
        discoverProgress = findViewById(R.id.discoverProgress)
        discoverGrid = findViewById(R.id.discoverGrid)
        discoverEmpty = findViewById(R.id.discoverEmpty)
        btnLoadMore = findViewById(R.id.btnLoadMore)

        discoverGrid.layoutManager = GridLayoutManager(this, 3)
        discoverAdapter = PosterAdapter(emptyList(), useGridSizing = true) { item ->
            launchDetail(item)
        }
        discoverGrid.adapter = discoverAdapter

        tabHome = findViewById(R.id.tabHome)
        tabMovies = findViewById(R.id.tabMovies)
        tabTv = findViewById(R.id.tabTv)
        tabWatchlist = findViewById(R.id.tabWatchlist)

        tabHome.setOnClickListener { switchTab("home") }
        tabMovies.setOnClickListener { switchTab("movies") }
        tabTv.setOnClickListener { switchTab("tv") }
        tabWatchlist.setOnClickListener { switchTab("watchlist") }

        findViewById<Button>(R.id.btnSearch).setOnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }
        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.heroPlayBtn).setOnClickListener {
            heroItem?.let { launchPlayer(it, it.season, it.episode) }
        }
        findViewById<Button>(R.id.heroDetailsBtn).setOnClickListener {
            heroItem?.let { launchDetail(it) }
        }

        setupPresetButtons()
        setupFilterChips()

        // Prefetch genres in background so opening Movies/TV filter dialogs is instant
        TmdbClient.fetchGenresAsync(this, "movie") { movieGenres = it }
        TmdbClient.fetchGenresAsync(this, "tv") { tvGenres = it }

        switchTab("home")
    }

    override fun onResume() {
        super.onResume()
        updateShieldBadge()
        if (currentTab == "home" || currentTab == "watchlist") {
            switchTab(currentTab)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE) {
            ImageLoader.clearMemory()
        }
    }

    private fun activeFilters(): FilterState = if (currentTab == "tv") tvFilters else movieFilters

    private fun setupPresetButtons() {
        presetRow.removeAllViews()
        presetButtons.clear()
        val presets = listOf(
            "all" to "All",
            "bollywood" to "Bollywood",
            "hollywood" to "Hollywood",
            "indian" to "All Indian",
            "korean" to "Korean",
            "anime" to "Anime",
            "adult" to "18+"
        )
        val density = resources.displayMetrics.density
        presets.forEach { (id, label) ->
            val btn = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 11.5f
                minWidth = 0
                minimumWidth = 0
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.mp_ink))
                setBackgroundResource(R.drawable.chip_selector)
                setPadding((14 * density).toInt(), 0, (14 * density).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * density).toInt()
                ).apply {
                    marginEnd = (6 * density).toInt()
                }
                setOnClickListener { applyPreset(id) }
            }
            presetButtons[id] = btn
            presetRow.addView(btn)
        }
    }

    private fun setupFilterChips() {
        chipGenre.setOnClickListener { showGenreDialog() }
        chipLanguage.setOnClickListener { showLanguageDialog() }
        chipYear.setOnClickListener { showYearDialog() }
        chipRating.setOnClickListener { showRatingDialog() }
        chipSort.setOnClickListener { showSortDialog() }
        chipReset.setOnClickListener {
            val f = activeFilters()
            f.preset = "all"
            f.genreId = ""; f.genreLabel = "All Genres"
            f.language = ""; f.languageLabel = "All Languages"
            f.originCountry = ""
            f.year = ""; f.yearLabel = "All Years"
            f.minRating = ""; f.minRatingLabel = "Any Rating"
            f.includeAdult = false
            f.sort = "popularity.desc"; f.sortLabel = "Popular"
            syncFilterChips()
            fetchDiscover(reset = true)
        }
        btnLoadMore.setOnClickListener {
            activeFilters().page += 1
            fetchDiscover(reset = false)
        }
    }

    private fun applyPreset(presetId: String) {
        val f = activeFilters()
        if (presetId == "adult") {
            f.includeAdult = !f.includeAdult
            syncFilterChips()
            fetchDiscover(reset = true)
            return
        }
        f.preset = presetId
        f.language = ""; f.languageLabel = "All Languages"
        f.originCountry = ""
        if (presetId != "anime" && f.genreId == "16") {
            f.genreId = ""; f.genreLabel = "All Genres"
        }
        when (presetId) {
            "bollywood" -> { f.language = "hi"; f.languageLabel = "Hindi"; f.originCountry = "IN" }
            "hollywood" -> { f.language = "en"; f.languageLabel = "English"; f.originCountry = "US" }
            "indian" -> { f.originCountry = "IN" }
            "korean" -> { f.language = "ko"; f.languageLabel = "Korean" }
            "anime" -> { f.language = "ja"; f.languageLabel = "Japanese"; f.genreId = "16"; f.genreLabel = "Animation" }
        }
        syncFilterChips()
        fetchDiscover(reset = true)
    }

    private fun syncFilterChips() {
        val f = activeFilters()
        presetButtons.forEach { (id, btn) ->
            btn.isSelected = if (id == "adult") f.includeAdult else id == f.preset
        }
        chipGenre.text = if (f.genreId.isEmpty()) "Genre ▾" else "${f.genreLabel} ▾"
        chipGenre.isSelected = f.genreId.isNotEmpty()
        chipLanguage.text = if (f.language.isEmpty()) "Language ▾" else "${f.languageLabel} ▾"
        chipLanguage.isSelected = f.language.isNotEmpty()
        chipYear.text = if (f.year.isEmpty()) "Year ▾" else "${f.yearLabel} ▾"
        chipYear.isSelected = f.year.isNotEmpty()
        chipRating.text = if (f.minRating.isEmpty()) "Rating ▾" else "★${f.minRating}+ ▾"
        chipRating.isSelected = f.minRating.isNotEmpty()
        chipSort.text = "Sort: ${f.sortLabel} ▾"
        chipSort.isSelected = f.sort != "popularity.desc"

        val active = mutableListOf<String>()
        if (f.preset != "all") active.add(f.preset.uppercase())
        if (f.genreId.isNotEmpty()) active.add(f.genreLabel)
        if (f.language.isNotEmpty()) active.add(f.languageLabel)
        if (f.year.isNotEmpty()) active.add(f.yearLabel)
        if (f.minRating.isNotEmpty()) active.add("★${f.minRating}+")
        if (f.includeAdult) active.add("18+")
        if (f.sort != "popularity.desc") active.add("Sorted by ${f.sortLabel}")
        if (active.isEmpty()) {
            filterSummary.visibility = View.GONE
        } else {
            filterSummary.visibility = View.VISIBLE
            filterSummary.text = "Active: ${active.joinToString(" · ")}"
        }
    }

    private fun showChoiceDialog(title: String, options: List<Pair<String, String>>, currentValue: String, onPick: (String, String) -> Unit) {
        val labels = options.map { (value, label) ->
            if (value == currentValue) "$label ✓" else label
        }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .setItems(labels) { _, which ->
                val (v, l) = options[which]
                onPick(v, l)
            }
            .show()
    }

    private fun showGenreDialog() {
        val f = activeFilters()
        val list = mutableListOf("" to "All Genres")
        val source = if (currentTab == "tv") tvGenres else movieGenres
        list.addAll(source)
        showChoiceDialog("Filter by Genre", list, f.genreId) { id, label ->
            f.genreId = id; f.genreLabel = label
            syncFilterChips()
            fetchDiscover(reset = true)
        }
    }

    private fun showLanguageDialog() {
        val f = activeFilters()
        val langs = listOf(
            "" to "All Languages",
            "hi" to "Hindi",
            "en" to "English",
            "ta" to "Tamil",
            "te" to "Telugu",
            "ml" to "Malayalam",
            "kn" to "Kannada",
            "pa" to "Punjabi",
            "bn" to "Bengali",
            "mr" to "Marathi",
            "ko" to "Korean",
            "ja" to "Japanese",
            "es" to "Spanish",
            "fr" to "French",
            "de" to "German",
            "zh" to "Chinese"
        )
        showChoiceDialog("Filter by Language", langs, f.language) { code, label ->
            f.language = code; f.languageLabel = label
            f.originCountry = ""
            f.preset = "all"
            syncFilterChips()
            fetchDiscover(reset = true)
        }
    }

    private fun showYearDialog() {
        val f = activeFilters()
        val years = listOf(
            "" to "All Years",
            "2026" to "2026",
            "2025" to "2025",
            "2024" to "2024",
            "2023" to "2023",
            "2022" to "2022",
            "2021" to "2021",
            "2020" to "2020",
            "2015-2019" to "2015 – 2019",
            "2010-2014" to "2010 – 2014",
            "2000-2009" to "2000s",
            "1990-1999" to "1990s",
            "1950-1989" to "Classic (<1990)"
        )
        showChoiceDialog("Filter by Year", years, f.year) { code, label ->
            f.year = code; f.yearLabel = label
            syncFilterChips()
            fetchDiscover(reset = true)
        }
    }

    private fun showRatingDialog() {
        val f = activeFilters()
        val ratings = listOf(
            "" to "Any Rating",
            "8" to "★ 8.0+",
            "7" to "★ 7.0+",
            "6" to "★ 6.0+",
            "5" to "★ 5.0+"
        )
        showChoiceDialog("Minimum Rating", ratings, f.minRating) { code, label ->
            f.minRating = code; f.minRatingLabel = label
            syncFilterChips()
            fetchDiscover(reset = true)
        }
    }

    private fun showSortDialog() {
        val f = activeFilters()
        val sorts = if (currentTab == "tv") {
            listOf(
                "popularity.desc" to "Popular",
                "vote_average.desc" to "Rating ↓",
                "vote_average.asc" to "Rating ↑",
                "first_air_date.desc" to "Year ↓",
                "first_air_date.asc" to "Year ↑",
                "vote_count.desc" to "Most Voted"
            )
        } else {
            listOf(
                "popularity.desc" to "Popular",
                "vote_average.desc" to "Rating ↓",
                "vote_average.asc" to "Rating ↑",
                "primary_release_date.desc" to "Year ↓",
                "primary_release_date.asc" to "Year ↑",
                "revenue.desc" to "Box Office",
                "vote_count.desc" to "Most Voted"
            )
        }
        showChoiceDialog("Sort Results", sorts, f.sort) { code, label ->
            f.sort = code; f.sortLabel = label
            syncFilterChips()
            fetchDiscover(reset = true)
        }
    }

    private fun buildDiscoverQuery(mediaType: String, f: FilterState): String {
        val parts = mutableListOf<String>()
        parts.add("sort_by=${f.sort}")
        if (f.genreId.isNotEmpty()) parts.add("with_genres=${f.genreId}")
        if (f.language.isNotEmpty()) parts.add("with_original_language=${f.language}")
        if (f.originCountry.isNotEmpty()) parts.add("with_origin_country=${f.originCountry}")
        if (f.year.isNotEmpty()) {
            if (f.year.contains("-")) {
                val (gte, lte) = f.year.split("-")
                val key = if (mediaType == "tv") "first_air_date" else "primary_release_date"
                parts.add("$key.gte=$gte-01-01")
                parts.add("$key.lte=$lte-12-31")
            } else {
                val key = if (mediaType == "tv") "first_air_date_year" else "primary_release_year"
                parts.add("$key=${f.year}")
            }
        }
        if (f.minRating.isNotEmpty()) parts.add("vote_average.gte=${f.minRating}")
        val narrow = f.language.isNotEmpty() || f.originCountry.isNotEmpty() || f.year.isNotEmpty() || f.includeAdult
        if (f.sort == "vote_average.desc") {
            parts.add("vote_count.gte=${if (narrow) 20 else 150}")
        } else if (f.minRating.isNotEmpty()) {
            parts.add("vote_count.gte=15")
        }
        parts.add("include_adult=${if (f.includeAdult) "true" else "false"}")
        return parts.joinToString("&")
    }

    private fun fetchDiscover(reset: Boolean) {
        val mediaType = if (currentTab == "tv") "tv" else "movie"
        val f = activeFilters()
        if (reset) {
            f.page = 1
            discoverProgress.visibility = View.VISIBLE
            discoverEmpty.visibility = View.GONE
            btnLoadMore.visibility = View.GONE
            discoverAdapter?.submit(emptyList())
        }
        val expectedTab = currentTab
        val query = buildDiscoverQuery(mediaType, f)
        TmdbClient.fetchDiscoverPageAsync(this, mediaType, query, f.page) { items, hasMore ->
            if (isFinishing || currentTab != expectedTab) return@fetchDiscoverPageAsync
            discoverProgress.visibility = View.GONE
            if (reset) {
                discoverAdapter?.submit(items)
                if (items.isNotEmpty()) updateHero(items.first())
                discoverEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
            } else {
                discoverAdapter?.append(items)
            }
            btnLoadMore.visibility = if (hasMore) View.VISIBLE else View.GONE
        }
    }

    private fun updateShieldBadge() {
        val mode = Store.getAdBlockMode(this)
        shieldBadge.text = "🛡 ${mode.label}"
        val color = when (mode) {
            AdBlockMode.STRICT -> R.color.mp_green
            AdBlockMode.STANDARD -> R.color.mp_amber
            AdBlockMode.OFF -> R.color.mp_ink_muted
        }
        shieldBadge.setTextColor(ContextCompat.getColor(this, color))
    }

    private fun switchTab(tab: String) {
        currentTab = tab
        tabHome.isSelected = tab == "home"
        tabMovies.isSelected = tab == "movies"
        tabTv.isSelected = tab == "tv"
        tabWatchlist.isSelected = tab == "watchlist"

        val isDiscover = tab == "movies" || tab == "tv"
        heroContainer.visibility = if (isDiscover) View.GONE else View.VISIBLE
        filterPanel.visibility = if (isDiscover) View.VISIBLE else View.GONE
        discoverContainer.visibility = if (isDiscover) View.VISIBLE else View.GONE
        rowsContainer.visibility = if (isDiscover) View.GONE else View.VISIBLE

        when (tab) {
            "home" -> {
                rowsContainer.removeAllViews()
                loadHomeRows()
            }
            "movies", "tv" -> {
                syncFilterChips()
                fetchDiscover(reset = true)
            }
            "watchlist" -> {
                rowsContainer.removeAllViews()
                loadWatchlistRow()
            }
        }
    }

    private fun loadHomeRows() {
        val history = Store.getHistory(this)
        if (history.isNotEmpty()) {
            addRow("Continue Watching", history, isContinue = true)
            updateHero(history.first())
        }
        fetchAndAddRow("Trending Now", "/trending/all/day", "movie", updateHeroIfFirst = history.isEmpty())
        fetchAndAddRow("Bollywood Hits", "/discover/movie", "movie", "with_original_language=hi&with_origin_country=IN&sort_by=popularity.desc")
        fetchAndAddRow("Hollywood Blockbusters", "/discover/movie", "movie", "with_original_language=en&with_origin_country=US&sort_by=popularity.desc")
        fetchAndAddRow("Popular TV Series", "/tv/popular", "tv")
        fetchAndAddRow("Top Rated Films", "/movie/top_rated", "movie")
        fetchAndAddRow("Korean & Anime", "/discover/tv", "tv", "with_original_language=ko&sort_by=popularity.desc")
    }

    private fun loadWatchlistRow() {
        val saved = Store.getWatchlist(this)
        if (saved.isEmpty()) {
            heroItem = null
            heroTitle.text = "No Saved Titles"
            heroMeta.text = ""
            heroOverview.text = "Tap '+ Save' on any movie or TV show to keep it ready here."
        } else {
            updateHero(saved.first())
            addRow("Saved Watchlist (${saved.size})", saved)
        }
    }

    private fun fetchAndAddRow(
        title: String,
        path: String,
        fallbackType: String,
        query: String = "",
        updateHeroIfFirst: Boolean = false
    ) {
        val expectedTab = currentTab
        TmdbClient.fetchListAsync(this, path, fallbackType, query) { items ->
            if (isFinishing || currentTab != expectedTab || items.isEmpty()) return@fetchListAsync
            if (updateHeroIfFirst) updateHero(items.first())
            addRow(title, items)
        }
    }

    private fun addRow(title: String, items: List<MediaItem>, isContinue: Boolean = false) {
        val density = resources.displayMetrics.density
        val label = TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.mp_ink))
            textSize = 15.5f
            setTypeface(typeface, Typeface.BOLD)
            setPadding((2 * density).toInt(), (16 * density).toInt(), 0, (8 * density).toInt())
        }
        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity, RecyclerView.HORIZONTAL, false)
            clipToPadding = false
            setHasFixedSize(true)
            setItemViewCacheSize(10)
            adapter = PosterAdapter(items, showEpisodeBadge = isContinue) { item ->
                if (isContinue) launchPlayer(item, item.season, item.episode) else launchDetail(item)
            }
        }
        rowsContainer.addView(label)
        rowsContainer.addView(rv)
    }

    private fun updateHero(item: MediaItem) {
        heroItem = item
        heroTitle.text = item.title
        heroOverview.text = item.overview.ifBlank { "Tap Watch Now to stream with built-in ad & popup blocking." }
        val parts = mutableListOf<String>()
        parts.add(if (item.mediaType == "tv") "SERIES" else "MOVIE")
        if (item.voteAverage > 0.1) parts.add(String.format("★ %.1f", item.voteAverage))
        if (item.year.isNotEmpty()) parts.add(item.year)
        heroMeta.text = parts.joinToString("  ·  ")
        ImageLoader.load(item.backdropUrl, heroBackdrop, 960)
    }

    private fun launchDetail(item: MediaItem) {
        startActivity(Intent(this, DetailActivity::class.java).apply {
            putExtra("id", item.id)
            putExtra("mediaType", item.mediaType)
            putExtra("title", item.title)
            putExtra("overview", item.overview)
            putExtra("posterPath", item.posterPath)
            putExtra("backdropPath", item.backdropPath)
            putExtra("releaseDate", item.releaseDate)
            putExtra("voteAverage", item.voteAverage)
        })
    }

    private fun launchPlayer(item: MediaItem, season: Int, episode: Int) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("id", item.id)
            putExtra("mediaType", item.mediaType)
            putExtra("title", item.title)
            putExtra("posterPath", item.posterPath)
            putExtra("backdropPath", item.backdropPath)
            putExtra("releaseDate", item.releaseDate)
            putExtra("voteAverage", item.voteAverage)
            putExtra("season", season)
            putExtra("episode", episode)
        })
    }
}
