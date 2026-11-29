package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.Hit
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.core.memory.local.Capture
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The tools of the edit lane: a model reads one request into one of these, and the phone writes. Their names are what the model sees. */
object EditTools {
    const val POSTPONE = "postpone"
    const val MARK = "mark"
    const val REMIND = "remind"
    const val CANCEL_TALK = "cancel_talk"
    const val OFFLOAD = "offload"
    const val JOURNAL = "journal"
    const val SHOW_SCREEN = "show_screen"
    const val NOTE = "note"

    val postpone = ToolDef(
        POSTPONE,
        "Move something already planned (a reminder, a check-in, a talk about a want) to a later time: the user said later, tomorrow, a new time, or not now. Use an id from CANDIDATES.",
        toolSchema(
            Triple("id", "The id of the item, from CANDIDATES.", true),
            Triple("until", "The new local time, as YYYY-MM-DDTHH:MM, worked out from the current local time.", true),
            Triple("reason", "Their words, in short.", true),
        ),
    )
    val mark = ToolDef(
        MARK,
        "Record how something went, only when the user says so: done, partial, missed or skipped. Use an id from CANDIDATES.",
        toolSchema(
            Triple("id", "The id of the item, from CANDIDATES.", true),
            Triple("outcome", "done, partial, missed or skipped.", true),
            Triple("note", "Their words, in short.", true),
        ),
    )
    val remind = ToolDef(
        REMIND,
        "Plan a reminder: the user wants to be reminded of something at a time (\"remind me at 6 to call Mom\"), or something they said should come back at a time. If it is an item in CANDIDATES, pass its id as about; otherwise leave about out and the phone files a task.",
        toolSchema(
            Triple("text", "What to remind them of, in their words.", true),
            Triple("at", "When, local time, as YYYY-MM-DDTHH:MM.", true),
            Triple("about", "The id from CANDIDATES this is about, if any.", false),
        ),
    )
    val cancelTalk = ToolDef(
        CANCEL_TALK,
        "Cancel a planned reminder or check-in (the item itself stays). Use an id from CANDIDATES.",
        toolSchema(Triple("id", "The id of the item, from CANDIDATES.", true)),
    )
    val offload = ToolDef(
        OFFLOAD,
        "Hand the request to the Gemini app because it needs searching widely or thinking long. Call it alone.",
        toolSchema(Triple("reason", "One line: why this needs the deep side.", true)),
    )

    val note = ToolDef(
        NOTE,
        "The user is telling you something new that is worth keeping: it is not a change to an item in CANDIDATES, not a question and not small talk. Their words are kept and the deep side files them, whatever kind of thing it is. Never use mark for it. Call it alone.",
        toolSchema(Triple("why", "One line, in your own words: what they want kept.", true)),
    )

    val journal = ToolDef(
        JOURNAL,
        "Keep something in their journal: they said journal (\"journal: ...\", \"note in my journal ...\"), or they are telling you how their day went or how they feel and want it written down, not acted on. Pass their own words, without the word journal.",
        toolSchema(
            Triple("text", "What to keep, in their own words.", true),
            Triple("mood", "How they feel in a few words separated by commas, only if they said so.", false),
        ),
    )
    val showScreen = ToolDef(
        SHOW_SCREEN,
        "They ask to see a screen of the app (\"open the journal\", \"show today\", \"go to settings\", \"back to the chat\").",
        toolSchema(Triple("screen", "chat, today, journal or settings.", true)),
    )

    /** What the lane offers: the typed edits, the quiet the phone sets itself, the journal, a screen to show, and the way out. */
    val all = listOf(postpone, mark, remind, cancelTalk, PhoneTools.quietUntil, journal, showScreen, note, offload)
}

/** What the edit lane's one request decided. */
sealed interface EditPlan {
    /** No change: an answer in words (small talk, a question, or "which one?"). */
    data class Reply(val text: String) : EditPlan

    /** Changes to make, in the order the model gave them. */
    data class Act(val calls: List<ToolCall>) : EditPlan

    /** It needs the deep side. */
    data class Offload(val reason: String) : EditPlan

    /** Something new to keep (10/1.1): the words are saved as said and queued for Gemini to file; nothing is acted on here. */
    data class Note(val why: String) : EditPlan
}

