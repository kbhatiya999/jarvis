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
    /** 22/2.1: the id of the [ChatThread] this line is in (empty for a line not stored yet). [thread] stays the old two-way split (Jarvis's own or one friend's) for code that still reads it. */
    val chat: String = "",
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

/** 22/2.1: what a [ChatThread] is: one spoken talk, one typed session, one friend, the Gemini app's reports, or what Jarvis does in the background. */
enum class ThreadKind { VOICE, TYPED, CONTACT, GEMINI, ACTIVITY }

/**
 * 22/2.1: one conversation, kept in its own file (`chat-<id>.json`) and listed in the index (`chats.json`). [id]: a [com.kbhatiya999.jarvis.core.Talk.id] for VOICE, `t-<time>-<hex>` for TYPED,
 * `contact:<name>` for CONTACT (see [Message.contactThread]), `gemini` and `activity` for the two single threads. [origin]: where it began ("chat screen", "wake word", "typed", "migrated"...).
 * [talkId] and [captureId]: the Talk and the Capture of a voice thread (null until there is one). [recordedUntil]: the time up to which a Talk record was written; [digestedUntil]: the time of the
 * newest line memory has had. [unread]: something arrived in it that was not seen.
 */
data class ChatThread(
    val id: String,
    val kind: ThreadKind,
    val title: String,
    val startedAt: Long,
    val lastAt: Long,
    val origin: String = "",
    val talkId: String? = null,
    val captureId: String? = null,
    val contact: String? = null,
    val recordedUntil: Long = 0,
    val digestedUntil: Long = 0,
    val unread: Boolean = false,
)

/** 22/2.1: the ids of the threads. */
object ThreadIds {
    const val ACTIVITY = "activity"
    const val GEMINI = "gemini"
    const val CONTACT_PREFIX = "contact:"

    /** A typed session starting at [now]; [salt] keeps two in the same millisecond apart. */
    fun typed(now: Long, salt: Int = kotlin.random.Random.Default.nextInt(0x10000)) = "t-$now-" + salt.toString(16).padStart(4, '0')
    fun contact(name: String) = Message.contactThread(name)
    fun isContact(id: String) = id.startsWith(CONTACT_PREFIX)

    /** The file a thread is kept in: the id with anything but letters, digits and `.-_` replaced, and a short hash when that changed it, so two ids never share a file. */
    fun file(id: String): String {
        val safe = id.map { if (it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '-' || it == '_') it else '_' }.joinToString("")
        return "chat-" + (if (safe == id) safe else safe + "-" + (id.hashCode().toUInt().toString(16))) + ".json"
    }

    const val INDEX_FILE = "chats.json"
}

data class Contact(val name: String, val address: String)

/** A message from a Jarvis that isn't in your contacts yet. Accepting adds it and delivers the message. */
data class ContactRequest(val name: String, val address: String, val text: String, val time: Long)
