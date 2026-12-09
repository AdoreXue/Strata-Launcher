package com.strata.launcher.core.settings

import android.content.Context
import com.strata.launcher.core.model.LaunchConfig
import com.strata.launcher.core.model.RendererPath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Immutable snapshot of the launcher settings, consumed when a launch is requested. */
data class LauncherSettingsSnapshot(
    val javaMajorVersion: Int = LaunchConfig.DEFAULT_JAVA_MAJOR,
    val memoryMegabytes: Int = LaunchConfig.DEFAULT_MEMORY_MB,
    val rendererPath: RendererPath = RendererPath.PATH_A,
    val overlayEnabled: Boolean = false,
    /** Writes a launch trace file for every attempt; on by default so a failed launch is explainable. */
    val launchTraceEnabled: Boolean = true,
)

interface LauncherSettings {
    val state: StateFlow<LauncherSettingsSnapshot>

    fun setJavaMajorVersion(majorVersion: Int)

    fun setMemoryMegabytes(megabytes: Int)

    fun setRendererPath(path: RendererPath)

    fun setOverlayEnabled(enabled: Boolean)

    fun setLaunchTraceEnabled(enabled: Boolean)
}

class SharedPreferencesLauncherSettings(context: Context) : LauncherSettings {

    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    override val state: StateFlow<LauncherSettingsSnapshot> = _state.asStateFlow()

    override fun setJavaMajorVersion(majorVersion: Int) {
        prefs.edit().putInt(KEY_JAVA, majorVersion).apply()
        _state.value = _state.value.copy(javaMajorVersion = majorVersion)
    }

    override fun setMemoryMegabytes(megabytes: Int) {
        val clamped = megabytes.coerceIn(LaunchConfig.MIN_MEMORY_MB, LaunchConfig.MAX_MEMORY_MB)
        prefs.edit().putInt(KEY_MEMORY, clamped).apply()
        _state.value = _state.value.copy(memoryMegabytes = clamped)
    }

    override fun setRendererPath(path: RendererPath) {
        prefs.edit().putString(KEY_RENDERER, path.id).apply()
        _state.value = _state.value.copy(rendererPath = path)
    }

    override fun setOverlayEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_OVERLAY, enabled).apply()
        _state.value = _state.value.copy(overlayEnabled = enabled)
    }

    override fun setLaunchTraceEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TRACE, enabled).apply()
        _state.value = _state.value.copy(launchTraceEnabled = enabled)
    }

    private fun read(): LauncherSettingsSnapshot = LauncherSettingsSnapshot(
        javaMajorVersion = prefs.getInt(KEY_JAVA, LaunchConfig.DEFAULT_JAVA_MAJOR),
        memoryMegabytes = prefs.getInt(KEY_MEMORY, LaunchConfig.DEFAULT_MEMORY_MB),
        rendererPath = RendererPath.fromId(prefs.getString(KEY_RENDERER, null)),
        overlayEnabled = prefs.getBoolean(KEY_OVERLAY, false),
        launchTraceEnabled = prefs.getBoolean(KEY_TRACE, true),
    )

    private companion object {
        const val PREF_NAME = "strata_launcher_settings"
        const val KEY_JAVA = "java_major_version"
        const val KEY_MEMORY = "memory_megabytes"
        const val KEY_RENDERER = "renderer_path"
        const val KEY_OVERLAY = "overlay_enabled"
        const val KEY_TRACE = "launch_trace_enabled"
    }
}
