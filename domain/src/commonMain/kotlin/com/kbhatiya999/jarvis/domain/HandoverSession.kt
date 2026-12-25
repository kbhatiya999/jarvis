package com.kbhatiya999.jarvis.domain

/**
 * Lifecycle of a temporary hand-over session or message inside it (`docs/low-level/12-handover.md`):
 * `QUEUED -> SENT -> ANSWERED -> (SENT for follow-up reply) -> SETTLED -> DELETED`, plus `FAILED`.
 *
 * Pure Kotlin stdlib only: no HTTP, Gemini API, database, coroutine-library, or Android dependencies.
 */
enum class HandoverState {
    QUEUED,
    SENT,
    ANSWERED,
    SETTLED,
    DELETED,
    FAILED,
    ;

    /** True when transitioning directly from this state to [next] is allowed by the session lifecycle. */
    fun canTransitionTo(next: HandoverState): Boolean = when (this) {
        QUEUED -> next == SENT || next == FAILED || next == DELETED
        SENT -> next == ANSWERED || next == FAILED || next == DELETED
        ANSWERED -> next == SENT || next == SETTLED || next == FAILED || next == DELETED
        SETTLED -> next == DELETED || next == FAILED
        DELETED -> false
        FAILED -> next == QUEUED || next == DELETED
    }
}

/** What a temporary hand-over conversation is opened for. */
data class HandoverTopic(
    val id: String,
    val title: String,
    val context: String = "",
)

/** One outgoing turn sent by Jarvis or the user inside a hand-over session. */
data class HandoverTurn(
    val id: String,
    val text: String,
    val createdAtMs: Long,
    val state: HandoverState = HandoverState.QUEUED,
    val failureReason: String? = null,
    val bypassHeavy: Boolean = false,
)

/** One reply received from the remote partner for a session turn. */
data class HandoverReply(
    val turnId: String,
    val text: String,
    val receivedAtMs: Long,
)

/** Handle to one temporary hand-over conversation. */
data class HandoverSessionRef(
    val id: String,
    val topic: HandoverTopic,
    val openedAtMs: Long,
    val state: HandoverState = HandoverState.QUEUED,
    val failureReason: String? = null,
)

/**
 * Domain port for a real back-and-forth hand-over conversation (`open`, `send`, `replies`, `settle`, `delete`).
 *
 * Implementations (e.g. a future Gemini API adapter) live outside `domain` and keep the memory store replaceable.
 */
interface HandoverSession {
    /** Opens a temporary conversation for [topic]. */
    suspend fun open(topic: HandoverTopic): HandoverSessionRef

    /** Sends [turn] inside [session] and returns the updated turn (typically [HandoverState.SENT] or [HandoverState.FAILED]). */
    suspend fun send(session: HandoverSessionRef, turn: HandoverTurn): HandoverTurn

    /** Returns the replies received so far for [session], oldest first. */
    suspend fun replies(session: HandoverSessionRef): List<HandoverReply>

    /** Marks [session] as settled once the back-and-forth is done. */
    suspend fun settle(session: HandoverSessionRef): HandoverSessionRef

    /** Deletes the temporary [session] on the remote side and returns its updated reference. */
    suspend fun delete(session: HandoverSessionRef): HandoverSessionRef
}