/** One thing the user may mean: an id the phone can write to, what it is, what it is called, and when (a planned time or a due time). */
data class Candidate(val id: String, val kind: String, val title: String, val whenMs: Long?, val visibility: String = "normal")

/** The candidates for a request, found on the phone for free: what is planned, due or routine now, and what the phone's word search finds for the request. */
object EditCandidates {
    private const val MAX = 12
    private val NOT_ITEMS = setOf("chat", "waiting", "appointment", "hurdle")

    fun build(ws: WorkingSet?, hits: List<Hit>, privateAllowed: Boolean): List<Candidate> {
        val out = LinkedHashMap<String, Candidate>()
        fun add(c: Candidate) { if (c.title.isNotBlank() && (privateAllowed || c.visibility == "normal")) if (c.id !in out) out[c.id] = c }
        ws?.intentions?.forEach { add(Candidate(it.aboutId, "planned", it.about, it.dueMs, it.visibility)) }
        ws?.list("deadlines")?.forEach { o -> o.str("id")?.let { id -> add(Candidate(id, "deadline", o.str("title").orEmpty(), o.long("due_ms"), o.str("vis") ?: "normal")) } }
        ws?.list("routines")?.forEach { o -> o.str("id")?.let { id -> add(Candidate(id, "routine", o.str("title").orEmpty(), null, o.str("vis") ?: "normal")) } }
        for (h in hits) {
            val d = h.doc
            val id = d.id ?: continue
            if (d.kind in NOT_ITEMS) continue
            add(Candidate(id, if (d.kind == "said") "said" else d.kind, d.title.ifBlank { d.text }.take(90), d.time.takeIf { it > 0 }, d.visibility))
        }
        return out.values.take(MAX)
    }

    fun render(list: List<Candidate>, describe: (Long) -> String): String =
        list.joinToString("\n") { c -> "${c.id} | ${c.kind} | ${c.title.replace('\n', ' ').take(90)} | ${c.whenMs?.let(describe) ?: "-"}" }
}

/** One request, one model call, one decision. The model reads the words into tool calls; it never sees the graph and never writes Cypher. */
class EditLane(private val chat: ChatClient) {
    /** Asks [model] once with [system] (made by [SkillKit] for [Lane.EDIT]), the last few chat lines and the request. */
    suspend fun decide(model: ModelRef, system: String, history: List<ChatMessage>, request: String, timeoutMs: Long): EditPlan {
        val reply = chat.chat(model, listOf<ChatMessage>(ChatMessage.System(system)) + history + ChatMessage.User(request), EditTools.all, timeoutMs)
        val calls = reply.toolCalls
        if (calls.isEmpty()) return EditPlan.Reply(reply.text?.trim().orEmpty().ifEmpty { "I did not catch that: could you say it again?" })
        calls.firstOrNull { it.name == EditTools.NOTE }?.let { return EditPlan.Note(PhoneTools.arg(it, "why").ifEmpty { "kept as said" }) }
        calls.firstOrNull { it.name == EditTools.OFFLOAD }?.let { return EditPlan.Offload(PhoneTools.arg(it, "reason").ifEmpty { "needs the deep side" }) }
        return EditPlan.Act(calls)
    }

    companion object {
        /** The profile as one line for the prompt (what [SkillRuntime] writes too). */
        fun profileText(p: Map<String, String>): String {
            if (p.isEmpty()) return ""
            val pron = listOfNotNull(p["pronoun_subject"], p["pronoun_object"], p["pronoun_possessive"]).joinToString("/")
            return listOfNotNull(
                p["name"]?.let { "name $it" }, pron.takeIf { it.isNotEmpty() }?.let { "pronouns $it" },
                p["timezone"]?.let { "timezone $it" }, p["language"]?.let { "language $it" },
            ).joinToString("; ")
        }
    }
}

/**
 * Makes the changes the edit lane asked for, with the skill's own write shapes ([Templates]): the statement is sent now, and kept in the [queue] when the memory cannot be reached, so it is
 * sent when it can be (the ids are fixed, so a copy that already landed is refused by the unique ids and counts as sent). Nothing is reported as done unless the memory said so or it is waiting
 * in the queue, and then the answer says that.
 */
