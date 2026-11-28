package com.kbhatiya999.jarvis.core

/**
 * One line of a chat. [id] is this run's number for it; [uid] is kept across restarts. [thread] is the chat it belongs to: Jarvis's own
 * ([JARVIS_THREAD]) or one friend's ([contactThread]). [digested]: memory has had what it says (it went through a request, or a conversation digest).
 */
data class Message(
    val role: String,
    val text: String,
    val time: Long,
    val id: Long = 0,
    val uid: String = "",
    val thread: String = JARVIS_THREAD,
    val digested: Boolean = false,
) {
    val fromUser get() = role == USER
    val isRelay get() = role == SENT || role == RECEIVED
    val isDecision get() = role == DECISION
    val isRoute get() = role == ROUTE
    val isHandOff get() = role == HANDOFF

    val inJarvisThread get() = thread == JARVIS_THREAD

    companion object {
        /** The chat with Jarvis itself. */
        const val JARVIS_THREAD = "jarvis"

        /** The chat with one friend's Jarvis, by their name as in Contacts. */
        fun contactThread(name: String) = "contact:" + name.trim().lowercase()

        const val USER = "user"
        const val JARVIS = "jarvis"
        /** A message this Jarvis sent to someone else's Jarvis. */
        const val SENT = "sent"
        /** A message that arrived from someone else's Jarvis. */
        const val RECEIVED = "received"
        /** What Jarvis decided on its own and why (a plan, a check, staying quiet): shown in the chat, not sent to Gemini. */
        const val DECISION = "decision"
        /** A one-line caption under a reply: which way a request went and why ("ran here on Gemini 3.8 Flash, free"). Shown, not sent to Gemini. */
        const val ROUTE = "route"
        /** A request that is better run in the Gemini app: the prompt to paste, with a button that copies it and opens Gemini. Shown, not sent to Gemini Live. */
        const val HANDOFF = "handoff"
    }
}

data class Contact(val name: String, val address: String)

/** A message from a Jarvis that isn't in your contacts yet. Accepting adds it and delivers the message. */
data class ContactRequest(val name: String, val address: String, val text: String, val time: Long)
