package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeDeps
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeText
import com.kbhatiya999.jarvis.core.memory.local.Transport

/**
 * 40/3.1 What is queued for Gemini, as a list: the same sources `Memory.backlog()` counts and Hand over sends ([GeminiBacklog.of]): the talks waiting ([ChangesReady.Ready], and the Captures the graph
 * holds beyond those the phone knows), the phone's changes Gemini must apply ([PhoneChange.forGemini]) and the requests in the tray (the talk and phone-change requests are not counted twice, as in
 * `backlog()`). Pure: the queue strip above the bottom bar draws it; it never hands anything over.
 */
object QueueView {
    enum class Kind(val label: String) { TALK("Talk"), CHANGE("Change"), REQUEST("Request") }

    /** Plan 68 (#24): 3-tier progressive attention escalation for In-Tray backlog. */
    const val WARM_COUNT = 5
    const val URGENT_COUNT = 10

    enum class AttentionLevel { HIDDEN, CALM, WARM, URGENT }

    /** What the person can do to an entry from the strip: nothing, take an unsent phone change back, withdraw a sent phone change, or drop a tray request. */
    enum class Action { NONE, UNDO, DROP, WITHDRAW }

    /** One line. [id] is the change id (UNDO), the tray id (DROP) or the Capture id (talk). [n] is how many items the line stands for (the graph's other talks are one line). */
    data class Entry(
        val kind: Kind,
        val id: String,
        val text: String,
        val at: Long,
        val action: Action,
        val n: Int = 1,
        val age: String = "",
        /** 141/1.1 Pending changes targeting items created by this change (withdrawn/rejected together). */
        val dependentIds: List<String> = emptyList(),
        val dependentLabels: List<String> = emptyList(),
    )

    data class AuthIssue(val stepId: String, val line: String, val route: String?)

    /** 140/1.1 One proposed change waiting for the person's approval on the phone. */
    data class ReviewEntry(
        val id: String,
        val captureId: String,
        val text: String,
        val oldValue: String?,
        val newValue: String?,
        val quote: String?,
        val at: Long,
        val age: String = "",
        /** 141/1.1 Pending changes targeting items created by this proposal (rejected together). */
        val dependentIds: List<String> = emptyList(),
        val dependentLabels: List<String> = emptyList(),
        /** 144/3.1 The words and the time the person may change before approving; null when there is no such field. */
        val editText: String? = null,
        val editAtMs: Long? = null,
    )

    /** 140/1.1 Proposals from one held talk, grouped so the whole talk can be given back to Gemini before the first approval. */
    data class ReviewTalk(
        val captureId: String,
        val entries: List<ReviewEntry>,
        val canGiveToGemini: Boolean,
        val at: Long,
        val age: String = "",
    )

    /** T75 One thing that waits for the person's answer. [takeBackId] is the change that can be withdrawn instead, when there is one. */
    data class Question(val id: String, val title: String, val detail: String? = null, val takeBackId: String? = null)

    data class View(
        val entries: List<Entry>,
        val splitNotice: String? = null,
        val failedWrites: Int = 0,
        val skillWarning: String? = null,
        val memoryWarning: String? = null,
        val canClearSynced: Boolean = false,
        val oldestAgeMs: Long = 0L,
        val needsAskingCount: Int = 0,
        val hasHardDeadline: Boolean = false,
        val attentionLevel: AttentionLevel = AttentionLevel.HIDDEN,
        /** 78/1.3 Setup steps that need doing again (a refused sign-in or key): they make the strip urgent and each line jumps to its [AuthIssue.route]. */
        val authIssues: List<AuthIssue> = emptyList(),
        /** 140/1.1 Held talks with `PROPOSED` changes waiting for on-phone review. */
        val reviewTalks: List<ReviewTalk> = emptyList(),
        /** T75 What is waiting for an answer; [needsAskingCount] is its size. */
        val questions: List<Question> = emptyList(),
    ) {
        /** The number queued for Gemini: the card's talks + the phone's changes + requests. */
        val count: Int get() = entries.sumOf { it.n }
        /** 140/1.1 How many `PROPOSED` changes wait for on-phone review. */
        val reviewCount: Int get() = reviewTalks.sumOf { it.entries.size }
        /** Total items shown in the queue sheet (for your review + queued for Gemini). */
        val totalCount: Int get() = count + reviewCount
        val any: Boolean get() = count > 0
        val hasAny: Boolean get() = any || reviewCount > 0
        fun title(): String = when {
            reviewCount > 0 && count > 0 -> "For your review: $reviewCount · Queued for Gemini: $count"
            reviewCount > 0 -> "For your review: $reviewCount"
            else -> "Queued for Gemini: $count"
        }
    }

