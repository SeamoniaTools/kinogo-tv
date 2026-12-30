package com.kinogotv.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.kinogotv.app.R
import com.kinogotv.app.model.GenreFilter
import com.kinogotv.app.model.MovieCard
import com.kinogotv.app.model.NavSection
import com.kinogotv.app.model.SortOption
import com.kinogotv.app.model.YearFilter

class NavAdapter(
    private val items: List<NavSection>,
    private val onSectionSelected: (NavSection, Int) -> Unit
) : RecyclerView.Adapter<NavAdapter.VH>() {

    var selectedIndex: Int = 0
        private set

    fun setSelected(index: Int) {
        val old = selectedIndex
        selectedIndex = index
        if (old in items.indices) notifyItemChanged(old)
        if (index in items.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_nav, parent, false) as TextView
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tv.text = item.title
        holder.tv.isSelected = (position == selectedIndex)
        holder.tv.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                setSelected(pos)
                onSectionSelected(items[pos], pos)
            }
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
}

class SortAdapter(
    private val items: List<SortOption>,
    private val onSortSelected: (SortOption, Int) -> Unit
) : RecyclerView.Adapter<SortAdapter.VH>() {

    var selectedIndex: Int = 0
        private set

    fun setSelected(index: Int) {
        val old = selectedIndex
        selectedIndex = index
        if (old in items.indices) notifyItemChanged(old)
        if (index in items.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_genre, parent, false) as TextView
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tv.text = item.title
        holder.tv.isSelected = (position == selectedIndex)
        holder.tv.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                setSelected(pos)
                onSortSelected(items[pos], pos)
            }
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
}

class GenreAdapter(
    private val items: List<GenreFilter>,
    private val onGenreSelected: (GenreFilter, Int) -> Unit
) : RecyclerView.Adapter<GenreAdapter.VH>() {

    var selectedIndex: Int = 0
        private set

    fun setSelected(index: Int) {
        val old = selectedIndex
        selectedIndex = index
        if (old in items.indices) notifyItemChanged(old)
        if (index in items.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_genre, parent, false) as TextView
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tv.text = item.title
        holder.tv.isSelected = (position == selectedIndex)
        holder.tv.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                setSelected(pos)
                onGenreSelected(items[pos], pos)
            }
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
}

class YearAdapter(
    private val items: List<YearFilter>,
    private val onYearSelected: (YearFilter, Int) -> Unit
) : RecyclerView.Adapter<YearAdapter.VH>() {

    var selectedIndex: Int = 0
        private set

    fun setSelected(index: Int) {
        val old = selectedIndex
        selectedIndex = index
        if (old in items.indices) notifyItemChanged(old)
        if (index in items.indices) notifyItemChanged(index)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_genre, parent, false) as TextView
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tv.text = item.title
        holder.tv.isSelected = (position == selectedIndex)
        holder.tv.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                setSelected(pos)
                onYearSelected(items[pos], pos)
            }
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(val tv: TextView) : RecyclerView.ViewHolder(tv)
}

class MovieCardAdapter(
    private val onCardClicked: (MovieCard) -> Unit,
    private val onNearEndReached: () -> Unit,
    private val progressLookup: (String) -> Int
) : RecyclerView.Adapter<MovieCardAdapter.VH>() {

    private val items = mutableListOf<MovieCard>()

    fun submitList(newItems: List<MovieCard>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    fun appendList(moreItems: List<MovieCard>) {
        if (moreItems.isEmpty()) return
        val existingUrls = items.mapTo(HashSet()) { it.url }
        val filtered = moreItems.filter { it.url !in existingUrls }
        if (filtered.isEmpty()) return
        val start = items.size
        items.addAll(filtered)
        notifyItemRangeInserted(start, filtered.size)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_movie_card, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.tvTitle.text = item.title

        val metaParts = buildList {
            if (item.year.isNotBlank()) add(item.year)
            if (item.genre.isNotBlank()) add(item.genre)
        }
        holder.tvMeta.text = metaParts.joinToString(" • ").ifBlank {
            if (item.isSeries) "Сериал" else "Фильм"
        }

        if (item.rating.isNotBlank()) {
            holder.tvRating.visibility = View.VISIBLE
            holder.tvRating.text = item.rating
        } else {
            holder.tvRating.visibility = View.GONE
        }

        if (item.imdbRating.isNotBlank()) {
            holder.tvImdb.visibility = View.VISIBLE
            holder.tvImdb.text = item.imdbRating
        } else {
            holder.tvImdb.visibility = View.GONE
        }

        if (item.qualityOrSeries.isNotBlank()) {
            holder.tvQuality.visibility = View.VISIBLE
            holder.tvQuality.text = item.qualityOrSeries
        } else {
            holder.tvQuality.visibility = View.GONE
        }

        val progress = progressLookup(item.url)
        if (progress > 0) {
            holder.progressBar.visibility = View.VISIBLE
            holder.progressBar.progress = progress
        } else {
            holder.progressBar.visibility = View.GONE
        }

        if (item.posterUrl.isNotBlank()) {
            holder.ivPoster.load(item.posterUrl) {
                crossfade(true)
            }
        } else {
            holder.ivPoster.setImageDrawable(null)
        }

        holder.itemView.setOnFocusChangeListener { v, hasFocus ->
            val scale = if (hasFocus) 1.045f else 1.0f
            v.animate().scaleX(scale).scaleY(scale).setDuration(130).start()
            v.elevation = if (hasFocus) 10f else 0f
        }

        holder.itemView.setOnClickListener {
            onCardClicked(item)
        }

        if (position >= items.size - 4) {
            onNearEndReached()
        }
    }

    override fun getItemCount(): Int = items.size

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val ivPoster: ImageView = view.findViewById(R.id.ivPoster)
        val tvRating: TextView = view.findViewById(R.id.tvRatingBadge)
        val tvImdb: TextView = view.findViewById(R.id.tvImdbCardBadge)
        val tvQuality: TextView = view.findViewById(R.id.tvQualityBadge)
        val tvTitle: TextView = view.findViewById(R.id.tvCardTitle)
        val tvMeta: TextView = view.findViewById(R.id.tvCardMeta)
        val progressBar: ProgressBar = view.findViewById(R.id.watchProgressBar)
    }
}
