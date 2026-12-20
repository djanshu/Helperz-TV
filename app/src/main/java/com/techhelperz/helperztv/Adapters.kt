package com.techhelperz.helperztv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Category chips row (horizontal). */
class CategoryAdapter(
    private val onClick: (String) -> Unit,
    private val onLongClick: (String) -> Unit = {}
) : RecyclerView.Adapter<CategoryAdapter.Holder>() {

    private var items: List<String> = emptyList()
    var selected: String = "All"

    fun submit(list: List<String>, selectedCategory: String) {
        items = list
        selected = selectedCategory
        notifyDataSetChanged()
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(R.id.categoryName)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_category, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val category = items[position]
        holder.name.text = category
        holder.name.isSelected = category == selected
        // Remote: MENU/INFO key = long-press (lock/hide category).
        TvSupport.makeFocusable(holder.itemView, focusScale = 1.08f)
        holder.itemView.setOnClickListener { onClick(category) }
        holder.itemView.setOnLongClickListener {
            onLongClick(category)
            true
        }
        holder.itemView.setOnKeyListener(
            TvSupport.menuKeyListener { onLongClick(category) }
        )
    }

    override fun getItemCount(): Int = items.size
}

/** Channel / movie / series cards, in grid or list layout. */
class EntryAdapter(
    private val grid: Boolean,
    private val isFavorite: (Entry) -> Boolean,
    private val onClick: (Entry, Int) -> Unit,
    private val onLongClick: (Entry) -> Unit
) : RecyclerView.Adapter<EntryAdapter.Holder>() {

    private var items: List<Entry> = emptyList()

    fun submit(list: List<Entry>) {
        items = list
        notifyDataSetChanged()
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val logo: ImageView = view.findViewById(R.id.logo)
        val name: TextView = view.findViewById(R.id.name)
        val subtitle: TextView = view.findViewById(R.id.subtitle)
        val fav: TextView = view.findViewById(R.id.fav)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val layout = if (grid) R.layout.item_entry_grid else R.layout.item_entry_list
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = items[position]
        val locked = Store.hasPin && Store.isEntryLocked(entry)
        holder.name.text = (if (locked) "🔒 " else "") + entry.name
        val epg = if (entry.section == Section.LIVE) EpgStore.line(entry) else null
        val progress = if (entry.section != Section.LIVE &&
            Store.resumeDuration(entry) > 0 && Store.resumePosition(entry) > 0
        ) {
            "▶ ${(Store.resumePosition(entry) * 100 / Store.resumeDuration(entry))}% watched"
        } else {
            null
        }
        holder.subtitle.text = when {
            Store.isWatched(entry) -> "✓ Watched • ${entry.category}"
            progress != null -> progress
            else -> epg ?: entry.category
        }
        holder.fav.text = if (isFavorite(entry)) "★" else ""
        ImageLoader.load(entry.logo, holder.logo)
        // Remote: MENU/INFO key = long-press (favorite/lock/hide menu).
        TvSupport.makeFocusable(holder.itemView, focusScale = 1.04f)
        if (!holder.itemView.isFocused) {
            holder.itemView.scaleX = 1f
            holder.itemView.scaleY = 1f
        }
        holder.itemView.setOnClickListener { onClick(entry, holder.bindingAdapterPosition) }
        holder.itemView.setOnLongClickListener {
            onLongClick(entry)
            true
        }
        holder.itemView.setOnKeyListener(
            TvSupport.menuKeyListener { onLongClick(entry) }
        )
    }

    override fun getItemCount(): Int = items.size
}
