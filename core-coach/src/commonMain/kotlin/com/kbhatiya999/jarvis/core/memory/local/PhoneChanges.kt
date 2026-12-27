package com.kbhatiya999.jarvis.core.memory.local

import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.Watchable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** 21/3.1 What the phone did, one thing per kind. The names are what Gemini reads in `PhoneChange.kind` (lower case). */
enum class ChangeKind {
    /** The item was done, skipped, done in part or missed (the outcome of a tick or of words). */
    DONE, SKIPPED, PARTIAL, MISSED,
    /** The person is done with the reminder or talk; the item itself stays open. */
    ACK_STEP,
    /** The planned step moves to [PhoneChange.UNTIL]. */
    LATER,
    /** The planned step ends; the item stays. */
    CANCEL_STEP,
    /** "I am working on it": the step is answered and a check-in comes at [PhoneChange.UNTIL]. */
    WORKING_ON_IT,
    /** A new reminder (text, at, about?, every, left). */
    REMIND,
    /** 86/0.4 Jarvis raised a planned step; kept on the phone for 14 days ([PhoneChangeLog.RAISED_MAX_AGE_MS]), never sent to Neo4j. [PhoneChange.ANSWER] says whether it was answered or ignored, [PhoneChange.MOVE] which step. */
    RAISED,
    /** An unanswered reminder is raised again at [PhoneChange.AT]. */
    FOLLOW_UP,
    /** Journal entry or note or shared text: its words are in the Capture named by [PhoneChange.capture]. */
    JOURNAL, NOTE,
    /** A reminder set by voice on an exact phone timer. */
    TIMED_REMINDER,
    /** Hide an item from the phone's view. Local only: never sent. */
    HIDE,
    /** Withdraw earlier entries ([PhoneChange.IDS]): Gemini must not apply them. */
    WITHDRAW,
    /** 86/0.4 Legacy `spoke` kind kept for reading old `phone_changes.json` entries without crashing; no longer queued or sent. */
    SPOKE,
    /** 30/7.3 A planned step lapsed on the phone: nobody raised it in its window ([PhoneChange.MOVE], [PhoneChange.DUE]). Bookkeeping, applied by the script. */
    LAPSED,
    /**
     * 31/5.1 One reorganisation the person confirmed on the Structure screen, in one change: [PhoneChange.OP] says which ([com.kbhatiya999.jarvis.core.memory.ReorgRequest.Op]), the target is the item, [PhoneChange.TO] the
     * new title, kind, home id, date or days, [PhoneChange.CASCADE] how far it reaches and [PhoneChange.IDS] exactly the items the person saw in the preview. Gemini's apply script does it in one statement.
     */
    REORG;

    val wire get() = name.lowercase()
}

/** How an entry reaches Gemini: a `PhoneChange` node, the Capture of its words, or not at all. */
enum class Transport { PHONE_CHANGE, CAPTURE, LOCAL }

/** Where an entry is: proposed for on-phone review (`140/1.1`), waiting on the phone, sent, or settled by Gemini (applied, rejected, or needs the person's answer). */
enum class ChangeStatus { UNSENT, SENT, APPLIED, REJECTED, NEEDS_ASKING, PROPOSED }

/** What an entry is about: the item's id (or `phone:<changeId>` / `task:<changeId>` for something the phone made), its kind, title and visibility. */
data class ChangeTarget(val id: String?, val kind: String, val title: String, val visibility: String = "normal") {
    val isPhoneItem get() = id?.startsWith(PHONE_PREFIX) == true

    companion object {
        const val PHONE_PREFIX = "phone:"
        /** 141/1.1 Prefix `SkillParts.SHAPE_APPLY_REORG_ADD_TASK` mints (`id: 'task:' + p.id`). */
        const val TASK_PREFIX = "task:"

        fun phoneIdFor(changeId: String): String = "$PHONE_PREFIX$changeId"
        fun taskIdFor(changeId: String): String = "$TASK_PREFIX$changeId"

        /** 141/1.1 Every item id [c] creates (primary id first, followed by any legacy alias). */
        fun createdIds(c: PhoneChange): List<String> = when {
            c.kind == ChangeKind.REMIND && c.target.id == null -> listOf(phoneIdFor(c.id))
            c.kind == ChangeKind.REORG && c.values[PhoneChange.OP] == "add_task" -> listOf(taskIdFor(c.id), phoneIdFor(c.id))
            c.kind == ChangeKind.NOTE && PhoneChange.OP !in c.values && c.target.id == null && !c.values[PhoneChange.TEXT].isNullOrBlank() ->
                listOf(phoneIdFor(c.id))
            else -> emptyList()
        }
    }
}

