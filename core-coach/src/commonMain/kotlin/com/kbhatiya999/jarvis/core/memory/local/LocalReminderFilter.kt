package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.memory.ReminderIdentity
import com.kbhatiya999.jarvis.domain.PrivacyPolicy

/**
 * 145/40.74 (W26): Single pure KMP rule deciding which pending local timed reminders are visible on
 * the home screen, calendar day, and NOW BRIEF (typed + spoken conversation context).
 *
 * Filters out:
 * - non-pending reminders (quiet, cancelled, said, missed)
 * - reminders currently held (`heldUntil > nowMs`)
 * - reminders blocked by [ContainmentGate] (put-off or closed ancestor)
 * - reminders whose id (`<id>` / `local-rem:<id>`) or `aboutId` is in [hiddenIds]
 * - private/money/health/family reminders when [privateAllowed] is false
 * - duplicates already represented in [existingIds] or [existingWords]
 */
object LocalReminderFilter {
    fun visible(
        reminders: List<TimedReminders.Reminder>,
        catById: Map<String, CatalogueEntry>,
        clock: AgentClock,
        nowMs: Long,
        hiddenIds: Set<String> = emptySet(),
        privateAllowed: Boolean = true,
        existingIds: Set<String> = emptySet(),
        existingWords: Set<String> = emptySet(),
        dayIso: String? = null,
        afterDayIso: String? = null,
    ): List<TimedReminders.Reminder> = reminders
        .asSequence()
        .filter { it.status == TimedReminders.Status.PENDING }
        .filter { r ->
            val d = clock.localDate(r.at)
            (dayIso == null || d == dayIso) && (afterDayIso == null || d > afterDayIso)
        }
        .filter { r ->
            val held = r.heldUntil
            held == null || held <= nowMs
        }
        .filter { r ->
            val aboutId = r.aboutId
            r.id !in hiddenIds &&
                "local-rem:${r.id}" !in hiddenIds &&
                (aboutId == null || aboutId !in hiddenIds)
        }
        .filter { r ->
            val aboutId = r.aboutId
            val vis = aboutId?.let { catById[it]?.visibility }
            privateAllowed || !PrivacyPolicy.isSensitive(vis, r.text)
        }
        .filter { r ->
            ContainmentGate.checkById(r.aboutId, catById, nowMs, r.text).show
        }
        .filter { r ->
            val aboutId = r.aboutId
            (aboutId == null || aboutId !in existingIds) &&
                ReminderIdentity.words(r.text) !in existingWords
        }
        .sortedBy { it.at }
        .toList()
}
