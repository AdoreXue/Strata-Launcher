package io.github.adorexue.strata.launcher.ui.accounts

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.adorexue.strata.launcher.R
import io.github.adorexue.strata.launcher.StrataApplication
import io.github.adorexue.strata.launcher.core.model.AccountRef
import io.github.adorexue.strata.launcher.databinding.FragmentAccountsBinding
import io.github.adorexue.strata.launcher.di.AppContainer
import io.github.adorexue.strata.launcher.ui.common.toast
import kotlinx.coroutines.launch

/**
 * Landscape split accounts screen: current identity on the left, sign-in actions on the right.
 * The Microsoft flow is a placeholder until the Strata runtime owns the token exchange.
 */
class AccountsFragment : Fragment() {

    private var viewBinding: FragmentAccountsBinding? = null
    private val binding get() = requireNotNull(viewBinding)

    private val appContainer: AppContainer by lazy {
        (requireActivity().application as StrataApplication).container
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        viewBinding = FragmentAccountsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.signInMicrosoft.setOnClickListener {
            if (!appContainer.accountStore.requestMicrosoftSignIn()) {
                requireContext().toast(getString(R.string.accounts_microsoft_pending))
            }
        }
        binding.signInOffline.setOnClickListener { showOfflineDialog() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                appContainer.accountStore.state.collect { account -> render(account) }
            }
        }
    }

    override fun onDestroyView() {
        viewBinding = null
        super.onDestroyView()
    }

    private fun render(account: AccountRef) {
        binding.accountName.text = account.displayName
        binding.accountType.text = when (account) {
            is AccountRef.Offline -> getString(R.string.accounts_type_offline)
            is AccountRef.Microsoft -> getString(R.string.accounts_type_microsoft)
        }
    }

    private fun showOfflineDialog() {
        val padding = resources.getDimensionPixelSize(R.dimen.space_l)
        val input = EditText(requireContext()).apply {
            hint = getString(R.string.accounts_offline_name_hint)
            setSingleLine(true)
        }
        val wrapper = FrameLayout(requireContext()).apply {
            setPadding(padding, 0, padding, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.accounts_offline_title)
            .setView(wrapper)
            .setPositiveButton(R.string.accounts_offline_confirm) { _, _ ->
                appContainer.accountStore.signInOffline(input.text.toString())
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
