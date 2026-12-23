package com.moviepundit.tv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class PosterAdapter(
    private var items: List<MediaItem>,
    private val showEpisodeBadge: Boolean = false,
    private val onFocused: ((MediaItem) -> Unit)? = null,
    private val onClicked: (MediaItem) -> Unit
) : RecyclerView.Adapter<PosterAdapter.VH>() {

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val poster: ImageView = view.findViewById(R.id.cardPoster)
        val rating: TextView = view.findViewById(R.id.cardRating)
        val badge: TextView = view.findViewById(R.id.cardBadge)
        val title: TextView = view.findViewById(R.id.cardTitle)
        val meta: TextView = view.findViewById(R.id.cardMeta)
    }

    fun submit(newItems: List<MediaItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
        return VH(v)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.title.text = item.title
        holder.meta.text = buildString {
            if (item.year.isNotEmpty()) append(item.year).append(" · ")
            append(if (item.mediaType == "tv") "Series" else "Movie")
        }

        if (item.voteAverage > 0.1) {
            holder.rating.visibility = View.VISIBLE
            holder.rating.text = String.format("★ %.1f", item.voteAverage)
        } else {
            holder.rating.visibility = View.GONE
        }

        if (showEpisodeBadge && item.mediaType == "tv") {
            holder.badge.visibility = View.VISIBLE
            holder.badge.text = "S${item.season} E${item.episode}"
        } else if (showEpisodeBadge && item.durationSeconds > 0) {
            val pct = ((item.progressSeconds / item.durationSeconds) * 100).toInt().coerceIn(1, 99)
            holder.badge.visibility = View.VISIBLE
            holder.badge.text = "$pct%"
        } else {
            holder.badge.visibility = View.GONE
        }

        ImageLoader.load(item.posterUrl, holder.poster, 342)

        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.07f else 1.0f
            v.animate().scaleX(scale).scaleY(scale).setDuration(140).start()
            v.elevation = if (hasFocus) 10f else 0f
            if (hasFocus) onFocused?.invoke(item)
        }
        holder.itemView.setOnClickListener { onClicked(item) }
    }
}
