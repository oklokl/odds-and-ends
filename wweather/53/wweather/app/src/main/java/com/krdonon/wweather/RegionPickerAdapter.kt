package com.krdonon.wweather

import android.graphics.Color
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

/**
 * Lazy-loading 3-country accordion adapter (KR -> JP -> US) backed directly by per-country lists.
 * Avoids allocating wrapper item lists for 37,000+ rows when expanding/filtering.
 */
class RegionPickerAdapter(
    private val onToggleCountry: (RegionCountry) -> Unit,
    private val onRegionClick: (LocalRegion) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_REGION = 1
        private const val VIEW_TYPE_EMPTY = 2
    }

    private data class Section(
        val country: RegionCountry,
        var items: List<LocalRegion>,
        var expanded: Boolean
    ) {
        fun rowCount(): Int = 1 + if (expanded) items.size.coerceAtLeast(1) else 0
    }

    private val sections: List<Section> = RegionCountry.ORDERED.map {
        Section(country = it, items = emptyList(), expanded = false)
    }

    private var selectedKey: String? = null
    private var postalSearchCountries: Set<RegionCountry> = emptySet()

    fun setData(
        grouped: Map<RegionCountry, List<LocalRegion>>,
        expandedStates: Map<RegionCountry, Boolean>,
        selectedRegionKey: String?,
        postalCountries: Set<RegionCountry> = emptySet()
    ) {
        selectedKey = selectedRegionKey
        postalSearchCountries = postalCountries
        for (section in sections) {
            section.items = grouped[section.country].orEmpty()
            section.expanded = expandedStates[section.country] ?: false
        }
        notifyDataSetChanged()
    }

    fun setSelectedRegionKey(key: String?) {
        if (selectedKey == key) return
        selectedKey = key
        notifyDataSetChanged()
    }

    fun findAdapterPosition(region: LocalRegion): Int {
        val targetKey = region.uniqueKey()
        var offset = 0
        for (section in sections) {
            if (!section.expanded) {
                offset += 1
                continue
            }
            if (section.items.isEmpty()) {
                offset += 2
                continue
            }
            val idx = section.items.indexOfFirst { it.uniqueKey() == targetKey }
            if (idx >= 0) {
                return offset + 1 + idx
            }
            offset += 1 + section.items.size
        }
        return RecyclerView.NO_POSITION
    }

    override fun getItemCount(): Int {
        var total = 0
        for (s in sections) {
            total += s.rowCount()
        }
        return total
    }

    override fun getItemViewType(position: Int): Int {
        var cursor = position
        for (section in sections) {
            if (cursor == 0) return VIEW_TYPE_HEADER
            cursor -= 1
            if (section.expanded) {
                val contentSize = section.items.size.coerceAtLeast(1)
                if (cursor < contentSize) {
                    return if (section.items.isEmpty()) VIEW_TYPE_EMPTY else VIEW_TYPE_REGION
                }
                cursor -= contentSize
            }
        }
        return VIEW_TYPE_EMPTY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> HeaderViewHolder(
                inflater.inflate(R.layout.item_region_country_header, parent, false)
            )
            VIEW_TYPE_REGION -> RegionViewHolder(
                inflater.inflate(R.layout.item_region_entry, parent, false)
            )
            else -> EmptyViewHolder(
                inflater.inflate(R.layout.item_region_entry, parent, false)
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        var cursor = position
        for (section in sections) {
            if (cursor == 0) {
                (holder as HeaderViewHolder).bind(section)
                return
            }
            cursor -= 1
            if (section.expanded) {
                val contentSize = section.items.size.coerceAtLeast(1)
                if (cursor < contentSize) {
                    if (section.items.isEmpty()) {
                        (holder as EmptyViewHolder).bind()
                    } else {
                        val region = section.items[cursor]
                        (holder as RegionViewHolder).bind(
                            region = region,
                            isSelected = region.uniqueKey() == selectedKey
                        )
                    }
                    return
                }
                cursor -= contentSize
            }
        }
    }

    private inner class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val titleText: TextView = itemView.findViewById(R.id.countryHeaderTitle)
        private val countText: TextView = itemView.findViewById(R.id.countryHeaderCount)
        private val chevronView: ImageView = itemView.findViewById(R.id.countryHeaderChevron)

        fun bind(section: Section) {
            val ctx = itemView.context
            val titleRes = when (section.country) {
                RegionCountry.KR -> R.string.region_country_kr
                RegionCountry.JP -> R.string.region_country_jp
                RegionCountry.US -> R.string.region_country_us
            }
            titleText.setText(titleRes)
            val countFmtRes = if (section.country in postalSearchCountries) {
                R.string.region_country_postal_count_format
            } else {
                R.string.region_country_count_format
            }
            countText.text = ctx.getString(countFmtRes, section.items.size)
            chevronView.rotation = if (section.expanded) 180f else 0f
            chevronView.contentDescription = ctx.getString(
                if (section.expanded) R.string.region_collapse_desc else R.string.region_expand_desc
            )
            itemView.setBackgroundColor(
                ContextCompat.getColor(
                    ctx,
                    if (section.expanded) R.color.btn_secondary_bg else R.color.bg_card
                )
            )
            itemView.setOnClickListener { onToggleCountry(section.country) }
        }
    }

    private inner class RegionViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val primaryText: TextView = itemView.findViewById(R.id.regionEntryPrimary)
        private val secondaryText: TextView = itemView.findViewById(R.id.regionEntrySecondary)

        fun bind(region: LocalRegion, isSelected: Boolean) {
            val ctx = itemView.context
            primaryText.text = region.displayName
            if (region.secondaryName.isNotEmpty()) {
                secondaryText.text = region.secondaryName
                secondaryText.visibility = View.VISIBLE
            } else {
                secondaryText.visibility = View.GONE
            }

            if (!region.isSelectable) {
                itemView.setBackgroundColor(Color.TRANSPARENT)
                primaryText.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
                primaryText.setTypeface(null, Typeface.NORMAL)
                secondaryText.setTextColor(ContextCompat.getColor(ctx, R.color.brand_red))
            } else if (isSelected) {
                itemView.setBackgroundColor(ContextCompat.getColor(ctx, R.color.brand_green_soft))
                primaryText.setTextColor(ContextCompat.getColor(ctx, R.color.brand_green_dark))
                primaryText.setTypeface(null, Typeface.BOLD)
                secondaryText.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            } else {
                itemView.setBackgroundColor(Color.TRANSPARENT)
                primaryText.setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
                primaryText.setTypeface(null, Typeface.NORMAL)
                secondaryText.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            }
            itemView.setOnClickListener { onRegionClick(region) }
        }
    }

    private class EmptyViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val primaryText: TextView = itemView.findViewById(R.id.regionEntryPrimary)
        private val secondaryText: TextView = itemView.findViewById(R.id.regionEntrySecondary)

        fun bind() {
            val ctx = itemView.context
            itemView.setBackgroundColor(Color.TRANSPARENT)
            primaryText.setText(R.string.region_no_results)
            primaryText.setTextColor(ContextCompat.getColor(ctx, R.color.text_muted))
            primaryText.setTypeface(null, Typeface.NORMAL)
            secondaryText.visibility = View.GONE
            itemView.setOnClickListener(null)
        }
    }
}
