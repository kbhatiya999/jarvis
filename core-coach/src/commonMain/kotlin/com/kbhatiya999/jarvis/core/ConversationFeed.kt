package com.kbhatiya999.jarvis.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 114/1.1 Who spoke a line in the conversation feed. */
enum class SpeakerWho { YOU, JARVIS }

/** 114/1.1 Current state of the single conversation feed. */
sealed interface ConversationState {
    data object Idle : ConversationState
    data object Listening : ConversationState
    data object Thinking : ConversationState
    data object Speaking : ConversationState
    data class Cannot(val why: String, val kind: com.kbhatiya999.jarvis.domain.KeyErrorKind? = null) : ConversationState
}

/** 114/1.1 One line in the conversation feed: speaker, text so far, whether it is final, and whether it was cut off. */
data class ConversationLine(
    val who: SpeakerWho,
    val text: String,
    val final: Boolean = false,
    val cutOff: Boolean = false,
)

/** 114/1.1 Immutable snapshot observed by screens. */
data class ConversationSnapshot(
    val state: ConversationState = ConversationState.Idle,
    val lines: List<ConversationLine> = emptyList(),
) {
    /** True while a live talk is active or a spoken line is playing. */
    val active: Boolean
        get() = state == ConversationState.Listening ||
            state == ConversationState.Thinking ||
            state == ConversationState.Speaking

    /** The newest line in the feed, if any. */
    val currentLine: ConversationLine?
        get() = lines.lastOrNull()
}

/**
 * 114/1.1 One conversation feed that every voice publishes to (live talks in `JarvisViewModel` and `ActiveModeService`,
 * and one-shot lines in `Speaker.say`). Screens only observe [snapshot].
 * Thread-safe via [MutableStateFlow.update].
 */
object ConversationFeed {
    private const val MAX_LINES = 64

    private val _snapshot = MutableStateFlow(ConversationSnapshot())
    val snapshot: StateFlow<ConversationSnapshot> = _snapshot.asStateFlow()

    fun startTalk(initialState: ConversationState = ConversationState.Listening) {
        _snapshot.update { cur ->
            cur.copy(state = initialState, lines = closeLast(cur.lines, cutOff = false))
        }
    }

    fun setState(state: ConversationState) {
        _snapshot.update { cur -> cur.copy(state = state) }
    }

    fun delta(who: SpeakerWho, text: String, state: ConversationState? = null) {
        if (text.isEmpty()) {
            if (state != null) setState(state)
            return
        }
        _snapshot.update { cur ->
            val nextLines = ArrayList<ConversationLine>(cur.lines.size + 1)
            val last = cur.lines.lastOrNull()
            if (last != null && last.who == who && !last.final && !last.cutOff) {
                if (cur.lines.size > 1) nextLines.addAll(cur.lines.subList(0, cur.lines.size - 1))
                nextLines.add(last.copy(text = last.text + text))
            } else {
                nextLines.addAll(closeLast(cur.lines, cutOff = false))
                nextLines.add(ConversationLine(who = who, text = text, final = false, cutOff = false))
            }
            cur.copy(
                state = state ?: cur.state,
                lines = trim(nextLines),
            )
        }
    }

    /** Publishes a one-shot spoken line (such as `Speaker.say`). */
    fun sayLine(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _snapshot.update { cur ->
            val nextLines = ArrayList<ConversationLine>(cur.lines.size + 1)
            nextLines.addAll(closeLast(cur.lines, cutOff = false))
            nextLines.add(ConversationLine(who = SpeakerWho.JARVIS, text = clean, final = false, cutOff = false))
            cur.copy(
                state = ConversationState.Speaking,
                lines = trim(nextLines),
            )
        }
    }

    fun finishTurn(cutOff: Boolean = false, nextState: ConversationState? = null) {
        _snapshot.update { cur ->
            cur.copy(
                state = nextState ?: cur.state,
                lines = closeLast(cur.lines, cutOff = cutOff),
            )
        }
    }

    fun finishLine(cutOff: Boolean = false, nextState: ConversationState? = null) =
        finishTurn(cutOff = cutOff, nextState = nextState)

    fun endTalk(cutOff: Boolean = false) {
        _snapshot.update { cur ->
            cur.copy(
                state = ConversationState.Idle,
                lines = closeLast(cur.lines, cutOff = cutOff),
            )
        }
    }

    fun cannot(why: String, kind: com.kbhatiya999.jarvis.domain.KeyErrorKind? = null) {
        _snapshot.update { cur ->
            cur.copy(
                state = ConversationState.Cannot(why, kind),
                lines = closeLast(cur.lines, cutOff = true),
            )
        }
    }

    /** Clears a stale error state (for example right after a new API key is saved or switched). */
    fun clearError() {
        _snapshot.update { cur ->
            if (cur.state is ConversationState.Cannot) cur.copy(state = ConversationState.Idle) else cur
        }
    }

    private fun closeLast(lines: List<ConversationLine>, cutOff: Boolean): List<ConversationLine> {
        val last = lines.lastOrNull() ?: return lines
        if (last.final) return lines
        return lines.dropLast(1) + last.copy(final = true, cutOff = cutOff)
    }

    private fun trim(lines: List<ConversationLine>): List<ConversationLine> =
        if (lines.size > MAX_LINES) lines.subList(lines.size - MAX_LINES, lines.size) else lines
}
