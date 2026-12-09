package io.github.adorexue.strata.launcher

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import io.github.adorexue.strata.launcher.databinding.ActivityMainBinding
import io.github.adorexue.strata.launcher.navigation.LauncherDestination
import io.github.adorexue.strata.launcher.ui.accounts.AccountsFragment
import io.github.adorexue.strata.launcher.ui.downloads.DownloadsFragment
import io.github.adorexue.strata.launcher.ui.home.HomeFragment
import io.github.adorexue.strata.launcher.ui.settings.SettingsFragment

/**
 * The only launcher activity. Locked to landscape by the manifest; it hosts a NavigationRail plus
 * one content fragment and owns nothing but navigation and window insets.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var currentDestination: LauncherDestination = LauncherDestination.HOME

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        applyWindowInsets()

        binding.navigationRail.setOnItemSelectedListener { menuItem ->
            navigate(LauncherDestination.fromMenuId(menuItem.itemId))
            true
        }

        val destination = LauncherDestination.fromKey(savedInstanceState?.getString(KEY_DESTINATION))
        navigate(destination)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(KEY_DESTINATION, currentDestination.key)
        super.onSaveInstanceState(outState)
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun navigate(destination: LauncherDestination) {
        if (currentDestination == destination && supportFragmentManager.findFragmentById(R.id.fragment_container) != null) {
            return
        }
        currentDestination = destination
        if (binding.navigationRail.selectedItemId != destination.menuId) {
            binding.navigationRail.selectedItemId = destination.menuId
        }
        supportFragmentManager.commit {
            setReorderingAllowed(true)
            replace(R.id.fragment_container, createFragment(destination), destination.tag)
        }
    }

    private fun createFragment(destination: LauncherDestination): Fragment = when (destination) {
        LauncherDestination.HOME -> HomeFragment()
        LauncherDestination.ACCOUNTS -> AccountsFragment()
        LauncherDestination.DOWNLOADS -> DownloadsFragment()
        LauncherDestination.SETTINGS -> SettingsFragment()
    }

    private companion object {
        const val KEY_DESTINATION = "destination"
    }
}
