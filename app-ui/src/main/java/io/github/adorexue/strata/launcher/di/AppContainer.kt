package io.github.adorexue.strata.launcher.di

import android.app.Application
import io.github.adorexue.strata.launcher.LaunchCoordinator
import io.github.adorexue.strata.launcher.core.account.AccountStore
import io.github.adorexue.strata.launcher.core.backend.PlaceholderStrataBackend
import io.github.adorexue.strata.launcher.core.runtime.StrataRuntime
import io.github.adorexue.strata.launcher.core.settings.LauncherSettings
import io.github.adorexue.strata.launcher.core.settings.SharedPreferencesLauncherSettings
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

    val settings: LauncherSettings = SharedPreferencesLauncherSettings(application)
    val versions: VersionRepository = PlaceholderVersionRepository()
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
