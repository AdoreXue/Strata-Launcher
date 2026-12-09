package io.github.adorexue.strata.launcher.navigation

import androidx.annotation.IdRes
import io.github.adorexue.strata.launcher.R

/** The four top-level destinations of the landscape NavigationRail. */
enum class LauncherDestination(
    val key: String,
    @IdRes val menuId: Int,
    val tag: String,
) {
    HOME("home", R.id.nav_home, "destination_home"),
    ACCOUNTS("accounts", R.id.nav_accounts, "destination_accounts"),
    DOWNLOADS("downloads", R.id.nav_downloads, "destination_downloads"),
    SETTINGS("settings", R.id.nav_settings, "destination_settings");

    companion object {
        fun fromKey(key: String?): LauncherDestination = entries.firstOrNull { it.key == key } ?: HOME

        fun fromMenuId(@IdRes menuId: Int): LauncherDestination = entries.firstOrNull { it.menuId == menuId } ?: HOME
    }
}
