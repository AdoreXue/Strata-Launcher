package io.github.adorexue.strata.launcher.ui.launch

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.SurfaceHolder
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import io.github.adorexue.strata.launcher.R
import io.github.adorexue.strata.launcher.StrataApplication
import io.github.adorexue.strata.launcher.core.model.LaunchStage
import io.github.adorexue.strata.launcher.core.model.LaunchState
import io.github.adorexue.strata.launcher.databinding.ActivityLaunchProgressBinding
import io.github.adorexue.strata.launcher.di.AppContainer
import kotlinx.coroutines.launch

/**
 * Full screen landscape launch surface.
 *
 * It owns the Surface that is handed to the Strata runtime and nothing else: progress is driven by
 * low frequency state updates, no animation runs here, and once the session is running the whole
 * task retreats to the background so no View is refreshed while the game owns the screen.
 */
class LaunchProgressActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLaunchProgressBinding

    private val appContainer: AppContainer by lazy {
        (application as StrataApplication).container
    }

    private val viewModel: LaunchProgressViewModel by viewModels {
        LaunchProgressViewModel.factory(appContainer.runtime)
    }

    private var hasRetreated = false

    private val surfaceCallback = object : SurfaceHolder.Callback {
        override fun surfaceCreated(holder: SurfaceHolder) {
            viewModel.onSurfaceAvailable(holder.surface)
        }

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

        override fun surfaceDestroyed(holder: SurfaceHolder) {
            viewModel.onSurfaceLost()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLaunchProgressBinding.inflate(layoutInflater)
        setContentView(binding.root)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, binding.root).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }

        binding.launchVersion.text = intent.getStringExtra(EXTRA_VERSION_NAME).orEmpty()
        binding.launchCancel.setOnClickListener { viewModel.requestStop() }
        binding.resultBack.setOnClickListener {
            viewModel.reset()
            finish()
        }
        binding.gameSurface.holder.addCallback(surfaceCallback)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!viewModel.state.value.isActive) viewModel.reset()
                finish()
            }
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { state -> render(state) }
            }
        }
    }

    override fun onDestroy() {
        binding.gameSurface.holder.removeCallback(surfaceCallback)
        super.onDestroy()
    }

    private fun render(state: LaunchState) {
        if (hasRetreated) return

        when (state) {
            LaunchState.Idle -> showProgress(0, getString(R.string.launch_awaiting_surface))
            is LaunchState.Preparing -> showProgress(state.progressPercent, stageLabel(state.stage))
            LaunchState.AwaitingSurface -> showProgress(null, getString(R.string.launch_awaiting_surface))
            is LaunchState.Running -> retreatForRunningSession()
            is LaunchState.Exited -> showResult(getString(R.string.launch_exited, state.exitCode))
            is LaunchState.Failed -> showResult(state.message)
        }
    }

    private fun showProgress(percent: Int?, status: String) {
        binding.resultPanel.isVisible = false
        binding.progressPanel.isVisible = true
        binding.launchStatus.text = status
        if (percent == null) {
            binding.launchProgress.isIndeterminate = true
        } else {
            binding.launchProgress.isIndeterminate = false
            binding.launchProgress.setProgressCompat(percent, true)
        }
    }

    private fun showResult(message: String) {
        binding.progressPanel.isVisible = false
        binding.resultPanel.isVisible = true
        binding.resultMessage.text = message
    }

    /**
     * The game owns the screen now. With a floating overlay the launcher task can leave the
     * foreground entirely; otherwise this activity keeps the Surface and refreshes nothing.
     */
    private fun retreatForRunningSession() {
        val overlayReady = appContainer.settings.state.value.overlayEnabled && Settings.canDrawOverlays(this)
        if (!overlayReady) {
            binding.progressPanel.isVisible = false
            return
        }
        hasRetreated = true
        moveTaskToBack(true)
    }

    private fun stageLabel(stage: LaunchStage): String = getString(
        when (stage) {
            LaunchStage.VERIFY_FILES -> R.string.launch_stage_verify_files
            LaunchStage.RESOLVE_LIBRARIES -> R.string.launch_stage_resolve_libraries
            LaunchStage.PREPARE_JRE -> R.string.launch_stage_prepare_jre
            LaunchStage.START_JVM -> R.string.launch_stage_start_jvm
        },
    )

    companion object {
        private const val EXTRA_VERSION_NAME = "extra_version_name"

        fun intent(context: Context, versionName: String): Intent =
            Intent(context, LaunchProgressActivity::class.java).putExtra(EXTRA_VERSION_NAME, versionName)
    }
}
