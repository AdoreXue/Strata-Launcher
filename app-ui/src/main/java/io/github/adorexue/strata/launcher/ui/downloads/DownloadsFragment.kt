package io.github.adorexue.strata.launcher.ui.downloads

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import io.github.adorexue.strata.launcher.R
import io.github.adorexue.strata.launcher.databinding.FragmentDownloadsBinding
import io.github.adorexue.strata.launcher.ui.common.toast

/**
 * Landscape two-panel downloads entry point. Both panels are placeholders: the download pipeline
 * lives in the Strata runtime and is not part of this milestone.
 */
class DownloadsFragment : Fragment() {

    private var viewBinding: FragmentDownloadsBinding? = null
    private val binding get() = requireNotNull(viewBinding)

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        viewBinding = FragmentDownloadsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val pending = getString(R.string.downloads_pending)
        binding.cardVersions.setOnClickListener { requireContext().toast(pending) }
        binding.cardContent.setOnClickListener { requireContext().toast(pending) }
    }

    override fun onDestroyView() {
        viewBinding = null
        super.onDestroyView()
    }
}
