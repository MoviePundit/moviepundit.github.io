package com.moviepundit.phone

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class PosterAdapter(
    items: List<MediaItem>,
    private val showEpisodeBadge: Boolean = false,
    private val useGridSizing: Boolean = false,
    private val onClicked: (MediaItem) -> Unit
) : RecyclerView.Adapter<PosterAdapter.VH>() {

    private val data = items.toMutableList()

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val poster: ImageView = view.findViewById(R.id.cardPoster)
        val rating: TextView = view.findViewById(R.id.cardRating)
        val badge: TextView = view.findViewById(R.id.cardBadge)
        val title: TextView = view.findViewById(R.id.cardTitle)
        val meta: TextView = view.findViewById(R.id.cardMeta)
    }

    fun submit(newItems: List<MediaItem>) {
        data.clear()
        data.addAll(newItems)
        notifyDataSetChanged()
    }

    fun append(moreItems: List<MediaItem>) {
        if (moreItems.isEmpty()) return
        val start = data.size
        data.addAll(moreItems)
        notifyItemRangeInserted(start, moreItems.size)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
        if (useGridSizing) {
            val density = parent.resources.displayMetrics.density
            val lp = ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                val m = (4 * density).toInt()
                setMargins(m, m, m, (8 * density).toInt())
            }
            v.layoutParams = lp
        }
        return VH(v)
    }

    override fun getItemCount(): Int = data.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = data[position]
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
        holder.itemView.setOnClickListener { onClicked(item) }
    }
}
