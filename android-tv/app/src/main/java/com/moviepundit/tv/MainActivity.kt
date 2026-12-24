package com.moviepundit.tv

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    private lateinit var heroBackdrop: ImageView
    private lateinit var heroMeta: TextView
    private lateinit var heroTitle: TextView
    private lateinit var heroOverview: TextView
    private lateinit var rowsContainer: LinearLayout
    private lateinit var shieldBadge: TextView

    private lateinit var navHome: Button
    private lateinit var navMovies: Button
    private lateinit var navTv: Button
    private lateinit var navWatchlist: Button

    private var currentTab = "home"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        heroBackdrop = findViewById(R.id.heroBackdrop)
        heroMeta = findViewById(R.id.heroMeta)
        heroTitle = findViewById(R.id.heroTitle)
        heroOverview = findViewById(R.id.heroOverview)
        rowsContainer = findViewById(R.id.rowsContainer)
        shieldBadge = findViewById(R.id.shieldBadge)

        navHome = findViewById(R.id.navHome)
        navMovies = findViewById(R.id.navMovies)
        navTv = findViewById(R.id.navTv)
        navWatchlist = findViewById(R.id.navWatchlist)

        navHome.setOnClickListener { switchTab("home") }
        navMovies.setOnClickListener { switchTab("movies") }
        navTv.setOnClickListener { switchTab("tv") }
        navWatchlist.setOnClickListener { switchTab("watchlist") }
        findViewById<Button>(R.id.navSearch).setOnClickListener {
            startActivity(Intent(this, SearchActivity::class.java))
        }
        findViewById<Button>(R.id.navSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        switchTab("home")
        navHome.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        updateShieldBadge()
        if (currentTab == "home" || currentTab == "watchlist") {
            switchTab(currentTab)
        }
    }

    private fun updateShieldBadge() {
        val mode = Store.getAdBlockMode(this)
        shieldBadge.text = "AD-BLOCK: ${mode.label}"
        val color = when (mode) {
            AdBlockMode.STRICT -> R.color.mp_green
            AdBlockMode.STANDARD -> R.color.mp_amber
            AdBlockMode.OFF -> R.color.mp_ink_muted
        }
        shieldBadge.setTextColor(ContextCompat.getColor(this, color))
    }

    private fun switchTab(tab: String) {
        currentTab = tab
        navHome.isSelected = tab == "home"
        navMovies.isSelected = tab == "movies"
        navTv.isSelected = tab == "tv"
        navWatchlist.isSelected = tab == "watchlist"
        rowsContainer.removeAllViews()

        when (tab) {
            "home" -> loadHomeRows()
            "movies" -> loadMoviesRows()
            "tv" -> loadTvRows()
            "watchlist" -> loadWatchlistRow()
        }
    }

    private fun loadHomeRows() {
        val history = Store.getHistory(this)
        if (history.isNotEmpty()) {
            addRow("Continue Watching", history, isContinue = true)
            updateHero(history.first())
        }
        fetchAndAddRow("Trending Now", "/trending/all/day", "movie", updateHeroIfFirst = history.isEmpty())
        fetchAndAddRow("Popular Movies", "/movie/popular", "movie")
        fetchAndAddRow("Popular TV Series", "/tv/popular", "tv")
        fetchAndAddRow("Top Rated Films", "/movie/top_rated", "movie")
        fetchAndAddRow("Popular Indian Cinema", "/discover/movie", "movie", "with_original_language=hi&sort_by=popularity.desc")
    }

    private fun loadMoviesRows() {
        fetchAndAddRow("Now Playing", "/movie/now_playing", "movie", updateHeroIfFirst = true)
        fetchAndAddRow("Popular Movies", "/movie/popular", "movie")
        fetchAndAddRow("Top Rated Movies", "/movie/top_rated", "movie")
        fetchAndAddRow("Action & Adventure", "/discover/movie", "movie", "with_genres=28&sort_by=popularity.desc")
        fetchAndAddRow("Sci-Fi & Fantasy", "/discover/movie", "movie", "with_genres=878&sort_by=popularity.desc")
    }

    private fun loadTvRows() {
        fetchAndAddRow("Trending TV Shows", "/trending/tv/week", "tv", updateHeroIfFirst = true)
        fetchAndAddRow("Popular TV Series", "/tv/popular", "tv")
        fetchAndAddRow("Top Rated Series", "/tv/top_rated", "tv")
        fetchAndAddRow("Drama & Thriller", "/discover/tv", "tv", "with_genres=18&sort_by=popularity.desc")
    }

    private fun loadWatchlistRow() {
        val saved = Store.getWatchlist(this)
        if (saved.isEmpty()) {
            heroTitle.text = "Your Watchlist is Empty"
            heroMeta.text = ""
            heroOverview.text = "Open any movie or TV show and press '+ Watchlist' to save it here."
            val empty = TextView(this).apply {
                text = "No saved titles yet."
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.mp_ink_secondary))
                textSize = 15f
                setPadding(0, 28, 0, 0)
            }
            rowsContainer.addView(empty)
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
        val label = TextView(this).apply {
            text = title
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.mp_ink))
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(0, 14, 0, 8)
        }
        val rv = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity, RecyclerView.HORIZONTAL, false)
            clipToPadding = false
            clipChildren = false
            setPadding(4, 6, 16, 12)
            adapter = PosterAdapter(
                items = items,
                showEpisodeBadge = isContinue,
                onFocused = { updateHero(it) },
                onClicked = { item ->
                    if (isContinue) {
                        launchPlayer(item, item.season, item.episode)
                    } else {
                        launchDetail(item)
                    }
                }
            )
        }
        rowsContainer.addView(label)
        rowsContainer.addView(rv)
    }

    private fun updateHero(item: MediaItem) {
        heroTitle.text = item.title
        heroOverview.text = item.overview.ifBlank { "Press OK to inspect details or watch now." }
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
        ImageLoader.clear()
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

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_MODERATE) {
            ImageLoader.clear()
        }
    }
}