/** 141/1.1 Pure dependency lookup for pending phone changes that target items created by earlier changes. */
object PhoneChangeDeps {
    fun withdrawnIds(log: List<PhoneChange>): Set<String> =
        log.filter { it.kind == ChangeKind.WITHDRAW }
            .flatMap { it.values[PhoneChange.IDS].orEmpty().split(',') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    /** Returns every pending (unsettled, non-withdrawn, non-bookkeeping) change that depends on [rootId] transitively. */
    fun dependentsOf(rootId: String, log: List<PhoneChange>): List<PhoneChange> {
        val withdrawn = withdrawnIds(log)
        val active = log.filter { !it.settled && it.kind != ChangeKind.WITHDRAW && !it.bookkeeping && it.id !in withdrawn }
        val root = active.firstOrNull { it.id == rootId } ?: return emptyList()
        val seen = HashSet<String>()
        seen += root.id
        val queue = mutableListOf(root)
        var idx = 0
        val deps = ArrayList<PhoneChange>()
        while (idx < queue.size) {
            val curr = queue[idx++]
            val created = ChangeTarget.createdIds(curr).toSet()
            if (created.isEmpty()) continue
            for (other in active) {
                if (other.id in seen) continue
                val tId = other.target.id ?: continue
                if (tId in created) {
                    seen += other.id
                    deps += other
                    queue += other
                }
            }
        }
        return deps.sortedWith(compareBy({ it.at }, { it.id }))
    }

    /** 143/1.1 Returns ids of active non-PROPOSED changes that transitively target an item created by any `PROPOSED` change. */
    fun blockedByProposed(log: List<PhoneChange>): Set<String> {
        val active = log.filter { !it.settled && it.kind != ChangeKind.WITHDRAW && !it.bookkeeping }
        val blockedCreated = HashSet<String>()
        for (c in active) {
            if (c.status == ChangeStatus.PROPOSED) blockedCreated += ChangeTarget.createdIds(c)
        }
        if (blockedCreated.isEmpty()) return emptySet()
        val blockedIds = HashSet<String>()
        var changed = true
        while (changed) {
            changed = false
            for (c in active) {
                if (c.status == ChangeStatus.PROPOSED || c.id in blockedIds) continue
                val tId = c.target.id ?: continue
                if (tId in blockedCreated) {
                    blockedIds += c.id
                    blockedCreated += ChangeTarget.createdIds(c)
                    changed = true
                }
            }
        }
        return blockedIds
    }
}

/**
 * 21/3.1 One change the phone made to its own copy. Never written to real records: it is sent to Gemini as a `PhoneChange` (or, for words, as a Capture) and Gemini decides. [values] are
 * plain strings (times in epoch milliseconds). [capture] is the Capture holding the words of a journal entry, note or shared text. [queued] means the send is waiting in the outbox.
 */
data class PhoneChange(
    val id: String, val at: Long, val kind: ChangeKind, val target: ChangeTarget, val values: Map<String, String> = emptyMap(), val why: String = "",
    val source: String = "today", val capture: String? = null, val transport: Transport = Transport.PHONE_CHANGE, val status: ChangeStatus = ChangeStatus.UNSENT,
    val note: String? = null, val queued: Boolean = false,
) {
    fun long(k: String): Long? = values[k]?.toLongOrNull()
    val untilMs get() = long(UNTIL)
    val settled get() = status == ChangeStatus.APPLIED || status == ChangeStatus.REJECTED
    /** 30/7.3 `spoke` and `lapsed` are the phone's bookkeeping for Gemini's script, not something the person did: they are never counted as "changes waiting". */
    val bookkeeping get() = kind == ChangeKind.SPOKE || kind == ChangeKind.LAPSED
    /** 86/0.4 RAISED and SPOKE stay on the phone and never wait for Gemini sync. */
    val waiting get() = transport != Transport.LOCAL && !bookkeeping && kind != ChangeKind.RAISED && (status == ChangeStatus.UNSENT || status == ChangeStatus.SENT)
    /**
     * 38/2.1 + 67/2: "changes Gemini must apply" excludes bookkeeping (`SPOKE`, `LAPSED`) and passive `RAISED` check-in telemetry so QueueView never inflates.
     */
    val forGemini get() = waiting && transport == Transport.PHONE_CHANGE && kind != ChangeKind.RAISED
    /** 140/1.1 Timestamp used for stale/prune age checks: approval time when approved from review, else [at]. */
    val ageAt: Long get() = long(APPROVED_AT) ?: at
    /** 33/4.2 + 138/1.1 + 140/1.1 Sent more than [PhoneChangeLog.STALE_MS] ago (from [ageAt]) and nobody settled it: shown as "Gemini has not applied this". Never deleted by age; discard with `WITHDRAW`. */
    fun stale(now: Long) = status == ChangeStatus.SENT && transport == Transport.PHONE_CHANGE && now - ageAt > PhoneChangeLog.STALE_MS

    companion object {
        const val UNTIL = "until"; const val AT = "at"; const val TEXT = "text"; const val ABOUT = "about"; const val EVERY = "every"; const val LEFT = "left"
        const val ANSWER = "answer"; const val MOVE = "move"; const val IDS = "ids"; const val OUTCOME = "outcome"; const val ACTION = "action"
        const val STEP = "step"; const val DUE = "due"; const val CHANNEL = "channel"; const val REACTION = "reaction"; const val REASON = "reason"
        const val ANSWERED = "answered"; const val IGNORED = "ignored"; const val RAISED_NOW = "raised"
        /** 31/2.3 A `note` entry that asks Gemini to reorganise something in exact words ([com.kbhatiya999.jarvis.core.memory.ReorgRequest]): `op` is the [com.kbhatiya999.jarvis.core.memory.ReorgRequest.Op] wire name, `to` the new title, kind, home id or date (epoch ms). The words are in the Capture. */
        const val OP = "op"; const val TO = "to"
        /** 31/4.2 The day a result is FOR (ISO date), when it is not just recorded: "I did it yesterday". 31/5.1 for a [ChangeKind.REORG]: [CASCADE] (`close`, `archive`, `keep`, `rehome:<id>`) and, for an undo, [GROUP] (the id of the entry it undoes). */
        const val FOR_DATE = "for_date"; const val CASCADE = "cascade"; const val GROUP = "group"
        /** 31/5.1 How many items the person saw in the preview (a reorg's script applies only while the live count is no more than this). */
        const val COUNT = "count"
        /** 47/2.4 Optional fields for `move_date` (`due_kind`, Appointment `end`), `set_fit` / `add_task` (`fit`), and 70/1 (`window_end`). */
        const val DUE_KIND = "due_kind"; const val END = "end"; const val FIT = "fit"; const val WINDOW_END = "window_end"
        /** 140/1.1 Outbox review metadata: approval timestamp (ages count from it while `at` stays talk time), quoted sentence, old value for display, and target snapshot fields for rechecking before approval. */
        const val APPROVED_AT = "approved_at"; const val QUOTE = "quote"; const val OLD_VALUE = "old_value"
        const val BASE_UPDATED = "base_updated"; const val BASE_STATUS = "base_status"; const val BASE_DUE = "base_due"; const val BASE_STEP = "base_step"
        /** T69: Doubt metadata from the mind or RemarkPolicy so doubtful lines never ring before approval. */
        const val UNSURE = "unsure"; const val UNSURE_REASON = "unsure_reason"
    }
}

/**
 * 21/3.1 The phone's change log: `phone_changes.json`, in order. Entries are added (never edited, except that Gemini's settlement is read in), an unsent one can be undone, and the last
 * [HISTORY] settled ones are kept as history (the screen shows what Gemini did). Screens watch [entries].
 */
class PhoneChangeLog(private val platform: Platform) {
    val entries = Watchable(load())

