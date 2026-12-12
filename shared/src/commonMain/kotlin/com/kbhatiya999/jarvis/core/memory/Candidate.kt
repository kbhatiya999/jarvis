package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.Hit
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ModelRef
import dev.freellm.ToolCall
import dev.freellm.ToolDef

/** One thing the user may mean: an id the phone can write to, what it is, what it is called, and when (a planned time or a due time). */
data class Candidate(
    val id: String,
    val kind: String,
    val title: String,
    val whenMs: Long?,
    val visibility: String = "normal",
    val dueMs: Long? = null,
    val dueKind: String? = null,
    val nudgeMs: Long? = null,
    val code: String? = null,
    val altCodes: List<String> = emptyList(),
)
