// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

/** Pure-JVM logging hook injected by Android (`android.util.Log`) or Desktop hosts. */
object DomainLog {
    @Volatile
    var handler: (level: String, tag: String, message: String, error: Throwable?) -> Unit = { _, _, _, _ -> }

    fun w(tag: String, message: String, error: Throwable? = null) = handler("W", tag, message, error)
    fun i(tag: String, message: String) = handler("I", tag, message, null)
    fun e(tag: String, message: String, error: Throwable? = null) = handler("E", tag, message, error)
}