    private const val FOUR_HOURS_MS = 4 * 3_600_000L
    private const val TWELVE_HOURS_MS = 12 * 3_600_000L

    /**
     * [graphWaiting] is the graph's count of Captures still waiting ([GeminiBacklog.of]: the talks are the larger of it and the phone's list); the part the phone cannot name is one line.
     * Entries are oldest first. [describe] words a time ("today 14:00") for a phone change.
     */
    fun of(
        ready: List<ChangesReady.Ready>,
        changes: List<PhoneChange>,
        tray: List<TrayItem>,
        graphWaiting: Int = 0,
        graphOldestMs: Long? = null,
        describe: (Long) -> String = { it.toString() },
        handedOverReady: List<ChangesReady.Ready> = emptyList(),
        splitNotice: String? = null,
        failedWrites: Int = 0,
        skillWarning: String? = null,
        memoryWarning: String? = null,
        canClearSynced: Boolean = false,
        nowMs: Long = 0L,
        needsAskingCount: Int = 0,
        hasHardDeadline: Boolean = false,
        /** 74/3.1 The first words of a talk by its Capture id, where the phone still has them and they may be shown. */
        words: Map<String, String> = emptyMap(),
    ): View {
        val talks = ready.map { Entry(Kind.TALK, it.capture, talkText(it, words[it.capture]), it.at, Action.NONE) }
        val readyIds = ready.mapTo(HashSet()) { it.capture }
        val preservedLimit = (graphWaiting - ready.size).coerceAtLeast(0)
        val preserved = if (preservedLimit > 0 && handedOverReady.isNotEmpty()) {
            handedOverReady.filterNot { it.capture in readyIds }
                .distinctBy { it.capture }
                .sortedBy { it.at }
                .take(preservedLimit)
                .map { Entry(Kind.TALK, it.capture, talkText(it, words[it.capture]), it.at, Action.NONE) }
        } else {
            emptyList()
        }
        val unnamed = (graphWaiting - ready.size - preserved.size).coerceAtLeast(0)
        val more = if (unnamed > 0) listOf(Entry(Kind.TALK, "graph", "$unnamed more in your memory's inbox", graphOldestMs ?: 0L, Action.NONE, unnamed)) else emptyList()
        val withdrawn = PhoneChangeDeps.withdrawnIds(changes)
        val phone = changes.filter { it.forGemini && it.id !in withdrawn }.map {
            val action = when {
                undoable(it) -> Action.UNDO
                withdrawable(it) -> Action.WITHDRAW
                else -> Action.NONE
            }
            val deps = PhoneChangeDeps.dependentsOf(it.id, changes)
            Entry(
                Kind.CHANGE,
                it.id,
                PhoneChangeText.describe(it, describe).replaceFirstChar { c -> c.uppercase() },
                it.at,
                action,
                dependentIds = deps.map { d -> d.id },
                dependentLabels = deps.map { d -> PhoneChangeText.describe(d, describe).replaceFirstChar { c -> c.uppercase() } },
            )
        }
        val requests = tray.filterNot { it.text.startsWith(ChangesReady.REQUEST) || it.text.startsWith(PhoneRequest.TEXT) }
            .map { Entry(Kind.REQUEST, it.id, it.text.replace('\n', ' ').take(90), it.at, Action.DROP) }
        val allEntries = (talks + preserved + more + phone + requests).sortedBy { it.at }
            .map { it.copy(age = age(it.at, nowMs)) }
        val totalCount = allEntries.sumOf { it.n }
        val reviewTalks = buildReviewTalks(changes, describe, nowMs)
        val reviewCount = reviewTalks.sumOf { it.entries.size }
        val oldestAt = (
            ready.map { it.at } +
                preserved.map { it.at } +
                listOfNotNull(graphOldestMs.takeIf { unnamed > 0 }) +
                phone.map { it.at } +
                requests.map { it.at }
            ).filter { it > 0L }.minOrNull()
        val oldestAgeMs = if (totalCount > 0 && nowMs > 0L && oldestAt != null) (nowMs - oldestAt).coerceAtLeast(0L) else 0L
        val level = when {
            totalCount == 0 && reviewCount == 0 -> AttentionLevel.HIDDEN
            // 76/4.1 Rule 26: red for overdue or hard-cutoff items, failed syncs, or 10 or more queued; gold for 5 to 9 (or an old or unanswered one); neutral for 1 to 4.
            hasHardDeadline || failedWrites > 0 -> AttentionLevel.URGENT // T83 age and count alone never alarm
            totalCount >= WARM_COUNT || oldestAgeMs >= FOUR_HOURS_MS || needsAskingCount >= 1 || reviewCount >= 1 -> AttentionLevel.WARM
            else -> AttentionLevel.CALM
        }
        return View(
            allEntries,
            splitNotice = splitNotice,
            failedWrites = failedWrites,
            skillWarning = skillWarning,
            memoryWarning = memoryWarning,
            canClearSynced = canClearSynced,
            oldestAgeMs = oldestAgeMs,
            needsAskingCount = needsAskingCount,
            hasHardDeadline = hasHardDeadline,
            attentionLevel = level,
            reviewTalks = reviewTalks,
        )
    }

