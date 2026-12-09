package io.github.adorexue.strata.launcher.ui.home

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.github.adorexue.strata.launcher.R
import io.github.adorexue.strata.launcher.core.model.GameVersion
import io.github.adorexue.strata.launcher.databinding.ItemVersionBinding
import io.github.adorexue.strata.launcher.ui.common.loaderLabel

/**
 * Landscape rows: icon, name/meta block, loader tag and a launch action on one horizontal line.
 * Always driven by [submitList]; notifyDataSetChanged is never used.
 */
class VersionAdapter(
    private val onSelected: (GameVersion) -> Unit,
    private val onLaunch: (GameVersion) -> Unit,
) : ListAdapter<VersionRow, VersionAdapter.VersionViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VersionViewHolder {
        val binding = ItemVersionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VersionViewHolder(binding)
    }

    override fun onBindViewHolder(holder: VersionViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VersionViewHolder(
        private val binding: ItemVersionBinding,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: VersionRow) {
            val version = row.version
            val context = binding.root.context

            binding.versionIcon.text = version.displayName.take(1)
            binding.versionName.text = version.displayName
            binding.versionMeta.text = buildString {
                append(version.minecraftVersion)
                append(" · ")
                append(context.loaderLabel(version.loader))
                if (version.modCount > 0) {
                    append(" · ")
                    append(context.getString(R.string.value_mods, version.modCount))
                }
            }

            val strokeWidth = if (row.isSelected) SELECTED_STROKE_DP else 0
            binding.versionCard.strokeWidth = (strokeWidth * context.resources.displayMetrics.density).toInt()
            binding.versionCard.strokeColor = ContextCompat.getColor(context, R.color.strata_primary)
            binding.versionCard.isChecked = row.isSelected

            binding.root.setOnClickListener { onSelected(version) }
            binding.versionLaunch.setOnClickListener { onLaunch(version) }
        }
    }

    private companion object {
        const val SELECTED_STROKE_DP = 2

        val DIFF_CALLBACK = object : DiffUtil.ItemCallback<VersionRow>() {
            override fun areItemsTheSame(oldItem: VersionRow, newItem: VersionRow): Boolean =
                oldItem.version.id == newItem.version.id

            override fun areContentsTheSame(oldItem: VersionRow, newItem: VersionRow): Boolean =
                oldItem == newItem
        }
    }
}
