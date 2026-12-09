package io.github.adorexue.strata.launcher.di

import android.app.Application
import io.github.adorexue.strata.launcher.LaunchCoordinator
import io.github.adorexue.strata.launcher.core.account.AccountStore
import io.github.adorexue.strata.launcher.core.backend.PlaceholderStrataBackend
import io.github.adorexue.strata.launcher.core.game.GameDirectory
import io.github.adorexue.strata.launcher.core.runtime.StrataRuntime
import io.github.adorexue.strata.launcher.core.settings.LauncherSettings
import io.github.adorexue.strata.launcher.core.settings.SharedPreferencesLauncherSettings
import io.github.adorexue.strata.launcher.core.versions.FileVersionRepository
import io.github.adorexue.strata.launcher.core.versions.PlaceholderVersionRepository
import io.github.adorexue.strata.launcher.core.versions.VersionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-wide object graph. Deliberately hand-rolled: the launcher stays on plain Android Views,
 * so no injection framework is pulled in.
 */
class AppContainer(application: Application) {

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /**
     * Where the Strata asset/download side stages the instance; the launcher only reads it.
     *
     * TODO(strata): the manifest declares MANAGE_EXTERNAL_STORAGE, but until the settings screen
     * sends the user to the "all files access" toggle, this path is unreadable on Android 11+ and
     * the home screen stays on placeholder rows. Add that entry before M3 end-to-end testing.
     */
    val gameDirectory: GameDirectory = GameDirectory.default()

    val settings: LauncherSettings = SharedPreferencesLauncherSettings(application)

    /**
     * Real instance scanning once the game directory exists; placeholder rows until the asset
     * pipeline has populated it, so the home screen is never empty during bring-up.
     */
    val versions: VersionRepository = if (gameDirectory.exists) {
        FileVersionRepository(gameDirectory)
    } else {
        PlaceholderVersionRepository()
    }
    val accountStore: AccountStore = AccountStore()

    val runtime: StrataRuntime = StrataRuntime(
        backend = PlaceholderStrataBackend(applicationScope),
        scope = applicationScope,
    )

    val launchCoordinator: LaunchCoordinator = LaunchCoordinator(
        context = application,
        runtime = runtime,
        settings = settings,
    )
}
