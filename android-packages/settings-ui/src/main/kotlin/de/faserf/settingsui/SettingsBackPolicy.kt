// SPDX-License-Identifier: MIT
package de.faserf.settingsui

/**
 * Pure-JVM helpers governing settings navigation back priority, parent-frame peek
 * resolution, and directional push/pop transition direction across all 3 settings shells.
 */
enum class SettingsBackAction {
    CLEAR_SEARCH,
    POP_FRAME,
    DELEGATE_EXIT,
}

object SettingsBackPolicy {
    fun resolveAction(searchQuery: String, stackDepth: Int): SettingsBackAction = when {
        searchQuery.isNotBlank() -> SettingsBackAction.CLEAR_SEARCH
        stackDepth > 0 -> SettingsBackAction.POP_FRAME
        else -> SettingsBackAction.DELEGATE_EXIT
    }

    fun parentFrameFor(schema: SettingsSchema, stack: SettingsNavigationStack): SettingsNavFrame? {
        if (stack.frames.size <= 1) return null
        return stack.pop().first.resolveCurrent(schema)
    }

    /** Returns `true` for forward push, `false` for backward pop. */
    fun isForwardTransition(previousDepth: Int, nextDepth: Int): Boolean = nextDepth >= previousDepth
}
