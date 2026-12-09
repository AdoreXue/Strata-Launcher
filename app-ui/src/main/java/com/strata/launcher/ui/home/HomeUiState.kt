package com.strata.launcher.ui.home

import com.strata.launcher.core.model.GameVersion

/** A version row plus its selection flag, so DiffUtil can drive selection without notifyDataSetChanged. */
data class VersionRow(
    val version: GameVersion,
    val isSelected: Boolean,
)

data class HomeUiState(
    val rows: List<VersionRow> = emptyList(),
    val selected: GameVersion? = null,
)
