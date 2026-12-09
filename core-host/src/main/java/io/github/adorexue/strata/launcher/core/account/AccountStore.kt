package io.github.adorexue.strata.launcher.core.account

import io.github.adorexue.strata.launcher.core.model.AccountRef
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Holds the currently selected account. Only an offline identity exists for now.
 *
 * TODO(strata): implement the Microsoft device-code flow and hand the token to the Strata runtime
 * instead of keeping any credential in the launcher process.
 */
class AccountStore {

    private val _state = MutableStateFlow<AccountRef>(AccountRef.Offline(DEFAULT_OFFLINE_NAME))
    val state: StateFlow<AccountRef> = _state.asStateFlow()

    fun signInOffline(username: String) {
        val name = username.trim().ifBlank { DEFAULT_OFFLINE_NAME }
        _state.value = AccountRef.Offline(name)
    }

    /** Returns false until Microsoft authentication is implemented. */
    fun requestMicrosoftSignIn(): Boolean = false

    private companion object {
        const val DEFAULT_OFFLINE_NAME = "Player"
    }
}
