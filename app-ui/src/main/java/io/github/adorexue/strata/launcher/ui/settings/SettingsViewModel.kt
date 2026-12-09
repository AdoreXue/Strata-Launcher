package io.github.adorexue.strata.launcher.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.adorexue.strata.launcher.core.model.RendererPath
import io.github.adorexue.strata.launcher.core.settings.LauncherSettings
import io.github.adorexue.strata.launcher.core.settings.LauncherSettingsSnapshot
import kotlinx.coroutines.flow.StateFlow

/** Thin façade over [LauncherSettings] so the fragment never touches storage. */
class SettingsViewModel(private val settings: LauncherSettings) : ViewModel() {

    val state: StateFlow<LauncherSettingsSnapshot> = settings.state

    fun setJavaMajorVersion(majorVersion: Int) = settings.setJavaMajorVersion(majorVersion)

    fun setMemoryMegabytes(megabytes: Int) = settings.setMemoryMegabytes(megabytes)

    fun setRendererPath(path: RendererPath) = settings.setRendererPath(path)

    fun setOverlayEnabled(enabled: Boolean) = settings.setOverlayEnabled(enabled)

    companion object {
        fun factory(settings: LauncherSettings): ViewModelProvider.Factory = viewModelFactory {
            initializer { SettingsViewModel(settings) }
        }
    }
}
