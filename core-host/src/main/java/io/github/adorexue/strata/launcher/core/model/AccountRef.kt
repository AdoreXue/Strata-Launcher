package io.github.adorexue.strata.launcher.core.model

/** The account a launch authenticates as. Microsoft auth is a placeholder in this milestone. */
sealed interface AccountRef {
    val displayName: String

    data class Offline(override val displayName: String) : AccountRef

    data class Microsoft(
        override val displayName: String,
        val profileId: String,
    ) : AccountRef
}
