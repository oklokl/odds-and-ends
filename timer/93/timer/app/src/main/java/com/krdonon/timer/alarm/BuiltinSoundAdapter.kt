package com.krdonon.timer.alarm

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.radiobutton.MaterialRadioButton
import com.krdonon.timer.AppColorTheme
import com.krdonon.timer.AppThemePrefs
import com.krdonon.timer.R

sealed class BuiltinSoundListRow {
    data class CategoryHeader(val title: String, val isFirst: Boolean) : BuiltinSoundListRow()
    data class DefaultSound(val title: String) : BuiltinSoundListRow()
    data class BuiltinSound(val item: BuiltinSoundItem) : BuiltinSoundListRow()
}

sealed class SelectedSoundKey {
    data object Default : SelectedSoundKey()
    data class Builtin(val relativePath: String) : SelectedSoundKey()
    data object None : SelectedSoundKey()
}

class BuiltinSoundAdapter(
    private val onRowClicked: (BuiltinSoundListRow) -> Unit,
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var rows: List<BuiltinSoundListRow> = emptyList()
    private var selectedKey: SelectedSoundKey = SelectedSoundKey.None

    fun submitData(newRows: List<BuiltinSoundListRow>, newSelected: SelectedSoundKey) {
        rows = newRows
        selectedKey = newSelected
        notifyDataSetChanged()
    }

    fun updateSelection(newSelected: SelectedSoundKey) {
        if (selectedKey == newSelected) return
        selectedKey = newSelected
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int = when (rows[position]) {
        is BuiltinSoundListRow.CategoryHeader -> TYPE_HEADER
        is BuiltinSoundListRow.DefaultSound,
        is BuiltinSoundListRow.BuiltinSound -> TYPE_ITEM
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_HEADER -> HeaderVH(inflater.inflate(R.layout.item_builtin_sound_category, parent, false))
            else -> ItemVH(inflater.inflate(R.layout.item_builtin_sound_row, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row = rows[position]
        when (holder) {
            is HeaderVH -> holder.bind(row as BuiltinSoundListRow.CategoryHeader)
            is ItemVH -> holder.bind(row, isSelected(row), onRowClicked)
        }
    }

    private fun isSelected(row: BuiltinSoundListRow): Boolean = when (row) {
        is BuiltinSoundListRow.DefaultSound -> selectedKey is SelectedSoundKey.Default
        is BuiltinSoundListRow.BuiltinSound -> {
            val sel = selectedKey as? SelectedSoundKey.Builtin
            sel != null && sel.relativePath == row.item.relativePath
        }
        is BuiltinSoundListRow.CategoryHeader -> false
    }

    private class HeaderVH(view: View) : RecyclerView.ViewHolder(view) {
        private val tvTitle: TextView = view.findViewById(R.id.tvCategoryTitle)

        fun bind(row: BuiltinSoundListRow.CategoryHeader) {
            tvTitle.text = row.title
            val density = itemView.resources.displayMetrics.density
            val topPad = ((if (row.isFirst) 6f else 18f) * density).toInt()
            itemView.setPaddingRelative(
                itemView.paddingStart,
                topPad,
                itemView.paddingEnd,
                itemView.paddingBottom
            )
        }
    }

    private class ItemVH(view: View) : RecyclerView.ViewHolder(view) {
        private val card: MaterialCardView = view.findViewById(R.id.soundRowCard)
        private val radio: MaterialRadioButton = view.findViewById(R.id.rbSelected)
        private val tvName: TextView = view.findViewById(R.id.tvSoundName)

        fun bind(
            row: BuiltinSoundListRow,
            selected: Boolean,
            onRowClicked: (BuiltinSoundListRow) -> Unit,
        ) {
            val ctx = itemView.context
            val theme = AppThemePrefs.getSelectedTheme(ctx)
            val isAmoled = theme == AppColorTheme.AMOLED_BLACK
            val density = ctx.resources.displayMetrics.density

            val title = when (row) {
                is BuiltinSoundListRow.DefaultSound -> row.title
                is BuiltinSoundListRow.BuiltinSound -> row.item.displayName
                is BuiltinSoundListRow.CategoryHeader -> ""
            }
            tvName.text = title
            tvName.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)

            val accent = if (isAmoled) Color.WHITE else AppThemePrefs.resolveColor(ctx, R.attr.appAccentPrimary)
            val normalStroke = AppThemePrefs.resolveColor(ctx, R.attr.appStrokeColor)
            val normalCardBg = AppThemePrefs.resolveColor(ctx, R.attr.appSurfaceCard)
            val unselectedTint = AppThemePrefs.resolveColor(ctx, R.attr.appTextSecondary)

            radio.isChecked = selected
            radio.buttonTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent, unselectedTint)
            )

            card.setCardBackgroundColor(normalCardBg)
            card.strokeColor = if (selected) accent else normalStroke
            card.strokeWidth = ((if (selected) 2f else 1f) * density).toInt()

            card.setOnClickListener {
                onRowClicked(row)
            }
        }
    }

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1
    }
}
