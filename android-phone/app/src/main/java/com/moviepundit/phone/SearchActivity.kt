package com.moviepundit.phone

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

class SearchActivity : AppCompatActivity() {

    private lateinit var searchBox: EditText
    private lateinit var searchStatus: TextView
    private lateinit var searchSortBtn: Button
    private lateinit var adapter: PosterAdapter

    private var lastResults: List<MediaItem> = emptyList()
    private var lastQuery = ""
    private var sortMode = "weighted"

    private val sortOptions = listOf(
        "weighted" to "Weighted",
        "popularity" to "Popular",
        "year_desc" to "Year ↓",
        "year_asc" to "Year ↑",
        "rating" to "Raw Rating",
        "relevance" to "TMDB Default"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        searchBox = findViewById(R.id.searchBox)
        searchStatus = findViewById(R.id.searchStatus)
        searchSortBtn = findViewById(R.id.searchSortBtn)
        val grid = findViewById<RecyclerView>(R.id.searchGrid)
        grid.layoutManager = GridLayoutManager(this, 3)

        adapter = PosterAdapter(emptyList(), useGridSizing = true) { item ->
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
        grid.adapter = adapter

        findViewById<Button>(R.id.searchBack).setOnClickListener { finish() }
        findViewById<Button>(R.id.searchSubmit).setOnClickListener { performSearch() }
        searchSortBtn.setOnClickListener { showSortDialog() }
        searchBox.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch()
                true
            } else false
        }
        searchBox.requestFocus()
    }

    private fun computeMeanVote(items: List<MediaItem>): Double {
        val rated = items.filter { it.voteCount > 0 && it.voteAverage > 0.0 }
        if (rated.size < 5) return 6.7
        return rated.sumOf { it.voteAverage } / rated.size
    }

    private fun showSortDialog() {
        val labels = sortOptions.map { (id, label) ->
            if (id == sortMode) "$label ✓" else label
        }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Sort Search Results")
            .setItems(labels) { _, which ->
                val (id, label) = sortOptions[which]
                sortMode = id
                searchSortBtn.text = "Sort: $label ▾"
                renderResults()
            }
            .show()
    }

    private fun renderResults() {
        if (lastResults.isEmpty()) {
            adapter.submit(emptyList())
            if (lastQuery.length >= 2) {
                searchStatus.text = "No results for \"$lastQuery\"."
            }
            return
        }
        val meanC = computeMeanVote(lastResults)
        val sorted = when (sortMode) {
            "weighted" -> lastResults.sortedByDescending { it.weightedRating(meanC, 250.0) }
            "popularity" -> lastResults.sortedByDescending { it.popularity }
            "year_desc" -> lastResults.sortedByDescending { it.year.ifEmpty { "0000" } }
            "year_asc" -> lastResults.sortedBy { it.year.ifEmpty { "9999" } }
            "rating" -> lastResults.sortedByDescending { it.voteAverage }
            else -> lastResults
        }
        adapter.submit(sorted)
        val extra = if (sortMode == "weighted") String.format(" · WR (C=%.1f, m=250)", meanC) else ""
        searchStatus.text = "${sorted.size} results$extra"
    }

    private fun performSearch() {
        val q = searchBox.text.toString().trim()
        lastQuery = q
        if (q.length < 2) {
            searchStatus.text = "Enter at least 2 characters."
            return
        }
        searchStatus.text = "Searching \"$q\"…"
        TmdbClient.searchMultiAsync(this, q) { results ->
            if (isFinishing) return@searchMultiAsync
            lastResults = results
            renderResults()
        }
    }
}
