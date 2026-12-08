package com.kbhatiya999.jarvis.core

/**
 * 53/1.1 Shared read-only glossary of Jarvis's coaching modes, PARA + GTD + WOOP modeling concepts, and Skill <-> App contract terms.
 * Single source of truth for Android/iOS Help & 1-tap clipboard export.
 */
object CoachingGlossary {
    data class Entry(val term: String, val definition: String)

    data class Section(val id: String, val title: String, val entries: List<Entry>)

    const val INTRO = "Shared vocabulary across the Android app, Jarvis Voice, and Gemini Skill. Copy and paste into any Advisor/Builder or @jarvis chat."

    val SECTIONS: List<Section> = listOf(
        Section(
            id = "coaching",
            title = "Coaching Modes",
            entries = listOf(
                Entry(
                    "Pre-event coaching (prep_lead_min)",
                    "Lead-time readiness nudge before a timed Routine (win_start) or Appointment (starts_at). Surfaces prerequisites, blockers, or standalone prep cues in Now Block 1 and proactive wakes.",
                ),
                Entry(
                    "In-window coaching",
                    "Support during an open routine's [win_start, win_end] window so Jarvis coaches next steps before the window closes rather than waiting until overdue.",
                ),
                Entry(
                    "Transition coaching",
                    "Targeted prompts around daily state shifts and approximate band transitions (Morning, Afternoon, Evening) when essential routines or focus picks remain open.",
                ),
                Entry(
                    "Post-event coaching",
                    "Guilt-free follow-up after an essential slot's win_end or a passed hard deadline to log outcomes (done, partial, skipped, missed) or renegotiate dates.",
                ),
                Entry(
                    "Bookend coaching",
                    "Scheduled Morning Check-in and Evening Wrap rhythms that align the day's anchors and focus picks at wakeup and close the day calmly without churn.",
                ),
                Entry(
                    "Rescue coaching",
                    "Focused intervention when slipped, hard-due, or neglected items need unblocking, re-scoping, or triage rather than repeated passive reminders.",
                ),
            ),
        ),
        Section(
            id = "para-gtd-woop",
            title = "PARA + GTD + WOOP Modeling",
            entries = listOf(
                Entry(
                    "Hard Landscape",
                    "Fixed daily anchors (Basics.Anchor wake, office, meals, sleep), calendar Appointments (starts_at–ends_at), and firm due_kind='hard' deadlines around which flexible work fits.",
                ),
                Entry(
                    "Day Mode",
                    "Contextual framing for the current moment: LivingDay free windows, focus/energy State slots, GTD fit contexts (@desk, @home, @calls, @anywhere), and morning/afternoon/evening bands.",
                ),
                Entry(
                    "Knowledge–Execution Cliff",
                    "Failure mode where actionable schedules or cutoffs are stored as passive plain Notes instead of :Routine:Want:Note nodes, hiding them from Now, Day plan, Review, and phone alerts.",
                ),
                Entry(
                    "WOOP Loop (Obstacle + Protocol)",
                    "Pairing a recurring friction node (:Obstacle:Note -[:BLOCKS]-> :Want) with a concrete if-then plan (:Note {kind:'protocol'} -[:RESOLVES]-> :Obstacle) so coaching shows both hurdle and remedy.",
                ),
            ),
        ),
        Section(
            id = "skill-contract",
            title = "Skill <-> App Contract",
            entries = listOf(
                Entry(
                    "App Fidelity (vs. Split-Brain)",
                    "Keeping the Android app faithful 1-to-1 to Neo4j Skill state: preserving Gemini pre-window nudges, evaluating cached rrule slots across midnight, resolving Overlay conflicts cleanly, and avoiding split stores.",
                ),
                Entry(
                    "Holistic Redesign + Post-Audit (Q_PARA_ALL -> Q_AUDIT)",
                    "Reading the whole active PARA + Resource + Routine + Hurdle graph via Q_PARA_ALL before batched writes, verifying the 8-Project cap, single IN home, :Note/:Want labels, and Counter codes with Q_AUDIT, then bumping PhoneSync.version for 0s sync.",
                ),
            ),
        ),
    )

    fun asCopyText(): String = buildString {
        appendLine("# Jarvis Coaching & Architecture Glossary")
        appendLine()
        for (section in SECTIONS) {
            appendLine("## ${section.title}")
            for (entry in section.entries) {
                appendLine("- **${entry.term}:** ${entry.definition}")
            }
            appendLine()
        }
    }.trim()
}
