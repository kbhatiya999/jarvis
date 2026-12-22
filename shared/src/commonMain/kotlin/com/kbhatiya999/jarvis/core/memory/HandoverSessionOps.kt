package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.domain.HandoverTopic

/**
 * 121/1.1 Wires [GeminiHandoverSession] onto [Memory] using the existing [FreeTierKit.llm] Gemini path,
 * the read-only local search (`privateAllowed = false`), the Payment mode guard, and the existing
 * capture-to-inbox writer (preserving the inbox wall).
 */
fun Memory.createHandoverSession(): GeminiHandoverSession = GeminiHandoverSession(
    llm = freeTiers.llm,
    now = { jarvis.platform.nowMillis() },
    paymentMode = { settings.paymentMode },
    searchMemory = { query -> searchText(query, privateAllowed = false) },
    captureToInbox = { text -> capture(text, Source.TEXT, idWhenQueued = true) },
)

/**
 * Builds a [HandoverTopic] from the current queued items, leaving private/secret-shaped lines filtered
 * by [GeminiHandoverSession.filterForHandover] when the session opens.
 */
fun Memory.buildHandoverSessionTopic(): HandoverTopic {
    val waiting = settings.waiting()
    val backlog = backlog()
    val title = when {
        waiting.isNotEmpty() -> "${waiting.size} queued item${if (waiting.size == 1) "" else "s"}"
        backlog.any -> backlog.title(jarvis.agent.clock.now()).removePrefix("Waiting for Gemini: ")
        else -> "Hand-over conversation"
    }
    val context = if (waiting.isNotEmpty()) {
        waiting.mapIndexed { idx, item ->
            "${idx + 1}. ${item.text}" + if (item.why.isNotBlank()) " (${item.why})" else ""
        }.joinToString("\n")
    } else {
        backlog.title(jarvis.agent.clock.now())
    }
    return HandoverTopic(
        id = "queue-${jarvis.platform.nowMillis()}",
        title = title,
        context = context,
    )
}