    fun subtitle(view: View): String? {
        if (!view.any) return null
        val hours = (view.oldestAgeMs / 3_600_000L).toInt()
        return when (view.attentionLevel) {
            AttentionLevel.URGENT -> "${view.count} to send · a date is at risk or a save failed"
            AttentionLevel.WARM -> when {
                view.needsAskingCount >= 1 -> "${view.needsAskingCount} waiting on your answer"
                hours >= 24 -> "Not sent for ${hours / 24} day${if (hours >= 48) "s" else ""}. Nothing is lost."
                hours > 0 -> "${view.count} to send"
                else -> "${view.count} queued"
            }
            AttentionLevel.CALM, AttentionLevel.HIDDEN -> null
        }
    }

    /** The same rule as Today's Undo: still unsent, travels as a PhoneChange and not in the outbox. */
    fun undoable(c: PhoneChange) = c.status == ChangeStatus.UNSENT && c.transport == Transport.PHONE_CHANGE && !c.queued

    /** 138/1.1 A sent (or needs-asking) phone change that is not itself a withdrawal can be discarded via `WITHDRAW`. */
    fun withdrawable(c: PhoneChange) = (c.status == ChangeStatus.SENT || c.status == ChangeStatus.NEEDS_ASKING) && c.transport == Transport.PHONE_CHANGE && c.kind != ChangeKind.WITHDRAW

    /** 74/3.1 "now", "12m", "3h" or "2d"; empty when either time is unknown. */
    fun age(at: Long, now: Long): String {
        if (at <= 0L || now <= 0L) return ""
        val minutes = ((now - at) / 60_000L).coerceAtLeast(0L)
        return when {
            minutes < 1 -> "now"
            minutes < 60 -> "${minutes}m"
            minutes < 24 * 60 -> "${minutes / 60}h"
            else -> "${minutes / (24 * 60)}d"
        }
    }

    private const val PREVIEW_CHARS = 60

    private fun buildReviewTalks(changes: List<PhoneChange>, describe: (Long) -> String, nowMs: Long): List<ReviewTalk> {
        val proposed = changes.filter { it.status == ChangeStatus.PROPOSED }
        if (proposed.isEmpty()) return emptyList()
        val approvedCaptures = changes.filter { it.status != ChangeStatus.PROPOSED && it.values[PhoneChange.APPROVED_AT] != null }
            .mapNotNullTo(HashSet()) { it.capture }
        return proposed.groupBy { it.capture ?: it.id }
            .entries
            .map { (captureId, list) ->
                val sorted = list.sortedBy { it.id }
                val at = sorted.minOf { it.at }
                ReviewTalk(
                    captureId = captureId,
                    entries = sorted.map { c -> reviewEntry(c, changes, describe, nowMs) },
                    canGiveToGemini = captureId !in approvedCaptures,
                    at = at,
                    age = age(at, nowMs),
                )
            }
            .sortedBy { it.at }
    }

