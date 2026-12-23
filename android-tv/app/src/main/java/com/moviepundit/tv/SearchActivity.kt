package com.moviepundit.tv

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
    private lateinit var adapter: PosterAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        searchBox = findViewById(R.id.searchBox)
        searchStatus = findViewById(R.id.searchStatus)
        val grid = findViewById<RecyclerView>(R.id.searchGrid)
        grid.layoutManager = GridLayoutManager(this, 6)

        adapter = PosterAdapter(emptyList()) { item ->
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
        searchBox.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                performSearch()
                true
            } else false
        }
        searchBox.requestFocus()
    }

    private fun performSearch() {
        val q = searchBox.text.toString().trim()
        if (q.length < 2) {
            searchStatus.text = "Enter at least 2 characters."
            return
        }
        searchStatus.text = "Searching \"$q\"…"
        TmdbClient.searchMultiAsync(this, q) { results ->
            if (isFinishing) return@searchMultiAsync
            adapter.submit(results)
            searchStatus.text = if (results.isEmpty()) "No results for \"$q\"." else "${results.size} results for \"$q\""
        }
    }
}
