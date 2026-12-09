package io.github.adorexue.strata.launcher.core.launch

import io.github.adorexue.strata.launcher.core.model.AccountRef
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.core.model.LaunchDescriptor

/**
 * Builds the `main` arguments and system properties for a Minecraft Java client session.
 *
 * This file only *describes* the launch; it never starts a JVM. The descriptor is handed to
 * `StrataBackend.runMain`, which maps it onto `stratum_jvm_run_main_args(desc, &exitCode)`.
 *
 * Property policy (the kernel applies exactly what it is given, it guesses no defaults):
 * - `java.library.path` and `org.lwjgl.librarypath` point at the directory that actually holds
 *   `liblwjgl.so` / `libGL.so` / `libglfw.so` / `libopenal.so`. In this app that is normally
 *   `Context.applicationInfo.nativeLibraryDir`; if LWJGL natives are shipped as assets instead,
 *   pass the extracted directory as long as it is readable by the app.
 * - `org.lwjgl.opengl.libname=libGL.so` selects the Android GL bridge.
 *
 * TODO(strata): the ABI has no classpath field yet. Classpath assembly (vanilla jars + client jar
 * + LWJGL 3.3.1 jars) is tracked in docs/architecture.md (M3) and needs a kernel-side contract.
 */
object MinecraftLaunchArguments {

    const val MAIN_CLASS = "net.minecraft.client.main.Main"

    private const val OFFLINE_ACCESS_TOKEN = "0"
    private const val OFFLINE_UUID = "0"
    private const val USER_TYPE_LEGACY = "legacy"
    private const val VERSION_TYPE_RELEASE = "release"

    /**
     * @param gameDir instance directory, e.g. `/storage/emulated/0/Strata/.minecraft`
     * @param assetsDir `assets` directory of the instance
     * @param assetIndex asset index id from the version json, e.g. `1.20`
     * @param nativeLibraryDir directory holding the LWJGL natives; blank skips the library
     *   properties instead of guessing a path
     */
    fun offlineClient(
        config: LaunchConfig,
        gameDir: String,
        assetsDir: String,
        assetIndex: String,
        nativeLibraryDir: String,
    ): LaunchDescriptor {
        val argv = buildList {
            add("--username"); add(config.account.displayName)
            add("--version"); add(config.versionId)
            add("--gameDir"); add(gameDir)
            add("--assetsDir"); add(assetsDir)
            add("--assetIndex"); add(assetIndex)
            add("--uuid"); add(offlineUuid(config.account))
            add("--accessToken"); add(OFFLINE_ACCESS_TOKEN)
            add("--userType"); add(USER_TYPE_LEGACY)
            add("--versionType"); add(VERSION_TYPE_RELEASE)
        }

        val properties = LinkedHashMap<String, String>()
        if (nativeLibraryDir.isNotBlank()) {
            properties["java.library.path"] = nativeLibraryDir
            properties["org.lwjgl.librarypath"] = nativeLibraryDir
            properties["org.lwjgl.opengl.libname"] = "libGL.so"
        }

        return LaunchDescriptor(
            mainClass = MAIN_CLASS,
            argv = argv,
            properties = properties,
        )
    }

    /** Microsoft sessions will carry the real profile id; offline sessions use a placeholder. */
    private fun offlineUuid(account: AccountRef): String = when (account) {
        is AccountRef.Microsoft -> account.profileId.ifBlank { OFFLINE_UUID }
        is AccountRef.Offline -> OFFLINE_UUID
    }
}
