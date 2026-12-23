package com.moviepundit.tv

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class DetailActivity : AppCompatActivity() {

    private lateinit var baseItem: MediaItem
    private var selectedSeason = 1
    private var selectedEpisode = 1
    private var seasonCount = 1

    private lateinit var btnPlay: Button
    private lateinit var btnWatchlist: Button
    private lateinit var tvSection: LinearLayout
    private lateinit var seasonsContainer: LinearLayout
    private lateinit var episodesRecycler: RecyclerView
    private lateinit var similarLabel: TextView
    private lateinit var similarRecycler: RecyclerView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_detail)

        baseItem = MediaItem(
            id = intent.getIntExtra("id", 0),
            mediaType = intent.getStringExtra("mediaType") ?: "movie",
            title = intent.getStringExtra("title") ?: "Untitled",
            overview = intent.getStringExtra("overview") ?: "",
            posterPath = intent.getStringExtra("posterPath") ?: "",
            backdropPath = intent.getStringExtra("backdropPath") ?: "",
            releaseDate = intent.getStringExtra("releaseDate") ?: "",
            voteAverage = intent.getDoubleExtra("voteAverage", 0.0)
        )

        btnPlay = findViewById(R.id.btnPlay)
        btnWatchlist = findViewById(R.id.btnWatchlist)
        tvSection = findViewById(R.id.tvSection)
        seasonsContainer = findViewById(R.id.seasonsContainer)
        episodesRecycler = findViewById(R.id.episodesRecycler)
        similarLabel = findViewById(R.id.similarLabel)
        similarRecycler = findViewById(R.id.similarRecycler)

        episodesRecycler.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
        similarRecycler.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)

        bindBasic(baseItem)
        syncWatchlistButton()

        btnPlay.setOnClickListener { openPlayer(selectedSeason, selectedEpisode) }
        btnWatchlist.setOnClickListener {
            Store.toggleWatchlist(this, baseItem)
            syncWatchlistButton()
        }
        findViewById<Button>(R.id.btnBack).setOnClickListener { finish() }

        btnPlay.requestFocus()
        loadDetails()
    }

    private fun bindBasic(item: MediaItem) {
        findViewById<TextView>(R.id.detailTitle).text = item.title
        findViewById<TextView>(R.id.detailOverview).text = item.overview
        val parts = mutableListOf<String>()
        if (item.voteAverage > 0.1) parts.add(String.format("★ %.1f", item.voteAverage))
        if (item.year.isNotEmpty()) parts.add(item.year)
        parts.add(if (item.mediaType == "tv") "Series" else "Movie")
        findViewById<TextView>(R.id.detailMeta).text = parts.joinToString("  ·  ")
        ImageLoader.load(item.posterUrl, findViewById(R.id.detailPoster), 342)
        ImageLoader.load(item.backdropUrl, findViewById(R.id.detailBackdrop), 960)
    }

    private fun syncWatchlistButton() {
        val saved = Store.isInWatchlist(this, baseItem.id, baseItem.mediaType)
        btnWatchlist.text = if (saved) "✓ Saved" else "+ Watchlist"
        btnWatchlist.isSelected = saved
    }

    private fun loadDetails() {
        TmdbClient.fetchDetailsAsync(this, baseItem.mediaType, baseItem.id) { details ->
            if (isFinishing || details == null) return@fetchDetailsAsync
            baseItem = details.item
            bindBasic(details.item)

            val metaParts = mutableListOf<String>()
            if (details.item.voteAverage > 0.1) metaParts.add(String.format("★ %.1f", details.item.voteAverage))
            if (details.item.year.isNotEmpty()) metaParts.add(details.item.year)
            if (details.runtimeMinutes > 0) metaParts.add("${details.runtimeMinutes / 60}h ${details.runtimeMinutes % 60}m")
            if (details.item.mediaType == "tv" && details.numberOfSeasons > 0) metaParts.add("${details.numberOfSeasons} Seasons")
            if (details.genres.isNotEmpty()) metaParts.add(details.genres.take(3).joinToString(" · "))
            findViewById<TextView>(R.id.detailMeta).text = metaParts.joinToString("  ·  ")

            if (details.item.mediaType == "tv") {
                seasonCount = details.numberOfSeasons.coerceAtLeast(1)
                renderSeasons(details.seasonNumbers)
            }

            if (details.similar.isNotEmpty()) {
                similarLabel.visibility = View.VISIBLE
                similarRecycler.adapter = PosterAdapter(details.similar) { sim ->
                    startActivity(Intent(this, DetailActivity::class.java).apply {
                        putExtra("id", sim.id)
                        putExtra("mediaType", sim.mediaType)
                        putExtra("title", sim.title)
                        putExtra("overview", sim.overview)
                        putExtra("posterPath", sim.posterPath)
                        putExtra("backdropPath", sim.backdropPath)
                        putExtra("releaseDate", sim.releaseDate)
                        putExtra("voteAverage", sim.voteAverage)
                    })
                }
            }
        }
    }

    private fun renderSeasons(seasons: List<Int>) {
        tvSection.visibility = View.VISIBLE
        seasonsContainer.removeAllViews()
        seasons.forEach { sNum ->
            val btn = Button(this).apply {
                text = "Season $sNum"
                isAllCaps = false
                setTextColor(ContextCompat.getColor(this@DetailActivity, R.color.mp_ink))
                setBackgroundResource(R.drawable.tv_button_selector)
                setPadding(24, 0, 24, 0)
                isSelected = sNum == selectedSeason
                val lp = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    (38 * resources.displayMetrics.density).toInt()
                ).apply { marginEnd = 10 }
                layoutParams = lp
                setOnClickListener {
                    selectedSeason = sNum
                    selectedEpisode = 1
                    for (i in 0 until seasonsContainer.childCount) {
                        seasonsContainer.getChildAt(i).isSelected = false
                    }
                    isSelected = true
                    loadEpisodes(sNum)
                }
            }
            seasonsContainer.addView(btn)
        }
        loadEpisodes(selectedSeason)
    }

    private fun loadEpisodes(seasonNumber: Int) {
        TmdbClient.fetchSeasonAsync(this, baseItem.id, seasonNumber) { eps ->
            if (isFinishing) return@fetchSeasonAsync
            episodesRecycler.adapter = object : RecyclerView.Adapter<EpisodeVH>() {
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): EpisodeVH {
                    val v = LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false)
                    return EpisodeVH(v)
                }
                override fun getItemCount(): Int = eps.size
                override fun onBindViewHolder(holder: EpisodeVH, position: Int) {
                    val ep = eps[position]
                    holder.num.text = "S${ep.seasonNumber} · E${ep.episodeNumber}" + if (ep.runtime > 0) " (${ep.runtime}m)" else ""
                    holder.title.text = ep.name
                    holder.overview.text = ep.overview.ifBlank { "Press OK to watch episode." }
                    holder.itemView.setOnFocusChangeListener { v, hasFocus ->
                        val s = if (hasFocus) 1.05f else 1.0f
                        v.animate().scaleX(s).scaleY(s).setDuration(120).start()
                    }
                    holder.itemView.setOnClickListener {
                        openPlayer(ep.seasonNumber, ep.episodeNumber)
                    }
                }
            }
        }
    }

    private fun openPlayer(season: Int, episode: Int) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra("id", baseItem.id)
            putExtra("mediaType", baseItem.mediaType)
            putExtra("title", baseItem.title)
            putExtra("posterPath", baseItem.posterPath)
            putExtra("backdropPath", baseItem.backdropPath)
            putExtra("releaseDate", baseItem.releaseDate)
            putExtra("voteAverage", baseItem.voteAverage)
            putExtra("season", season)
            putExtra("episode", episode)
        })
    }

    private class EpisodeVH(v: View) : RecyclerView.ViewHolder(v) {
        val num: TextView = v.findViewById(R.id.epNumber)
        val title: TextView = v.findViewById(R.id.epTitle)
        val overview: TextView = v.findViewById(R.id.epOverview)
    }
}
