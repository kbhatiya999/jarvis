package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo

/**
 * 33/6.1 Does the loop close: the phone sends its changes and talks, Gemini applies them, the phone sees them settled and reads its copy again. Read from what the phone already has (the
 * handshake, the sync marker, the graph's count of waiting Captures, its own log): it writes nothing to the graph. Shown on Today when something is wrong and as a row of the Self-check.
 */
object LoopHealth {
    /** [ok] null before the first read; [problems] each one plain line, empty when the loop closes. */
    data class Report(val ok: Boolean?, val problems: List<String>, val detail: String)

    const val TITLE = "Memory loop"

    /** A Capture waiting longer than this counts as a problem. */
    const val CAPTURE_WAIT_MS = 86_400_000L

    fun of(
        read: Boolean,
        handshake: Contract.Handshake?,
        sync: PhoneSyncInfo?,
        log: List<PhoneChange>,
        lastSettledAt: Long,
        now: Long,
        describeAgo: (Long) -> String,
        expectedSkillVersion: Int = Contract.EXPECTED_SKILL_VERSION,
    ): Report {
        if (!read) return Report(null, emptyList(), "Not read yet: connect your memory first.")
        val problems = buildList {
            val skillVersion = handshake?.skillVersion
            if (skillVersion == null) add("The Gemini skill is not installed: your memory has no Contract node. Paste the skill (Settings, Memory & Gemini), then use it once.")
            else if (skillVersion < expectedSkillVersion) add("The Gemini skill is outdated (v$skillVersion, app expects v$expectedSkillVersion): paste the latest skill (Settings, Skill), then use it once.")
            val stale = log.filter { it.stale(now) }
            if (stale.isNotEmpty()) add("${stale.size} change${if (stale.size == 1) "" else "s"} sent over 3 days ago and not applied (oldest ${describeAgo(now - stale.minOf { it.at })}): hand them off again or withdraw them on Today.")
            if (sync?.version == null) add("Gemini has never told the phone it applied anything (no sync marker): Structure and Plan ahead refresh only on their timers.")
            val oldest = sync?.capturesOldestMs
            if (sync != null && sync.capturesWaiting > 0 && oldest != null && now - oldest > CAPTURE_WAIT_MS) {
                add("${sync.capturesWaiting} talk${if (sync.capturesWaiting == 1) "" else "s"} wait in your inbox (oldest ${describeAgo(now - oldest)}): hand them to Gemini to file.")
            }
        }
        val last = if (lastSettledAt > 0) "Last apply seen ${describeAgo(now - lastSettledAt)} ago." else "No apply seen since the app started."
        return Report(problems.isEmpty(), problems, if (problems.isEmpty()) "The loop closes. $last" else problems.joinToString(" ") + " " + last)
    }

    /** "40 min", "11 h", "3 d". */
    fun ago(ms: Long): String = GeminiBacklog.hours(ms)
}