class EditWrites(
    private val graph: GraphStore,
    private val queue: WriteQueue,
    private val clock: AgentClock,
    private val now: () -> Long,
    private val tz: String,
) {
    /** What a call came to: [text] for the person; [planned] is the step now planned (the cache is patched with it); [cancelled] the item whose step ended. */
    data class Applied(
        val text: String, val ok: Boolean, val queued: Boolean = false, val planned: Intention? = null, val cancelled: String? = null,
        /** An item and how it went (done, skipped, ...): the cache shows it at once. */
        val reported: Pair<String, String>? = null,
    )

    private val sender = TemplateSender(graph, queue, now)

    private suspend fun send(b: Templates.Bound, kind: String) = sender.send(b, kind)

    private fun later(text: String, queued: Boolean) = if (queued) "$text It is saved on the phone and reaches your memory when the connection is back." else text
    private fun title(c: Candidate) = "“${c.title}”"
    private fun nothing(c: Candidate) = Applied("I could not find ${title(c)} in your memory to change, so nothing was changed.", ok = false)

    suspend fun apply(call: ToolCall, byId: Map<String, Candidate>, intentions: List<Intention>, capture: suspend () -> String?): Applied = try {
        when (call.name) {
            EditTools.POSTPONE -> postpone(call, byId, intentions)
            EditTools.MARK -> mark(call, byId, intentions)
            EditTools.REMIND -> remind(call, byId, capture)
            EditTools.CANCEL_TALK -> cancel(call, byId)
            else -> Applied("I do not know how to ${call.name}.", ok = false)
        }
    } catch (e: TemplateSender.Refused) {
        Applied("Your memory refused that change (${e.why.take(120)}), so nothing was changed.", ok = false)
    } catch (e: IllegalArgumentException) {
        Applied("I could not make that change: ${e.message}.", ok = false)
    }

    private fun candidate(call: ToolCall, byId: Map<String, Candidate>, arg: String = "id"): Candidate? = byId[PhoneTools.arg(call, arg)]

    private companion object {
        /** How an item went when the reminder about it is over. */
        val ENDS_STEP = setOf("done", "skipped")
    }

    private fun timeOf(local: String): Long {
        val at = clock.parseLocal(local) ?: throw IllegalArgumentException("I could not read the time “$local”")
        require(at > now()) { "${clock.describe(at)} has already passed" }
        return at
    }

    private suspend fun postpone(call: ToolCall, byId: Map<String, Candidate>, intentions: List<Intention>): Applied {
        val c = candidate(call, byId) ?: return Applied("I could not tell which item you mean. Which one?", ok = false)
        // A tap on Today gives the time itself (until_ms, never offered to a model); words give a local time to read.
        val given = (call.arguments["until_ms"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        val at = if (given != null) given.also { require(it > now()) { "${clock.describe(it)} has already passed" } } else timeOf(PhoneTools.arg(call, "until"))
        val action = intentions.firstOrNull { it.aboutId == c.id }?.action ?: "check-in"
        val what = PhoneTools.arg(call, "reason").ifEmpty { "moved at your request" }
        val b = Templates.bind(SkillParts.SHAPE_POSTPONE, tz, "phone-skill", mapOf("want" to c.id, "action" to action, "what" to what), atMs = at)
        return when (send(b, "edit")) {
            TemplateSender.Sent.NOTHING_MATCHED -> nothing(c)
            TemplateSender.Sent.OK, TemplateSender.Sent.QUEUED -> {
                val queued = queue.items().any { it.id == b.ids.single() }
                Applied(later("Moved ${title(c)} to ${clock.describe(at)}.", queued), ok = true, queued = queued, planned = Intention(c.id, c.title, at, action, what, b.ids.single(), c.visibility, "phone-skill"))
            }
        }
    }

    /**
     * Records how an item went. When it is done or skipped and it has a step planned (a reminder, a check-in), that step ends too: a reminder about something already done must not be raised.
     * If the memory refuses only the second write, the result stands and the step is left (the text does not claim it was cancelled).
     */
    private suspend fun mark(call: ToolCall, byId: Map<String, Candidate>, intentions: List<Intention>): Applied {
        val c = candidate(call, byId) ?: return Applied("I could not tell which item you mean. Which one?", ok = false)
        val outcome = PhoneTools.arg(call, "outcome").lowercase()
        require(outcome in setOf("done", "partial", "missed", "skipped")) { "“$outcome” is not done, partial, missed or skipped" }
        val b = Templates.bind(SkillParts.SHAPE_RESULT, tz, "phone-skill", mapOf("want" to c.id, "outcome" to outcome, "note" to PhoneTools.arg(call, "note").ifEmpty { outcome }))
        val first = send(b, "edit")
        if (first == TemplateSender.Sent.NOTHING_MATCHED) return nothing(c)
        var queued = first == TemplateSender.Sent.QUEUED
        var cancelled: String? = null
        if (outcome in ENDS_STEP && intentions.any { it.aboutId == c.id }) {
            val end = Templates.bind(SkillParts.SHAPE_CANCEL_TALK, tz, "phone-skill", mapOf("want" to c.id))
            try {
                when (send(end, "edit")) {
                    TemplateSender.Sent.OK -> cancelled = c.id
                    TemplateSender.Sent.QUEUED -> { queued = true; cancelled = c.id }
                    TemplateSender.Sent.NOTHING_MATCHED -> {}
                }
            } catch (e: TemplateSender.Refused) {
                // the result is written; the step stays
            }
        }
        val said = "Marked ${title(c)} as $outcome" + (if (cancelled != null) " and ended its reminder." else ".")
        return Applied(later(said, queued), ok = true, queued = queued, cancelled = cancelled, reported = c.id to outcome)
    }

    private suspend fun cancel(call: ToolCall, byId: Map<String, Candidate>): Applied {
        val c = candidate(call, byId) ?: return Applied("I could not tell which item you mean. Which one?", ok = false)
        val b = Templates.bind(SkillParts.SHAPE_CANCEL_TALK, tz, "phone-skill", mapOf("want" to c.id))
        return when (send(b, "edit")) {
            TemplateSender.Sent.NOTHING_MATCHED -> nothing(c)
            TemplateSender.Sent.OK -> Applied("Cancelled the planned step for ${title(c)}.", ok = true, cancelled = c.id)
            TemplateSender.Sent.QUEUED -> Applied(later("Cancelled the planned step for ${title(c)}.", true), ok = true, queued = true, cancelled = c.id)
        }
    }

    /** A reminder: a step on an item that exists, or a Task in the inbox (from the user's words) and a step on that. */
    private suspend fun remind(call: ToolCall, byId: Map<String, Candidate>, capture: suspend () -> String?): Applied {
        val text = PhoneTools.arg(call, "text")
        require(text.isNotEmpty()) { "what should I remind you about" }
        val at = timeOf(PhoneTools.arg(call, "at"))
        val about = byId[PhoneTools.arg(call, "about")]
        var queued = false
        val want: String
        val shown: String
        val visibility: String
        if (about != null && about.kind != "said") {
            want = about.id; shown = about.title; visibility = about.visibility
        } else {
            val event = about?.id ?: capture() ?: throw IllegalArgumentException("your words could not be saved first")
            val b = Templates.bind(SkillParts.SHAPE_FILE_INBOX, tz, "phone-skill", mapOf("event" to event, "title" to text.take(200)))
            when (send(b, "edit")) {
                TemplateSender.Sent.NOTHING_MATCHED -> return Applied("I could not file that reminder (your words were not found in memory), so nothing was changed.", ok = false)
                TemplateSender.Sent.QUEUED -> queued = true
                TemplateSender.Sent.OK -> {}
            }
            want = b.ids.single(); shown = text; visibility = about?.visibility ?: "normal"
        }
        val b = Templates.bind(SkillParts.SHAPE_PLAN_STEP, tz, "phone-skill", mapOf("want" to want, "action" to "remind", "what" to text), atMs = at)
        when (send(b, "edit")) {
            TemplateSender.Sent.NOTHING_MATCHED -> return Applied("I could not plan that reminder (the item was not found in memory), so nothing was changed.", ok = false)
            TemplateSender.Sent.QUEUED -> queued = true
            TemplateSender.Sent.OK -> {}
        }
        return Applied(later("I will remind you at ${clock.describe(at)}: “${text.take(120)}”.", queued), ok = true, queued = queued, planned = Intention(want, shown, at, "remind", text, b.ids.single(), visibility, "phone-skill"))
    }
}

private fun kotlinx.serialization.json.JsonObject.str(k: String): String? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
private fun kotlinx.serialization.json.JsonObject.long(k: String): Long? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content?.toDoubleOrNull()?.toLong()
