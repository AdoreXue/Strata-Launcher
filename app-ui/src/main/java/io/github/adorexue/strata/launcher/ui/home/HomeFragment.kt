package io.github.adorexue.strata.launcher.ui.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import io.github.adorexue.strata.launcher.R
import io.github.adorexue.strata.launcher.StrataApplication
import io.github.adorexue.strata.launcher.core.model.GameVersion
import io.github.adorexue.strata.launcher.core.model.LaunchConfig
import io.github.adorexue.strata.launcher.databinding.FragmentHomeBinding
import io.github.adorexue.strata.launcher.di.AppContainer
import io.github.adorexue.strata.launcher.ui.common.lastPlayedText
import io.github.adorexue.strata.launcher.ui.common.loaderLabel
import io.github.adorexue.strata.launcher.ui.common.toast
import io.github.adorexue.strata.launcher.ui.launch.LaunchProgressActivity
import kotlinx.coroutines.launch

/**
 * Landscape split home: 40% instance list on the left, 60% detail panel on the right.
 */
class HomeFragment : Fragment() {

    private var viewBinding: FragmentHomeBinding? = null
    private val binding get() = requireNotNull(viewBinding)

    private val appContainer: AppContainer by lazy {
        (requireActivity().application as StrataApplication).container
    }

    private val viewModel: HomeViewModel by activityViewModels {
        HomeViewModel.factory(appContainer.versions)
    }

    private val versionAdapter = VersionAdapter(
        onSelected = { version -> viewModel.select(version.id) },
        onLaunch = { version ->
            viewModel.select(version.id)
            launch(version)
        },
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        viewBinding = FragmentHomeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.versionList.layoutManager = LinearLayoutManager(requireContext())
        binding.versionList.adapter = versionAdapter

        binding.launchButton.setOnClickListener {
            viewModel.uiState.value.selected?.let(::launch)
        }
        binding.manageButton.setOnClickListener {
            requireContext().toast(getString(R.string.home_toast_manage))
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Rescan on every return to the screen: the download side may have added an instance.
        viewModel.refresh()
    }

    override fun onDestroyView() {
        binding.versionList.adapter = null
        viewBinding = null
        super.onDestroyView()
    }

    private fun render(state: HomeUiState) {
        binding.versionCount.text = getString(R.string.home_versions_count, state.rows.size)
        versionAdapter.submitList(state.rows)

        val selected = state.selected
        binding.detailEmpty.isVisible = selected == null
        binding.detailContent.isVisible = selected != null
        if (selected == null) return

        val context = requireContext()
        binding.detailName.text = selected.displayName
        binding.detailLoaderTag.text = context.loaderLabel(selected.loader)
        binding.detailStateTag.text = getString(
            if (selected.isInstalled) R.string.value_installed else R.string.value_not_installed,
        )
        binding.detailMinecraftVersion.text = selected.minecraftVersion
        binding.detailLastPlayed.text = context.lastPlayedText(selected.lastPlayedAtMillis)
        binding.detailModCount.text = getString(R.string.value_mods, selected.modCount)
    }

    private fun launch(version: GameVersion) {
        val container = appContainer
        val settings = container.settings.state.value
        val config = LaunchConfig(
            versionId = version.id,
            minecraftVersion = version.minecraftVersion,
            javaMajorVersion = settings.javaMajorVersion,
            memoryMegabytes = settings.memoryMegabytes,
            rendererPath = settings.rendererPath,
            account = container.accountStore.state.value,
        )
        container.runtime.launch(config)
        startActivity(LaunchProgressActivity.intent(requireContext(), version.displayName))
    }
}
