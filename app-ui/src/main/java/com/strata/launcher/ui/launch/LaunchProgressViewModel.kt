package com.strata.launcher.ui.launch

import android.view.Surface
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.strata.launcher.core.model.LaunchState
import com.strata.launcher.core.runtime.StrataRuntime
import kotlinx.coroutines.flow.StateFlow

/** Bridges the launch screen to the runtime; the activity only forwards lifecycle events. */
class LaunchProgressViewModel(private val runtime: StrataRuntime) : ViewModel() {

    val state: StateFlow<LaunchState> = runtime.state

    fun onSurfaceAvailable(surface: Surface) = runtime.onSurfaceCreated(surface)

    fun onSurfaceLost() = runtime.onSurfaceDestroyed()

    fun requestStop() = runtime.requestStop()

    /** Cancel the button and the back gesture: end a running session, drop one still preparing. */
    fun cancelSession() = runtime.cancelSession()

    fun reset() = runtime.reset()

    companion object {
        fun factory(runtime: StrataRuntime): ViewModelProvider.Factory = viewModelFactory {
            initializer { LaunchProgressViewModel(runtime) }
        }
    }
}