    fun all(): List<PhoneChange> = entries.value

    /** 144/3.2 Suggestions rejected on screen but not yet carried out. In memory only: after a restart they wait for review again. */
    var held: Set<String> = emptySet()

    /** What the view shows: everything but the held rejections. */
    fun shown(): List<PhoneChange> = held.let { h -> if (h.isEmpty()) all() else all().filterNot { it.id in h && it.status == ChangeStatus.PROPOSED } }

    /** Entries still in play: not settled as applied or rejected. */
    fun active(): List<PhoneChange> = entries.value.filterNot { it.settled }

    /** The last [HISTORY] settled entries, newest first. */
    fun history(): List<PhoneChange> = entries.value.filter { it.settled }.sortedByDescending { it.at }.take(HISTORY)

    fun get(id: String) = entries.value.firstOrNull { it.id == id }

    /** Adds [c] (an entry with that id is replaced only while it is still unsent or proposed for review). */
    fun add(c: PhoneChange) {
        val have = get(c.id)
        if (have != null && have.status != ChangeStatus.UNSENT && have.status != ChangeStatus.PROPOSED) return
        set(entries.value.filterNot { it.id == c.id } + c)
    }

    /** Unsent entries that go out as a `PhoneChange`, oldest first. 86/0.4 `RAISED` and `SPOKE` are never sent to the graph. */
    fun unsent(): List<PhoneChange> = entries.value.filter {
        it.status == ChangeStatus.UNSENT &&
            it.transport == Transport.PHONE_CHANGE &&
            it.kind != ChangeKind.RAISED &&
            it.kind != ChangeKind.SPOKE
    }.sortedBy { it.at }

