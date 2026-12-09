package com.strata.launcher.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.slider.Slider
import com.strata.launcher.R
import com.strata.launcher.StrataApplication
import com.strata.launcher.core.model.RendererPath
import com.strata.launcher.core.settings.LauncherSettingsSnapshot
import com.strata.launcher.databinding.FragmentSettingsBinding
import com.strata.launcher.di.AppContainer
import com.strata.launcher.ui.common.LaunchLogSharer
import com.strata.launcher.ui.common.toast
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Landscape two-column settings: category rail on the left, the selected group of Material cards on
 * the right. Built by hand instead of PreferenceFragmentCompat, whose single-column layout fights
 * the landscape requirement.
 */
class SettingsFragment : Fragment() {

    private var viewBinding: FragmentSettingsBinding? = null
    private val binding get() = requireNotNull(viewBinding)

    private val appContainer: AppContainer by lazy {
        (requireActivity().application as StrataApplication).container
    }

    private val viewModel: SettingsViewModel by activityViewModels {
        SettingsViewModel.factory(appContainer.settings)
    }

    private val categoryAdapter = SettingsCategoryAdapter(::selectCategory)

    private var selectedCategory: SettingsCategory = SettingsCategory.JAVA
    private var suppressCallbacks = false

    /** Only used below API 30; newer versions go through the "all files access" system screen. */
    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val target = viewBinding ?: return@registerForActivityResult
        updateStorageState(target)
        if (!StorageAccess.isGranted(requireContext())) {
            requireContext().toast(getString(R.string.settings_storage_grant_denied))
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        viewBinding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.categoryList.layoutManager = LinearLayoutManager(requireContext())
        binding.categoryList.adapter = categoryAdapter
        renderCategories(selectedCategory)
        applyCategoryVisibility()

        bindControls()
        updateStorageState(binding)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.state.collect { snapshot -> render(snapshot) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The user may have returned from the overlay or storage permission screens.
        viewBinding?.let { target ->
            updateOverlayPermissionState(target)
            updateStorageState(target)
        }
    }

    override fun onDestroyView() {
        binding.categoryList.adapter = null
        viewBinding = null
        super.onDestroyView()
    }

    private fun bindControls() {
        binding.javaToggleGroup.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (suppressCallbacks || !isChecked) return@addOnButtonCheckedListener
            when (checkedId) {
                R.id.java_8 -> viewModel.setJavaMajorVersion(8)
                R.id.java_17 -> viewModel.setJavaMajorVersion(17)
                R.id.java_21 -> viewModel.setJavaMajorVersion(21)
            }
        }

        binding.memorySlider.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            binding.memoryValue.text = getString(R.string.settings_memory_value, value.roundToInt())
        }
        binding.memorySlider.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit

