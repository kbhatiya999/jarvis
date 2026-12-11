package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.Hit
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.QueuedWrite
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import com.kbhatiya999.jarvis.core.memory.local.SaidWords
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.ModelRef
import dev.freellm.ToolCall
import dev.freellm.ToolDef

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
    const val TRUTH = "truth"
    const val WORKING = "working_on_it"
    const val BRIEF = "brief"
    const val PLAN = "plan"
    const val REORGANISE = "reorganise"
    const val RIPPLE = "day_ripple"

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
        "Record how something went, only when the user says so: done, partial, missed or skipped. Use an id from CANDIDATES. what=reminder when they are only done with the reminder or talk Jarvis just raised (\"done\", \"ok\", \"got it\" to it): the item itself stays open; what=task when they say the thing itself is done, partial, missed or skipped (the default).",
        toolSchema(
            Triple("id", "The id of the item, from CANDIDATES.", true),
            Triple("outcome", "done, partial, missed or skipped.", true),
            Triple("note", "Their words, in short.", true),
            Triple("what", "reminder (done with the reminder or talk only) or task (the item itself, the default).", false),
            Triple("day", "Only when they say it went on another day: yesterday, a weekday name or YYYY-MM-DD within the last 7 days. Leave out for today.", false),
        ),
    )
    val remind = ToolDef(
        REMIND,
        "Plan a reminder: the user wants to be reminded of something at a time (\"remind me at 6 to call Mom\", \"I need to be ready by 6:00 PM\"), or something they said should come back at a time. The text must say what it is for (take it from the recent chat when they gave none, or ask). If it is an item in CANDIDATES, pass its id as about; otherwise leave about out and the phone files a task. Use due_kind=\"hard\" for firm deadlines or \"ready by [time]\" cutoffs.",
        toolSchema(
            Triple("text", "What to remind them of, in their words: what it is for, never only a time.", true),
            Triple("at", "When, local time, as YYYY-MM-DDTHH:MM.", true),
            Triple("about", "The id from CANDIDATES this is about, if any.", false),
            Triple("repeat_every_minutes", "Only when they want it to come back until it is done: minutes between reminders (5 or more).", false),
            Triple("repeat_times", "How many more times it comes back if nobody answers (0 to 8). Leave out for the usual urgency-scaled follow-up.", false),
            Triple("due_kind", "Optional: hard (for firm deadlines or \"ready by\" cutoffs) or soft.", false),
        ),
    )
    val workingOnIt = ToolDef(
        WORKING,
        "They say they are working on it (\"on it\", \"doing it now\", \"working on it\") in answer to what Jarvis just raised. The reminder is marked done and one check-in is planned a while later; the item itself stays open. Use an id from CANDIDATES.",
        toolSchema(
            Triple("id", "The id of the item, from CANDIDATES.", true),
            Triple("note", "Their words, in short.", false),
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

    /** 14/2.2: how things stand is read from the graph, never answered from the planned list. */
    val truth = ToolDef(
        TRUTH,
        "They ask how things stand, what to do, or what they told you/decided in the past: what is on today, what is due or overdue, how something is going, what they should do next, what they have forgotten, or anything from earlier conversations/notes not in CANDIDATES. Never answer this from CANDIDATES or missing context: the phone reads memory for it (including past kept words). Call it alone.",
        toolSchema(Triple("question", "Their question, in their words.", true)),
    )
    /** 14/7.1 A look at how things stand, run on the phone by kind (each with its own cooldown). */
    val brief = ToolDef(
        BRIEF,
        "They ask for a look at how things stand: \"brief me\", \"what is on today\", \"check in on me\". The phone reads the graph for it. kind: today (what is on today), checkin (a check-in on the few that matter) or brief (the full lap). force=true only when they say to run it again now. Call it alone.",
        toolSchema(
            Triple("kind", "today, checkin or brief.", true),
            Triple("force", "true only when they ask to run it again now or to refresh.", false),
        ),
    )
    /** 14/2.2: only the planned talks and reminders themselves are answered from the plan. */
    val plan = ToolDef(
        PLAN,
        "They ask about the planned talks or reminders themselves: what you will remind them of next, when you will speak up, what is planned. The phone lists the plan (a filtered list, not everything). Call it alone.",
        toolSchema(Triple("question", "Their question, in their words.", false)),
    )

    /** 40/6.1 A what-if about today's timing, answered by the phone itself from the day it worked out backwards from the anchors; nothing is changed. */
    val ripple = ToolDef(
        RIPPLE,
        "They ask what a delay or a different start would push today: \"if dinner prep runs late\", \"if I start the dishes at 7:30, what happens?\". The phone works it out from their fixed times and says it; nothing is changed. Call it alone.",
        toolSchema(
            Triple("what", "The thing, in their words (dishes, the meeting, dinner prep).", true),
            Triple("late_by", "How many minutes late it runs, when they said so.", false),
            Triple("to", "When it starts instead, 24-hour local time HH:MM, when they said so.", false),
        ),
    )

    val note = ToolDef(
        NOTE,
        "The user is telling you something new worth keeping, or asks to make a note or save a question/topic for Gemini (\"make a note\", \"note this\", \"save this for Gemini\"): it is not a change to an item in CANDIDATES and not small talk. Their words are kept and queued for Gemini to file or answer. Never use mark for it. Call it alone.",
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
        "They ask to see a screen of the app (\"open the journal\", \"show now\", \"open review\", \"go to settings\", \"back to the chat\").",
        toolSchema(Triple("screen", "chat, now, review, structure, journal or settings.", true)),
    )

    /** 31/5.5 They ask to end, pause, move, merge or convert something: this never changes anything, it opens the sheet that shows what would change and they tap to confirm. */
    val reorganise = ToolDef(
        REORGANISE,
        "They ask to end, retire, pause, resume, rename, move, merge or convert a project, area, routine or task, or to take such a change back. This changes nothing: it opens the Structure screen with the change ready and they tap to confirm. Use an id from CANDIDATES.",
        toolSchema(
            Triple("op", "terminate, retire, pause, resume, convert, move, merge_area, rename or undo.", true),
            Triple("id", "The id of the item, from CANDIDATES.", true),
            Triple("to", "pause: the date to pause until, YYYY-MM-DD. convert: Task, Routine or Project. move or merge_area: the area it goes to. rename: the new name.", false),
        ),
    )

    /** What the lane offers: the typed edits, the quiet the phone sets itself, the journal, a screen to show, and the way out. */
    val all = listOf(postpone, mark, remind, workingOnIt, cancelTalk, PhoneTools.quietUntil, journal, showScreen, reorganise, brief, truth, plan, ripple, note, offload)
}

/** What the edit lane's one request decided. */
sealed interface EditPlan {
    /** No change: an answer in words (small talk, a question, or "which one?"). */
    data class Reply(val text: String) : EditPlan

    /** Changes to make, in the order the model gave them. */
    data class Act(val calls: List<ToolCall>) : EditPlan

    /** It needs the deep side. */
    data class Offload(val reason: String) : EditPlan

    /** 14/7.1 A brief of [kind], run on the phone unless its cooldown has not passed (then the last one is shown); [force] ignores the cooldown. */
    data class Brief(val kind: Briefs.Kind, val force: Boolean) : EditPlan

    /** 14/2.2: a question about how things stand: the phone reads the graph for it (or hands it to Gemini), it is not answered from the planned list. */
    data class Truth(val question: String) : EditPlan

    /** 14/2.2: a question about the planned talks and reminders themselves, answered from the plan, labelled as the plan. */
    data object Plan : EditPlan

    /** 40/6.1 A what-if about today's timing: [what] runs [lateBy] minutes late or starts at [to] (HH:MM). The phone says what it pushes. */
    data class Ripple(val what: String, val lateBy: Int?, val to: String?) : EditPlan

    /** Something new to keep (10/1.1): the words are saved as said and queued for Gemini to file; nothing is acted on here. */
    data class Note(val why: String) : EditPlan
}

/** 14/2.2 The answer to "what is planned": the planned talks listed by the phone itself (no model words), labelled as a filtered plan and not as everything. */
object PlanAnswer {
    fun render(ws: WorkingSet?, describe: (Long) -> String, privateAllowed: Boolean = true): String {
        if (ws == null) return "I have not read your plan yet. Ask me how things stand and I will read your memory."
        val list = ws.intentions.filter { privateAllowed || it.visibility == "normal" }.sortedBy { it.dueMs }
        if (list.isEmpty()) return "Nothing is planned in my window (yesterday to two days ahead). That is only the plan, not everything: ask me how things stand and I will read your memory."
        return "Planned next (a filtered list the Gemini app prioritised, not everything):\n" +
            list.take(10).joinToString("\n") { "• ${describe(it.dueMs)}: ${it.action} about ${it.about}" + (if (it.reason.isNotBlank()) " (${it.reason})" else "") }
    }
}

/** One thing the user may mean: an id the phone can write to, what it is, what it is called, and when (a planned time or a due time). */
data class Candidate(
    val id: String,
    val kind: String,
    val title: String,
    val whenMs: Long?,
    val visibility: String = "normal",
    val dueMs: Long? = null,
    val dueKind: String? = null,
    val nudgeMs: Long? = null,
    val code: String? = null,
    val altCodes: List<String> = emptyList(),
)

/** The candidates for a request, found on the phone for free: what is planned, due or routine now, and what the phone's word search finds for the request. */
object EditCandidates {
    private const val MAX = 12
    private val NOT_ITEMS = setOf("chat", "waiting", "appointment", "hurdle")

    /** [justRaised] (14/4.1): the item Jarvis raised a moment ago comes first, labelled `just raised`: a bare "done" or "later" means it. */
    fun build(ws: WorkingSet?, hits: List<Hit>, privateAllowed: Boolean, justRaised: String? = null): List<Candidate> {
        val out = LinkedHashMap<String, Candidate>()
        fun add(c: Candidate) { if (c.title.isNotBlank() && (privateAllowed || c.visibility == "normal")) if (c.id !in out) out[c.id] = c }
        ws?.intentions?.forEach { add(Candidate(it.aboutId, "planned", it.about, it.dueMs, it.visibility, nudgeMs = it.dueMs)) }
        ws?.list("deadlines")?.forEach { o ->
            val id = o.str("id") ?: return@forEach
            val vis = o.str("vis") ?: "normal"
            if (!privateAllowed && vis != "normal") return@forEach
            val dueMs = o.long("due_ms")
            val dueKind = if (o.bool("hard") == true) "hard" else if (dueMs != null) "soft" else null
            val nudgeMs = o.long("nudge_ms")
            val code = o.str("code")?.takeIf { it.isNotBlank() }
            val altCodes = o.strList("alt_codes")
            val existing = out[id]
            if (existing != null) {
                out[id] = existing.copy(
                    dueMs = existing.dueMs ?: dueMs,
                    dueKind = existing.dueKind ?: dueKind,
                    nudgeMs = existing.nudgeMs ?: nudgeMs,
                    code = existing.code ?: code,
                    altCodes = existing.altCodes.ifEmpty { altCodes },
                )
            } else {
                add(Candidate(id, "deadline", o.str("title").orEmpty(), dueMs, vis, dueMs = dueMs, dueKind = dueKind, nudgeMs = nudgeMs, code = code, altCodes = altCodes))
            }
        }
        ws?.list("routines")?.forEach { o ->
            val id = o.str("id") ?: return@forEach
            val vis = o.str("vis") ?: "normal"
            if (!privateAllowed && vis != "normal") return@forEach
            val code = o.str("code")?.takeIf { it.isNotBlank() }
            val altCodes = o.strList("alt_codes")
            val existing = out[id]
            if (existing != null) {
                out[id] = existing.copy(
                    code = existing.code ?: code,
                    altCodes = existing.altCodes.ifEmpty { altCodes },
                )
            } else {
                add(Candidate(id, "routine", o.str("title").orEmpty(), null, vis, code = code, altCodes = altCodes))
            }
        }
        for (h in hits) {
            val d = h.doc
            val id = d.id ?: continue
            if (d.kind in NOT_ITEMS) continue
            add(Candidate(id, if (d.kind == "said") "said" else d.kind, d.title.ifBlank { d.text }.take(90), d.time.takeIf { it > 0 }, d.visibility))
        }
        val first = justRaised?.let { id ->
            val c = out.remove(id) ?: ws?.intentions?.firstOrNull { it.aboutId == id }?.let {
                Candidate(id, "just raised", it.about, it.dueMs, it.visibility, nudgeMs = it.dueMs)
            }?.takeIf { privateAllowed || it.visibility == "normal" }
            c?.copy(kind = "just raised")
        }
        return (listOfNotNull(first) + out.values).take(MAX)
    }

    fun render(list: List<Candidate>, describe: (Long) -> String): String =
        list.joinToString("\n") { c ->
            val timing = when {
                c.nudgeMs != null && c.dueMs != null ->
                    "nudge ${describe(c.nudgeMs)}, ${if (c.dueKind == "hard") "due (firm)" else "target"} ${describe(c.dueMs)}"
                c.nudgeMs != null ->
                    "nudge ${describe(c.nudgeMs)}"
                c.dueMs != null ->
                    "${if (c.dueKind == "hard") "due (firm)" else if (c.dueKind == "soft") "target" else "due"} ${describe(c.dueMs)}"
                else ->
                    c.whenMs?.let(describe) ?: "-"
            }
            val codePart = c.code?.takeIf { it.isNotBlank() }?.let { " [$it] |" } ?: ""
            "${c.id} |$codePart ${c.kind} | ${c.title.replace('\n', ' ').take(90)} | $timing"
        }
}

/** One request, one model call, one decision. The model reads the words into tool calls; it never sees the graph and never writes Cypher. */
class EditLane(private val chat: ChatClient) {
    /** Asks [model] once with [system] (made by [SkillKit] for [Lane.EDIT]), the last few chat lines and the request. */
    suspend fun decide(model: ModelRef, system: String, history: List<ChatMessage>, request: String, timeoutMs: Long, search: (suspend (String) -> String)? = null): EditPlan {
        val base = listOf<ChatMessage>(ChatMessage.System(system)) + history + ChatMessage.User(request)
        var reply = chat.chat(model, base, if (search != null) EditTools.all + PhoneTools.searchHere else EditTools.all, timeoutMs)
        // 14/6.2 One extra round: when the item they mean is not among the candidates the model may look (the phone's own word search, free), then it reads, asks or hands it over. Never more than one.
        if (search != null && reply.toolCalls.any { it.name == PhoneTools.SEARCH_HERE }) {
            val more = base.toMutableList<ChatMessage>()
            more += ChatMessage.Assistant(reply.text, reply.toolCalls)
            for (c in reply.toolCalls) more += ChatMessage.ToolResult(c.id, c.name, if (c.name == PhoneTools.SEARCH_HERE) search(PhoneTools.arg(c, "words")) else "Not run: look first, then answer again.")
            reply = chat.chat(model, more, EditTools.all, timeoutMs)
        }
        val calls = reply.toolCalls.filter { it.name != PhoneTools.SEARCH_HERE } // a second look is not run: it answers now
        if (calls.isEmpty()) return EditPlan.Reply(reply.text?.trim().orEmpty().ifEmpty { "I did not catch that: could you say it again?" })
        calls.firstOrNull { it.name == EditTools.NOTE }?.let { return EditPlan.Note(PhoneTools.arg(it, "why").ifEmpty { "kept as said" }) }
        calls.firstOrNull { it.name == EditTools.OFFLOAD }?.let { return EditPlan.Offload(PhoneTools.arg(it, "reason").ifEmpty { "needs the deep side" }) }
        calls.firstOrNull { it.name == EditTools.BRIEF }?.let { return EditPlan.Brief(Briefs.Kind.of(PhoneTools.arg(it, "kind")) ?: Briefs.Kind.BRIEF, PhoneTools.arg(it, "force").equals("true", ignoreCase = true)) }
        calls.firstOrNull { it.name == EditTools.TRUTH }?.let { return EditPlan.Truth(PhoneTools.arg(it, "question").ifEmpty { request }) }
        calls.firstOrNull { it.name == EditTools.RIPPLE }?.let { return EditPlan.Ripple(PhoneTools.arg(it, "what"), PhoneTools.arg(it, "late_by").trim().toIntOrNull(), PhoneTools.arg(it, "to").ifBlank { null }) }
        if (calls.any { it.name == EditTools.PLAN }) return EditPlan.Plan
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
    /** 14/5.3 How long after "I'm working on it" the check-in comes, and how a time is moved out of quiet hours. */
    private val workingGapMs: Long = ReminderFollowUp.WORKING_GAP_MIN * 60_000L,
    private val shift: (Long) -> Long = { it },
) : EditSink {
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

    override suspend fun apply(call: ToolCall, byId: Map<String, Candidate>, intentions: List<Intention>, capture: suspend () -> String?): Applied = try {
        when (call.name) {
            EditTools.POSTPONE -> postpone(call, byId, intentions)
            EditTools.MARK -> mark(call, byId, intentions)
            EditTools.REMIND -> remind(call, byId, capture)
            EditTools.WORKING -> workingOnIt(call, byId, intentions)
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
        val b = Templates.bind(SkillParts.SHAPE_POSTPONE, tz, "phone-skill", mapOf("want" to c.id, "action" to action, "what" to what, "fit" to "anywhere"), atMs = at)
        val sent = send(b, "edit")
        return when (sent) {
            TemplateSender.Sent.NOTHING_MATCHED -> nothing(c)
            TemplateSender.Sent.OK, TemplateSender.Sent.QUEUED -> {
                val queued = sent == TemplateSender.Sent.QUEUED
                Applied(later("Moved ${title(c)} to ${clock.describe(at)}.", queued), ok = true, queued = queued, planned = Intention(c.id, c.title, at, action, what, "want:${c.id}", c.visibility, "phone-skill"))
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
        // 14/4.2 done with the reminder (the planned step) is not the task done: the step is answered and the item stays open until the person says it is done.
        if (PhoneTools.arg(call, "what").lowercase() == "reminder") return ackReminder(c)
        require(outcome in setOf("done", "partial", "missed", "skipped")) { "“$outcome” is not done, partial, missed or skipped" }
        // 31/4.2 without the inbox wall a result is written by the phone's own shape, which is for today: another day goes to Gemini, which has the shape for it
        if (PhoneTools.arg(call, "day").lowercase().let { it.isNotEmpty() && it != "today" }) return Applied("I can only write today's result from here: tell Gemini which day it was.", ok = false)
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

    /** 14/4.2 The person is done with the reminder or talk about [c]: its planned step is marked `acted` and the item stays as it is; the reply names the item and asks about the task itself. */
    private suspend fun ackReminder(c: Candidate): Applied {
        val b = Templates.bind(SkillParts.SHAPE_ACK_TALK, tz, "phone-skill", mapOf("want" to c.id))
        val sent = send(b, "edit")
        if (sent == TemplateSender.Sent.NOTHING_MATCHED) return nothing(c)
        val queued = sent == TemplateSender.Sent.QUEUED
        return Applied(
            later("Marked the reminder about ${title(c)} as done. ${title(c)} itself stays open: tell me when it is done. Say \"remind me again in 10 minutes\" to bring the reminder back.", queued),
            ok = true, queued = queued, cancelled = c.id,
        )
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
        // 14/5.1 a reminder always says what it is for: "remind me in 5 minutes" alone is asked about, and nothing is planned.
        if (ReminderFollowUp.subjectless(text)) return Applied("Remind you about what? Tell me what it is for and I will set it.", ok = false)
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
        val b = Templates.bind(SkillParts.SHAPE_PLAN_STEP, tz, "phone-skill", mapOf("want" to want, "action" to "remind", "what" to text, "fit" to "anywhere"), atMs = at)
        when (send(b, "edit")) {
            TemplateSender.Sent.NOTHING_MATCHED -> return Applied("I could not plan that reminder (the item was not found in memory), so nothing was changed.", ok = false)
            TemplateSender.Sent.QUEUED -> queued = true
            TemplateSender.Sent.OK -> {}
        }
        val cutoffMs = about?.dueMs ?: at
        val isHard = PhoneTools.arg(call, "due_kind").equals("hard", ignoreCase = true) ||
            about?.dueKind == "hard" ||
            ReminderFollowUp.isReadyByText(text)
        // 70/1 Urgency-scaled cadence from T_remaining = cutoff - now when repeat_* omitted, clamped to cutoff.
        val (every, left) = ReminderFollowUp.repeatOf(
            PhoneTools.arg(call, "repeat_every_minutes").ifEmpty { null },
            PhoneTools.arg(call, "repeat_times").ifEmpty { null },
            cutoffMs = cutoffMs,
            nowMs = now(),
        )
        val rep = Templates.bind(SkillParts.SHAPE_SET_REPEAT, tz, "phone-skill", mapOf("want" to want, "every" to every, "left" to left))
        if (send(rep, "edit") == TemplateSender.Sent.QUEUED) queued = true
        val again = ReminderFollowUp.confirmationSuffix(every, left, clock.describe(cutoffMs), isHard)
        return Applied(later("I will remind you at ${clock.describe(at)}: “${text.take(120)}”.$again", queued), ok = true, queued = queued, planned = Intention(want, shown, at, "remind", text, "want:$want", visibility, "phone-skill", windowEndMs = cutoffMs))
    }

    /**
     * 14/5.3 "I'm working on it": the step Jarvis just raised is marked done (`shape.ackTalk`, the item stays open) and one check-in is planned [workingGapMs] later, out of quiet hours. The reminder's own
     * repeat is left as it was.
     */
    private suspend fun workingOnIt(call: ToolCall, byId: Map<String, Candidate>, intentions: List<Intention>): Applied {
        val c = candidate(call, byId) ?: return Applied("I could not tell which item you mean. Which one?", ok = false)
        val ack = Templates.bind(SkillParts.SHAPE_ACK_TALK, tz, "phone-skill", mapOf("want" to c.id))
        val first = send(ack, "edit")
        if (first == TemplateSender.Sent.NOTHING_MATCHED) return nothing(c)
        var queued = first == TemplateSender.Sent.QUEUED
        val at = shift(now() + workingGapMs.coerceAtLeast(60_000L))
        val what = "they said they are working on it" + PhoneTools.arg(call, "note").takeIf { it.isNotEmpty() }?.let { ": ${it.take(120)}" }.orEmpty()
        val b = Templates.bind(SkillParts.SHAPE_PLAN_STEP, tz, "phone-skill", mapOf("want" to c.id, "action" to "check-in", "what" to what, "fit" to "anywhere"), atMs = at)
        when (send(b, "edit")) {
            TemplateSender.Sent.NOTHING_MATCHED -> return Applied("Marked the reminder about ${title(c)} as done, but I could not plan the check-in (the item was not found), so nobody will ask later.", ok = true, queued = queued, cancelled = c.id)
            TemplateSender.Sent.QUEUED -> queued = true
            TemplateSender.Sent.OK -> {}
        }
        return Applied(
            later("Good luck with ${title(c)}. I marked that reminder as done and will check in again at ${clock.describe(at)}.", queued),
            ok = true, queued = queued, planned = Intention(c.id, c.title, at, "check-in", what, "want:${c.id}", c.visibility, "phone-skill"),
        )
    }

    /**
     * 14/5.4 A reminder nobody answered is raised again: one more step planned at [atMs] and the item's repeat counter set to [repeatLeft]. Used by the phone itself when a talk ended unanswered
     * (not a model's call); the item and its visibility are given by the caller.
     */
    suspend fun followUp(want: String, title: String, visibility: String, what: String, atMs: Long, repeatEveryMin: Int, repeatLeft: Int, windowEndMs: Long? = null): Applied = try {
        val b = Templates.bind(SkillParts.SHAPE_PLAN_STEP, tz, "phone-skill", mapOf("want" to want, "action" to "remind", "what" to what, "fit" to "anywhere"), atMs = atMs)
        var queued = false
        when (send(b, "edit")) {
            TemplateSender.Sent.NOTHING_MATCHED -> return Applied("I could not plan the next reminder (the item was not found).", ok = false)
            TemplateSender.Sent.QUEUED -> queued = true
            TemplateSender.Sent.OK -> {}
        }
        val rep = Templates.bind(SkillParts.SHAPE_SET_REPEAT, tz, "phone-skill", mapOf("want" to want, "every" to repeatEveryMin, "left" to repeatLeft))
        if (send(rep, "edit") == TemplateSender.Sent.QUEUED) queued = true
        Applied("I will remind you again at ${clock.describe(atMs)}: “${title.take(120)}”.", ok = true, queued = queued, planned = Intention(want, title, atMs, "remind", what, "want:$want", visibility, "phone-skill", windowEndMs = windowEndMs))
    } catch (e: TemplateSender.Refused) {
        Applied("Your memory refused that change (${e.why.take(120)}), so nothing was changed.", ok = false)
    }
}

private fun kotlinx.serialization.json.JsonObject.str(k: String): String? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content
private fun kotlinx.serialization.json.JsonObject.long(k: String): Long? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.content?.toDoubleOrNull()?.toLong()
private fun kotlinx.serialization.json.JsonObject.bool(k: String): Boolean? = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it !is kotlinx.serialization.json.JsonNull }?.booleanOrNull
private fun kotlinx.serialization.json.JsonObject.strList(k: String): List<String> = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p !is JsonNull }?.contentOrNull?.takeIf { s -> s.isNotBlank() } }.orEmpty()