    fun markSent(ids: Collection<String>) = set(entries.value.map { if (it.id in ids && it.status == ChangeStatus.UNSENT) it.copy(status = ChangeStatus.SENT, queued = false) else it })

    fun markQueued(ids: Collection<String>) = set(entries.value.map { if (it.id in ids) it.copy(queued = true) else it })

    /**
     * Takes an unsent entry back (Undo). False when it was already sent, settled or is not there: then it can only be withdrawn. Its words in a Capture, if any, cannot be taken back, so a
     * Capture entry is not undoable.
     */
    fun undo(id: String): Boolean {
        val c = get(id) ?: return false
        if (c.bookkeeping || c.status != ChangeStatus.UNSENT || c.transport == Transport.CAPTURE || c.queued) return false
        set(entries.value.filterNot { it.id == id })
        return true
    }

    /** Gemini settled [id]. Unknown ids are ignored. */
    fun settle(id: String, status: ChangeStatus, note: String?) {
        val c = get(id) ?: return
        if (c.status == status && c.note == note) return
        set(entries.value.map { if (it.id == id) it.copy(status = status, note = note) else it })
    }

    /** Drops entries by [drop] (cleaned or aged out). */
    fun remove(drop: (PhoneChange) -> Boolean) {
        val kept = entries.value.filterNot(drop)
        if (kept.size != entries.value.size) set(kept)
    }

