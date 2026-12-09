package io.github.adorexue.strata.launcher.di

import android.app.Application
import android.os.Build
import io.github.adorexue.strata.launcher.LaunchCoordinator
import io.github.adorexue.strata.launcher.core.account.AccountStore
import io.github.adorexue.strata.launcher.core.backend.NativeStrataBackend
import io.github.adorexue.strata.launcher.core.backend.PlaceholderStrataBackend
import io.github.adorexue.strata.launcher.core.backend.StrataBackend
import io.github.adorexue.strata.launcher.core.game.AssetManagerLwjglAssetSource
import io.github.adorexue.strata.launcher.core.game.GameDirectory
import io.github.adorexue.strata.launcher.core.jni.StrataNative
import io.github.adorexue.strata.launcher.core.runtime.StrataRuntime
import io.github.adorexue.strata.launcher.core.settings.LauncherSettings
import io.github.adorexue.strata.launcher.core.settings.SharedPreferencesLauncherSettings
import io.github.adorexue.strata.launcher.core.versions.FileVersionRepository
import io.github.adorexue.strata.launcher.core.versions.PlaceholderVersionRepository
import io.github.adorexue.strata.launcher.core.versions.VersionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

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

    /**
     * LWJGL module jars ship inside the APK (assets/lwjgl/jars), so a launch does not depend on a
     * separate download. The on-disk pack is only a fallback for builds that skip that step.
     */
    private val lwjglAssets = AssetManagerLwjglAssetSource(application.assets)

    /** Fallback: where an extracted LWJGL pack is expected; its absence only means it never shipped. */
    private val runtimePackRoot: File = File(application.filesDir, "lwjgl/pack")

    /**
     * The real backend needs the kernel's .so files and a readable instance directory; without
     * either, the placeholder keeps the UI honest instead of failing at launch time.
     */
    private val backend: StrataBackend = if (StrataNative.isAvailable) {
        NativeStrataBackend(
            gameDirectory = gameDirectory,
            nativeLibraryDir = application.applicationInfo.nativeLibraryDir,
            filesDir = application.filesDir,
            cacheDir = application.cacheDir,
            apiLevel = Build.VERSION.SDK_INT,
            scope = applicationScope,
            lwjglAssets = lwjglAssets,
            runtimePackRoot = runtimePackRoot,
        )
    } else {
        PlaceholderStrataBackend(applicationScope)
    }

    val runtime: StrataRuntime = StrataRuntime(
        backend = backend,
        scope = applicationScope,
    )

    val launchCoordinator: LaunchCoordinator = LaunchCoordinator(
        context = application,
        runtime = runtime,
        settings = settings,
    )
}
