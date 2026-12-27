package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.core.memory.ReminderIdentity
import com.kbhatiya999.jarvis.domain.HardRules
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
 * - when [privateAllowed] is false: any reminder whose `aboutId` does not resolve to a catalogue
 *   entry marked `normal` (so snooze placeholders like `"card-snooze"`, `"stage-snooze"`, or
 *   `"waiting-nudge"` never leak to third-party providers), plus any sensitive text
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
            if (privateAllowed) {
                true
            } else {
                val aboutId = r.aboutId
                val entry = if (aboutId.isNullOrBlank()) null else catById[aboutId]
                entry != null &&
                    entry.visibility.trim().lowercase() == HardRules.VISIBILITY_NORMAL &&
                    !PrivacyPolicy.isSensitive(entry.visibility, r.text)
            }
        }
        .filter { r ->
            ContainmentGate.checkById(r.aboutId, catById, nowMs, r.text).show
        }
        .filter { r ->
            ItemMomentGate.checkReminder(r, catById, clock, nowMs, treatOnTimeAsLive = true).showOnCard
        }
        .filter { r ->
            val aboutId = r.aboutId
            (aboutId == null || aboutId !in existingIds) &&
                ReminderIdentity.words(r.text) !in existingWords
        }
        .sortedBy { it.at }
        .toList()
}