    /** Settled entries beyond the history, local ones older than a day, and bookkeeping entries go. 138/1.1 SENT and NEEDS_ASKING phone changes never expire by age. 140/1.1 PROPOSED entries never expire and ages count from [PhoneChange.ageAt]. Called after every read of the real records. */
    fun prune(now: Long) {
        // 31/5.4 an applied reorganisation stays for 30 days so it can be undone, beyond the last 50 settled entries
        // 143/1.1 never prune a settled entry whose capture still has a PROPOSED sibling (preserves first-approval state)
        val proposedCaptures = entries.value.filter { it.status == ChangeStatus.PROPOSED }.mapNotNullTo(HashSet()) { it.capture }
        val keep = history().map { it.id }.toSet() +
            entries.value.filter { it.kind == ChangeKind.REORG && it.status == ChangeStatus.APPLIED && now - it.ageAt <= 30 * 86_400_000L }.map { it.id } +
            entries.value.filter { it.settled && it.capture != null && it.capture in proposedCaptures }.map { it.id }
        remove {
            // 140/1.1 Proposed review entries stay until the person approves, rejects, or gives the talk to Gemini.
            if (it.status == ChangeStatus.PROPOSED) false
            // 86/0.4 RAISED stays on the phone for 14 days whatever its status, then rolls off.
            else if (it.kind == ChangeKind.RAISED) now - it.ageAt > RAISED_MAX_AGE_MS
            else (it.settled && it.id !in keep) ||
                // 145/20.1 a spoken waiting-for has no database row yet: keep it two weeks, and past its follow-up day
                (it.transport == Transport.LOCAL && now - it.ageAt > LOCAL_MAX_AGE_MS && !(it.target.id?.startsWith("wait:") == true &&
                    (now - it.ageAt <= RAISED_MAX_AGE_MS || (it.untilMs ?: 0L) + LOCAL_MAX_AGE_MS > now))) ||
                (it.bookkeeping && now - it.ageAt > BOOKKEEPING_MAX_AGE_MS) ||
                (it.bookkeeping && it.status == ChangeStatus.UNSENT && now - it.ageAt > BOOKKEEPING_UNSENT_MAX_AGE_MS)
        }
    }

    fun clear() = set(emptyList())

    private fun set(list: List<PhoneChange>) {
        entries.value = list
        if (list.isEmpty()) platform.deleteFile(FILE) else platform.writeFile(FILE, JsonArray(list.map { toJson(it) }).toString())
    }

    private fun load(): List<PhoneChange> = try {
        (platform.readFile(FILE)?.let { Json.parseToJsonElement(it) } as? JsonArray)?.mapNotNull { fromJson(it as? JsonObject ?: return@mapNotNull null) } ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }

    companion object {
        const val FILE = "phone_changes.json"
        const val HISTORY = 50
        const val LOCAL_MAX_AGE_MS = 24 * 3_600_000L
        /** 86/0.4 RAISED entries stay on the phone for 14 days whatever their status, then roll off. */
        const val RAISED_MAX_AGE_MS = 14 * 86_400_000L
        /** 30/7.3 A `spoke` or `lapsed` entry nobody settled is forgotten after two weeks (the ledger is only kept that long too). */
        const val BOOKKEEPING_MAX_AGE_MS = 14 * 86_400_000L
        /** 67/2 Stale unsent bookkeeping entries expire after 7 days. */
        const val BOOKKEEPING_UNSENT_MAX_AGE_MS = 7 * 86_400_000L
        /** 33/4.2 A sent entry with no settlement after this long is shown as stale. */
        const val STALE_MS = 3 * 86_400_000L
        /** 33/4.2 Retained for reference only; 138/1.1 stopped pruning `SENT`/`NEEDS_ASKING` `PHONE_CHANGE` entries by age. */
        const val UNSETTLED_MAX_AGE_MS = 14 * 86_400_000L

        /**
         * 145/40.125 Ids of newly seen phone changes that can be offered Undo in the banner.
         * Leaves out bookkeeping (`SPOKE`, `LAPSED`) and `RAISED`, as well as anything already
         * sent, queued, or stored as a Capture (which cannot be undone).
         */
        fun undoableNewIds(changes: List<PhoneChange>, seenIds: Set<String>): List<String> =
            changes.filter {
                it.id !in seenIds &&
                    !it.bookkeeping &&
                    it.kind != ChangeKind.RAISED &&
                    it.status == ChangeStatus.UNSENT &&
                    it.transport != Transport.CAPTURE &&
                    !it.queued
            }.map { it.id }

        fun toJson(c: PhoneChange) = JsonObject(mapOf(
            "id" to JsonPrimitive(c.id), "at" to JsonPrimitive(c.at), "kind" to JsonPrimitive(c.kind.name),
            "target" to JsonObject(mapOf(
                "id" to (c.target.id?.let { JsonPrimitive(it) } ?: JsonNull), "kind" to JsonPrimitive(c.target.kind),
                "title" to JsonPrimitive(c.target.title), "vis" to JsonPrimitive(c.target.visibility),
            )),
            "values" to JsonObject(c.values.mapValues { JsonPrimitive(it.value) }), "why" to JsonPrimitive(c.why), "source" to JsonPrimitive(c.source),
            "capture" to (c.capture?.let { JsonPrimitive(it) } ?: JsonNull), "transport" to JsonPrimitive(c.transport.name), "status" to JsonPrimitive(c.status.name),
            "note" to (c.note?.let { JsonPrimitive(it) } ?: JsonNull), "queued" to JsonPrimitive(c.queued),
        ))

        fun fromJson(o: JsonObject): PhoneChange? {
            val kind = ChangeKind.entries.firstOrNull { it.name == o.str("kind") } ?: return null
            val t = o["target"] as? JsonObject ?: return null
            return PhoneChange(
                id = o.str("id") ?: return null, at = o.long("at") ?: 0L, kind = kind,
                target = ChangeTarget(t.str("id"), t.str("kind").orEmpty(), t.str("title").orEmpty(), t.str("vis") ?: "normal"),
                values = (o["values"] as? JsonObject)?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.let { k to it } }?.toMap().orEmpty(),
                why = o.str("why").orEmpty(), source = o.str("source") ?: "today", capture = o.str("capture"),
                transport = Transport.entries.firstOrNull { it.name == o.str("transport") } ?: Transport.PHONE_CHANGE,
                status = ChangeStatus.entries.firstOrNull { it.name == o.str("status") } ?: ChangeStatus.UNSENT,
                note = o.str("note"), queued = o.bool("queued") == true,
            )
        }
    }
}