            override fun onStopTrackingTouch(slider: Slider) {
                viewModel.setMemoryMegabytes(slider.value.roundToInt())
            }
        })

        binding.rendererGroup.setOnCheckedChangeListener { _, checkedId ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            viewModel.setRendererPath(
                if (checkedId == R.id.renderer_path_b) RendererPath.PATH_B else RendererPath.PATH_A,
            )
        }

        binding.overlaySwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            viewModel.setOverlayEnabled(isChecked)
            if (isChecked && !canDrawOverlays()) requestOverlayPermission()
        }

        binding.overlayGrant.setOnClickListener { requestOverlayPermission() }

        binding.storageGrant.setOnClickListener { requestStorageAccess() }

        binding.traceSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (suppressCallbacks) return@setOnCheckedChangeListener
            viewModel.setLaunchTraceEnabled(isChecked)
        }

        binding.exportLog.setOnClickListener { shareLatestLog() }
    }

    private fun render(snapshot: LauncherSettingsSnapshot) {
        suppressCallbacks = true

        val javaButton = when (snapshot.javaMajorVersion) {
            8 -> R.id.java_8
            21 -> R.id.java_21
            else -> R.id.java_17
        }
        binding.javaToggleGroup.check(javaButton)

        val snappedMemory = snapToStep(snapshot.memoryMegabytes)
        binding.memorySlider.value = snappedMemory
        binding.memoryValue.text = getString(R.string.settings_memory_value, snappedMemory.roundToInt())

        binding.rendererGroup.check(
            if (snapshot.rendererPath == RendererPath.PATH_B) R.id.renderer_path_b else R.id.renderer_path_a,
        )
        binding.overlaySwitch.isChecked = snapshot.overlayEnabled
        binding.traceSwitch.isChecked = snapshot.launchTraceEnabled

        suppressCallbacks = false
        updateOverlayPermissionState(binding)
        updateStorageState(binding)
    }

    /** The slider only accepts values aligned to its step, so stored values are snapped first. */
    private fun snapToStep(megabytes: Int): Float {
        val snapped = (megabytes.toFloat() / MEMORY_STEP_MB).roundToInt() * MEMORY_STEP_MB
        return snapped.coerceIn(MEMORY_MIN_MB, MEMORY_MAX_MB)
    }

    private fun selectCategory(category: SettingsCategory) {
        if (selectedCategory == category) return
        selectedCategory = category
        renderCategories(category)
        applyCategoryVisibility()
    }

    private fun renderCategories(selected: SettingsCategory) {
        categoryAdapter.submitList(
            SettingsCategory.entries.map { SettingsCategoryRow(it, it == selected) },
        )
    }

    private fun applyCategoryVisibility() {
        binding.cardJava.isVisible = selectedCategory == SettingsCategory.JAVA
        binding.cardMemory.isVisible = selectedCategory == SettingsCategory.MEMORY
        binding.cardRenderer.isVisible = selectedCategory == SettingsCategory.RENDERER
        binding.cardOverlay.isVisible = selectedCategory == SettingsCategory.OVERLAY
        binding.cardStorage.isVisible = selectedCategory == SettingsCategory.STORAGE
    }

    private fun updateOverlayPermissionState(target: FragmentSettingsBinding) {
        val granted = canDrawOverlays()
        target.overlayGrant.isEnabled = !granted
        target.overlayGrant.text = getString(
            if (granted) R.string.settings_overlay_granted else R.string.settings_overlay_grant,
        )
    }

    private fun updateStorageState(target: FragmentSettingsBinding) {
        val granted = StorageAccess.isGranted(requireContext())
        target.storageStatus.text = getString(
            if (granted) R.string.settings_storage_status_granted else R.string.settings_storage_status_missing,
        )
        target.storagePath.text = appContainer.gameDirectory.root.absolutePath
        target.storageGrant.isEnabled = !granted
    }

    private fun requestStorageAccess() {
        val context = context ?: return
        if (StorageAccess.isGranted(context)) return
        if (!StorageAccess.usesAllFilesAccess()) {
            storagePermissionLauncher.launch(StorageAccess.legacyPermissions())
            return
        }
        if (!StorageAccess.openAllFilesAccessSettings(context)) {
            context.toast(getString(R.string.settings_storage_grant_missing))
        }
    }

    /** "Export log" hands the newest trace to the share sheet; nothing leaves the device by itself. */
    private fun shareLatestLog() {
        val context = requireContext()
        val trace = appContainer.launchTrace
        if (!LaunchLogSharer.hasLogs(trace)) {
            context.toast(getString(R.string.settings_trace_export_empty))
            return
        }
        if (!LaunchLogSharer.share(context, trace)) {
            val name = LaunchLogSharer.latestFile(trace)?.name.orEmpty()
            context.toast(getString(R.string.settings_trace_export_failed, name))
        }
    }

    private fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(requireContext())

    private fun requestOverlayPermission() {
        val context = context ?: return
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + context.packageName),
        )
        if (runCatching { startActivity(intent) }.isFailure) {
            context.toast(getString(R.string.settings_overlay_grant_missing))
        }
    }

    private companion object {
        const val MEMORY_STEP_MB = 512f
        const val MEMORY_MIN_MB = 512f
        const val MEMORY_MAX_MB = 8192f
    }
}
