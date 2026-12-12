package com.kbhatiya999.jarvis.core.presenter

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A line a surface shows once (a result, a refusal). [revision] grows with every notice, so the same words twice still show twice (replaces the `note`/`tick` counters of the old screens). */
data class Notice(val text: String, val revision: Int)

/**
 * 76/3.1 One screen's logic with no UI in it: an immutable [S] (`XState`) the shell renders and a sealed [I] (`XIntent`) the shell sends.
 * Pure Kotlin: no Android, no Compose, no Memory; data comes in through [CoachReads] and goes out through [CoachActions].
 */
abstract class Presenter<S, I>(initial: S) {
    private val flow = MutableStateFlow(initial)
    val state: StateFlow<S> = flow.asStateFlow()
    protected val current: S get() = flow.value
    protected fun set(next: S) { flow.value = next }
    abstract fun onIntent(intent: I)

    private var notices = 0
    protected fun notice(text: String): Notice = Notice(text, ++notices)
}
