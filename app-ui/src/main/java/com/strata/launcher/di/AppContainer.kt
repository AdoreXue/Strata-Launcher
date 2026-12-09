package com.strata.launcher.di

import android.app.Application
import android.os.Build
import android.os.Environment
import com.strata.launcher.LaunchCoordinator
import com.strata.launcher.core.account.AccountStore
import com.strata.launcher.core.backend.NativeStrataBackend
import com.strata.launcher.core.backend.PlaceholderStrataBackend
import com.strata.launcher.core.backend.StrataBackend
import com.strata.launcher.core.game.AssetManagerLwjglAssetSource
import com.strata.launcher.core.game.GameDirectory
import com.strata.launcher.core.jni.StrataNative
import com.strata.launcher.core.log.LaunchTrace
import com.strata.launcher.core.runtime.StrataRuntime
import com.strata.launcher.core.settings.LauncherSettings
import com.strata.launcher.core.settings.SharedPreferencesLauncherSettings
import com.strata.launcher.core.versions.FileVersionRepository
import com.strata.launcher.core.versions.PlaceholderVersionRepository
import com.strata.launcher.core.versions.VersionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
     * On Android 11+ this path stays unreadable until the user grants all files access; the
     * settings screen storage category opens that toggle (StorageAccess), and the home screen
     * falls back to placeholder rows while the directory does not exist.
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
     * Launch trace. One file per attempt under files/logs, mirrored to shared storage so the user can
     * pull it off the phone without adb. The mirror opens only when all-files access is granted; the
     * private file always works.
     */
    val launchTrace: LaunchTrace = LaunchTrace(
        logDirectory = File(application.filesDir, "logs"),
        mirrorFile = File(Environment.getExternalStorageDirectory(), "Strata/logs/launcher.log"),
    ).apply { setEnabled(settings.state.value.launchTraceEnabled) }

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
            trace = launchTrace,
        )
    } else {
        PlaceholderStrataBackend(applicationScope)
    }

    val runtime: StrataRuntime = StrataRuntime(
        backend = backend,
        scope = applicationScope,
        trace = launchTrace,
    )

    init {
        // The trace follows the settings switch while the process lives, so turning it off in the
        // settings screen takes effect on the next launch without a restart.
        applicationScope.launch {
            settings.state.collect { snapshot -> launchTrace.setEnabled(snapshot.launchTraceEnabled) }
        }
    }

    val launchCoordinator: LaunchCoordinator = LaunchCoordinator(
        context = application,
        runtime = runtime,
        settings = settings,
    )
}
