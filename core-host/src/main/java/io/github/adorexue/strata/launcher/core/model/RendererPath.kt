package io.github.adorexue.strata.launcher.core.model

/**
 * Rendering path exposed by the Strata runtime. Path A and path B are the two GL paths the
 * backend owns; the launcher only records which one the user picked.
 */
enum class RendererPath(val id: String) {
    PATH_A("a"),
    PATH_B("b");

    companion object {
        fun fromId(id: String?): RendererPath = entries.firstOrNull { it.id == id } ?: PATH_A
    }
}