    private fun reviewEntry(c: PhoneChange, allChanges: List<PhoneChange>, describe: (Long) -> String, nowMs: Long): ReviewEntry {
        val title = c.target.title.replace('\n', ' ').take(60)
        val op = c.values[PhoneChange.OP]?.let { ReorgRequest.Op.parse(it) }
        val (text, newVal) = when (c.kind) {
            ChangeKind.DONE -> {
                val forDate = c.values[PhoneChange.FOR_DATE]
                "Mark “$title” done" to (if (forDate != null) "done ($forDate)" else "done")
            }
            ChangeKind.LATER -> {
                val whenText = c.untilMs?.let(describe) ?: "later"
                "Move reminder for “$title”" to whenText
            }
            ChangeKind.REMIND -> {
                val label = c.values[PhoneChange.TEXT]?.replace('\n', ' ')?.take(60) ?: title
                val whenText = c.long(PhoneChange.AT)?.let(describe)
                "New reminder “$label”" to whenText
            }
            ChangeKind.REORG -> when (op) {
                ReorgRequest.Op.DROP -> "Drop “$title”" to "dropped"
                ReorgRequest.Op.MOVE_DATE -> {
                    val toMs = c.long(PhoneChange.TO)?.let(describe)
                    "Move “$title”" to toMs
                }
                ReorgRequest.Op.ADD_TASK -> {
                    val taskTitle = (c.values[PhoneChange.TEXT] ?: c.values[PhoneChange.TO] ?: "").replace('\n', ' ').take(60)
                    "Add task “$taskTitle” to “$title”" to taskTitle.takeIf { it.isNotBlank() }
                }
                else -> PhoneChangeText.describe(c, describe).replaceFirstChar { it.uppercase() } to c.values[PhoneChange.TO]
            }
            else -> PhoneChangeText.describe(c, describe).replaceFirstChar { it.uppercase() } to c.values[PhoneChange.TO]
        }
        val deps = PhoneChangeDeps.dependentsOf(c.id, allChanges)
        val editText = if (c.kind == ChangeKind.REMIND || op == ReorgRequest.Op.ADD_TASK) c.values[PhoneChange.TEXT] ?: c.values[PhoneChange.TO] else null
        val editAtMs = when {
            c.kind == ChangeKind.REMIND -> c.long(PhoneChange.AT)
            c.kind == ChangeKind.LATER -> c.untilMs
            op == ReorgRequest.Op.MOVE_DATE -> c.long(PhoneChange.TO)
            else -> null
        }
        return ReviewEntry(
            editText = editText,
            editAtMs = editAtMs,
            id = c.id,
            captureId = c.capture ?: c.id,
            text = text,
            oldValue = c.values[PhoneChange.OLD_VALUE]?.takeIf { it.isNotBlank() },
            newValue = newVal?.takeIf { it.isNotBlank() },
            quote = c.values[PhoneChange.QUOTE]?.takeIf { it.isNotBlank() },
            at = c.at,
            age = age(c.at, nowMs),
            dependentIds = deps.map { it.id },
            dependentLabels = deps.map { d -> PhoneChangeText.describe(d, describe).replaceFirstChar { ch -> ch.uppercase() } },
        )
    }

    private fun talkText(r: ChangesReady.Ready, words: String?): String {
        val drafted = if (r.changes > 0) "${r.changes} change${if (r.changes == 1) "" else "s"} drafted" else null
        val first = words?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return if (drafted != null) "A talk, $drafted" else "A talk to file"
        val short = if (first.length > PREVIEW_CHARS) first.take(PREVIEW_CHARS).trimEnd() + "…" else first
        return "“$short”" + drafted?.let { " · $it" }.orEmpty()
    }
}
