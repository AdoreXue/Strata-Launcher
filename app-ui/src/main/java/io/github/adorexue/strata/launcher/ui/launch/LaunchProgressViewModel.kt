package io.github.adorexue.strata.launcher.ui.launch

import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.adorexue.strata.launcher.core.model.LaunchState
import io.github.adorexue.strata.launcher.core.runtime.StrataRuntime
import kotlinx.coroutines.flow.StateFlow

/** Bridges the launch screen to the runtime; the activity only forwards lifecycle events. */
class LaunchProgressViewModel(private val runtime: StrataRuntime) : ViewModel() {

    val state: StateFlow<LaunchState> = runtime.state

    fun onSurfaceAvailable(surface: Surface) = runtime.onSurfaceCreated(surface)

    fun onSurfaceLost() = runtime.onSurfaceDestroyed()

    fun requestStop() = runtime.requestStop()

    fun reset() = runtime.reset()

    companion object {
        fun factory(runtime: StrataRuntime): ViewModelProvider.Factory = viewModelFactory {
            initializer { LaunchProgressViewModel(runtime) }
        }
    }
}
