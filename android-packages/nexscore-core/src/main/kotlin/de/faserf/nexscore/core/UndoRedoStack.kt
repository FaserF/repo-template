// SPDX-License-Identifier: MIT
package de.faserf.nexscore.core

/**
 * Immutable undo/redo history stack storing snapshots of state [T].
 */
class UndoRedoStack<T> private constructor(
    private val undoStack: List<T>,
    val current: T,
    private val redoStack: List<T>,
    val maxHistory: Int,
) {
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoCount: Int get() = undoStack.size
    val redoCount: Int get() = redoStack.size

    fun push(next: T): UndoRedoStack<T> {
        val appended = undoStack + current
        val trimmed = if (maxHistory > 0 && appended.size > maxHistory) {
            appended.drop(appended.size - maxHistory)
        } else {
            appended
        }
        return UndoRedoStack(
            undoStack = trimmed,
            current = next,
            redoStack = emptyList(),
            maxHistory = maxHistory,
        )
    }

    fun undo(): UndoRedoStack<T> {
        if (!canUndo) return this
        val previous = undoStack.last()
        return UndoRedoStack(
            undoStack = undoStack.dropLast(1),
            current = previous,
            redoStack = redoStack + current,
            maxHistory = maxHistory,
        )
    }

    fun redo(): UndoRedoStack<T> {
        if (!canRedo) return this
        val next = redoStack.last()
        return UndoRedoStack(
            undoStack = undoStack + current,
            current = next,
            redoStack = redoStack.dropLast(1),
            maxHistory = maxHistory,
        )
    }

    fun reset(initial: T): UndoRedoStack<T> = UndoRedoStack(
        undoStack = emptyList(),
        current = initial,
        redoStack = emptyList(),
        maxHistory = maxHistory,
    )

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UndoRedoStack<*>) return false
        return current == other.current &&
            undoStack == other.undoStack &&
            redoStack == other.redoStack &&
            maxHistory == other.maxHistory
    }

    override fun hashCode(): Int {
        var result = undoStack.hashCode()
        result = 31 * result + (current?.hashCode() ?: 0)
        result = 31 * result + redoStack.hashCode()
        result = 31 * result + maxHistory
        return result
    }

    override fun toString(): String =
        "UndoRedoStack(current=$current, undoCount=$undoCount, redoCount=$redoCount)"

    companion object {
        const val DEFAULT_MAX_HISTORY = 50

        fun <T> of(initial: T, maxHistory: Int = DEFAULT_MAX_HISTORY): UndoRedoStack<T> =
            UndoRedoStack(
                undoStack = emptyList(),
                current = initial,
                redoStack = emptyList(),
                maxHistory = maxHistory,
            )
    }
}
