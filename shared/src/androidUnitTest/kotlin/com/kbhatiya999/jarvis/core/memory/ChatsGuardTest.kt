package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 22/6.2: nothing outside `Chats` reads every line of every chat, and the old single `Conversation` is gone. The one exception is the phone's search (`Memory.searchHere`, 22/4.5), which reads all lines
 * through `Chats.allLines` to build its index. Everything else asks a thread (`messagesOf`, `linesOf`, `history`, `undigested`).
 */
class ChatsGuardTest {
    private val roots = listOf(java.io.File("../shared/src/commonMain"), java.io.File("../shared/src/iosMain"), AppSources.javaRoot)
    private fun sources() = roots.flatMap { r -> r.walkTopDown().filter { it.extension == "kt" }.toList() }
    private fun code(f: java.io.File) = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")

    @Test fun theOldConversationIsGone() {
        assertFalse(java.io.File("../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core/Conversation.kt").exists())
        val users = sources().filter { Regex("""\bjarvis\.conversation\b|\bConversation\(|\.conversation\.""").containsMatchIn(code(it)) }.map { it.name }
        assertEquals(emptyList(), users, "nothing reads or writes the old conversation")
    }

    @Test fun onlyTheSearchReadsEveryLine() {
        val readers = sources().filter { it.name != "Chats.kt" && Regex("""\ballLines\(""").containsMatchIn(code(it)) }.map { it.name }
        assertEquals(listOf("QueueOps.kt"), readers, "allLines is the search's alone")
        val memory = code(sources().single { it.name == "QueueOps.kt" })
        assertEquals(1, Regex("""\ballLines\(""").findAll(memory).count(), "and it is used once, in searchHere")
        assertTrue("allLines(" in memory.substringAfter("fun Memory.searchHereImpl").substringBefore("fun Memory.searchTextImpl"))
        val others = sources().filter { it.name != "Chats.kt" && ("chats.recent" in code(it) || Regex("""threads\.value\.(flatMap|map)\s*\{[^}]*linesOf""").containsMatchIn(code(it))) }.map { it.name }
        assertEquals(emptyList(), others, "no loop over every thread's lines")
    }
}
