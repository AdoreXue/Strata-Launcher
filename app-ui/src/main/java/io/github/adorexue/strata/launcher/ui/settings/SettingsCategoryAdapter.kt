package io.github.adorexue.strata.launcher.ui.settings

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.github.adorexue.strata.launcher.R
import io.github.adorexue.strata.launcher.databinding.ItemSettingsCategoryBinding

/** Left rail of the settings screen; selection changes are pushed through submitList. */
class SettingsCategoryAdapter(
    private val onCategorySelected: (SettingsCategory) -> Unit,
) : ListAdapter<SettingsCategoryRow, SettingsCategoryAdapter.CategoryViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CategoryViewHolder {
        val binding = ItemSettingsCategoryBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return CategoryViewHolder(binding)
    }

    override fun onBindViewHolder(holder: CategoryViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class CategoryViewHolder(
        private val binding: ItemSettingsCategoryBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: SettingsCategoryRow) {
            val context = binding.root.context
            binding.categoryTitle.text = context.getString(row.category.titleRes)

            val density = context.resources.displayMetrics.density
            binding.categoryCard.strokeWidth = if (row.isSelected) (SELECTED_STROKE_DP * density).toInt() else 0
            binding.categoryCard.strokeColor = ContextCompat.getColor(context, R.color.strata_primary)
            binding.categoryCard.isChecked = row.isSelected

            binding.root.setOnClickListener { onCategorySelected(row.category) }
        }
    }

    private companion object {
        const val SELECTED_STROKE_DP = 2

        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<SettingsCategoryRow>() {
            override fun areItemsTheSame(oldItem: SettingsCategoryRow, newItem: SettingsCategoryRow): Boolean =
                oldItem.category == newItem.category

            override fun areContentsTheSame(oldItem: SettingsCategoryRow, newItem: SettingsCategoryRow): Boolean =
                oldItem == newItem
        }
    }
}