/** 21/3.8 What the phone says about its own waiting changes, in the prompts that carry the working set. */
object PhoneChangeText {
    const val MAX_SHOWN = 6

    fun describe(c: PhoneChange, describe: (Long) -> String): String {
        val what = "“${c.target.title.replace('\n', ' ').take(60)}”"
        return when (c.kind) {
            ChangeKind.DONE -> "marked $what done"; ChangeKind.SKIPPED -> "marked $what skipped"; ChangeKind.PARTIAL -> "marked $what partly done"; ChangeKind.MISSED -> "marked $what missed"
            ChangeKind.ACK_STEP -> "answered the reminder about $what"; ChangeKind.CANCEL_STEP -> "cancelled the step for $what"
            ChangeKind.LATER -> "moved $what to ${c.untilMs?.let(describe) ?: "later"}"; ChangeKind.WORKING_ON_IT -> "is working on $what"
            ChangeKind.REMIND -> "a new reminder $what" + (c.long(PhoneChange.AT)?.let { " at ${describe(it)}" } ?: ""); ChangeKind.FOLLOW_UP -> "will be reminded again about $what"
            ChangeKind.RAISED -> "was asked about $what (${c.values[PhoneChange.ANSWER]})"; ChangeKind.JOURNAL -> "a journal entry"
            ChangeKind.NOTE, ChangeKind.REORG -> c.values[PhoneChange.OP]?.let { op -> "asked Gemini to ${com.kbhatiya999.jarvis.core.memory.ReorgRequest.Op.parse(op)?.title?.lowercase() ?: op} $what" } ?: "a note"
            ChangeKind.TIMED_REMINDER -> "a timed reminder $what"; ChangeKind.HIDE -> "hid $what"; ChangeKind.WITHDRAW -> "withdrew changes"
            ChangeKind.SPOKE -> "raised $what (${c.values[PhoneChange.REACTION]})"; ChangeKind.LAPSED -> "the step about $what lapsed"
        }
    }

    /** "Changed on this phone, not yet applied by Gemini: ..." or null when nothing waits. Private items are left out when [privateAllowed] is false. */
    fun line(log: List<PhoneChange>, describe: (Long) -> String, privateAllowed: Boolean): String? {
        val waiting = log.filter { it.waiting && it.kind != ChangeKind.WITHDRAW && (privateAllowed || it.target.visibility == "normal") }.sortedBy { it.at }
        if (waiting.isEmpty()) return null
        val shown = waiting.takeLast(MAX_SHOWN).joinToString("; ") { describe(it, describe) }
        return "Changed on this phone, not yet applied by Gemini: $shown" + if (waiting.size > MAX_SHOWN) " (and ${waiting.size - MAX_SHOWN} more)" else ""
    }
}
