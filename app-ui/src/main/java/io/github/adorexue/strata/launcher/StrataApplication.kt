package io.github.adorexue.strata.launcher

import android.app.Application
import com.google.android.material.color.DynamicColors
import io.github.adorexue.strata.launcher.di.AppContainer

class StrataApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Material You on Android 12+; the fixed brand palette stays the fallback.
        DynamicColors.applyToActivitiesIfAvailable(this)
        container = AppContainer(this)
    }
}
