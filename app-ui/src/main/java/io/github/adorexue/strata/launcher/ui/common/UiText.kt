package io.github.adorexue.strata.launcher.ui.common

import android.content.Context
import android.text.format.DateUtils
import android.widget.Toast
import io.github.adorexue.strata.launcher.R
import io.github.adorexue.strata.launcher.core.model.GameLoader

fun Context.loaderLabel(loader: GameLoader): String = when (loader) {
    GameLoader.VANILLA -> getString(R.string.loader_vanilla)
    GameLoader.FABRIC -> getString(R.string.loader_fabric)
    GameLoader.FORGE -> getString(R.string.loader_forge)
}

fun Context.lastPlayedText(lastPlayedAtMillis: Long?): String {
    if (lastPlayedAtMillis == null) return getString(R.string.value_never)
    return DateUtils.getRelativeTimeSpanString(
        lastPlayedAtMillis,
        System.currentTimeMillis(),
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_RELATIVE,
    ).toString()
}

fun Context.toast(text: String) {
    Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}
