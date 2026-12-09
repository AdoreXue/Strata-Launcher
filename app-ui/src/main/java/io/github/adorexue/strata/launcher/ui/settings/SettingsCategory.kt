package io.github.adorexue.strata.launcher.ui.settings

import androidx.annotation.StringRes
import io.github.adorexue.strata.launcher.R

/** Left column entries of the landscape settings screen. */
enum class SettingsCategory(@StringRes val titleRes: Int) {
    JAVA(R.string.settings_category_java),
    MEMORY(R.string.settings_category_memory),
    RENDERER(R.string.settings_category_renderer),
    OVERLAY(R.string.settings_category_overlay),
    STORAGE(R.string.settings_category_storage),
}

data class SettingsCategoryRow(
    val category: SettingsCategory,
    val isSelected: Boolean,
)
