package com.kbhatiya999.jarvis.core

/**
 * 22/6.2, tests only: the whole chat as the tests read it (every line of every thread, oldest first) and the few writes they make to "the current chat". Production code has no such view:
 * `ChatsGuardTest` fails for any reader of every line outside [Chats].
 */
val Jarvis.conversation: TestConversation get() = TestConversation(chats)

class TestConversation(private val chats: Chats) {
    class Lines(private val chats: Chats) { val value: List<Message> get() = chats.allLines() }

    val messages get() = Lines(chats)
    fun clear() = chats.clearAll()
    fun add(role: String, text: String): Long = chats.add(chats.current(), role, text)
    fun addRoute(text: String) { chats.note(Message.ROUTE, text) }
    fun addHandOff(text: String) { chats.note(Message.HANDOFF, text) }
    fun addDecision(text: String) { chats.note(Message.DECISION, text) }
    fun createWriter() = chats.Writer(chats.current())
    fun undigested(): List<Message> = chats.undigestedThreads().flatMap { it.second }
    fun markDigested(uids: Set<String>) { for ((t, lines) in chats.undigestedThreads()) chats.markDigested(t.id, lines.filter { it.uid in uids }.map { it.uid }.toSet()) }
    fun memoryText(): String = chats.voiceContext()
}
