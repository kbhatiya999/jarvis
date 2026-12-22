package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HandoverTopic
import dev.freellm.FreeLlm

/**
 * 131/1.1 Wires [GeminiHandoverSession] and builds a [HandoverTopic] from queued items.
 * Extracted from `HandoverSessionOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class HandoverSessionUseCase(
    private val llm: () -> FreeLlm,
    private val now: () -> Long,
    private val clockNow: () -> Long,
    private val paymentMode: () -> Boolean,
    private val searchMemory: (String) -> String,
    private val captureToInbox: suspend (String) -> String?,
    private val waiting: () -> List<TrayItem>,
    private val backlog: () -> GeminiBacklog.Backlog,
) {
    /**
     * 121/1.1 Wires [GeminiHandoverSession] onto the existing [FreeTierKit.llm] Gemini path,
     * the read-only local search (`privateAllowed = false`), the Payment mode guard, and the existing
     * capture-to-inbox writer (preserving the inbox wall).
     */
    fun createHandoverSession(): GeminiHandoverSession = GeminiHandoverSession(
        llm = llm(),
        now = now,
        paymentMode = paymentMode,
        searchMemory = searchMemory,
        captureToInbox = captureToInbox,
    )

    /**
     * Builds a [HandoverTopic] from the current queued items, leaving private/secret-shaped lines filtered
     * by [GeminiHandoverSession.filterForHandover] when the session opens.
     */
    fun buildHandoverSessionTopic(): HandoverTopic {
        val list = waiting()
        val bl = backlog()
        val title = when {
            list.isNotEmpty() -> "${list.size} queued item${if (list.size == 1) "" else "s"}"
            bl.any -> bl.title(clockNow()).removePrefix("Waiting for Gemini: ")
            else -> "Hand-over conversation"
        }
        val context = if (list.isNotEmpty()) {
            list.mapIndexed { idx, item ->
                "${idx + 1}. ${item.text}" + if (item.why.isNotBlank()) " (${item.why})" else ""
            }.joinToString("\n")
        } else {
            bl.title(clockNow())
        }
        return HandoverTopic(
            id = "queue-${now()}",
            title = title,
            context = context,
        )
    }
}

/** Public top-level forwarders kept so `app/` imports (`HandoverPane.kt`) stay unchanged. */
fun Memory.createHandoverSession(): GeminiHandoverSession = handoverSessionUseCase.createHandoverSession()

fun Memory.buildHandoverSessionTopic(): HandoverTopic = handoverSessionUseCase.buildHandoverSessionTopic()
