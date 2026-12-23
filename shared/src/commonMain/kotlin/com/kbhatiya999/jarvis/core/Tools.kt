package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.Source
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Functions Gemini may call during a conversation. Main thread only. */
class Tools internal constructor(private val jarvis: Jarvis) : VoiceTools {
    /** What the voice model may call. Read when a session starts: `consult_mind` (16/4.2) is offered only once the memory feature is switched on. */
    override val declarations: JsonArray
        get() = JsonArray(listOf(JsonObject(mapOf("functionDeclarations" to JsonArray(functions() + memoryFunctions())))))

    internal fun memoryFunctions(enabled: Boolean = jarvis.memory.enabled): List<JsonObject> = if (!enabled) emptyList() else listOf(
        fn(QUICK_CAPTURE, "Save a task, thought, note, follow-up, shopping list (e.g. \"milk, bread, glue\" adds items to the checklist note), family request (e.g. \"ask Didi...\" keeps as waiting-for, never sends), or question for Gemini immediately in the user's words (<1s inbox queue)—including mid-conversation whenever they say \"make a note\", \"note this\", \"save this for Gemini\", or \"I'll ask Gemini about this\".",
            "text" to "What to capture, in the user's own words."),
        fn(MARK, "Mark an active task, routine, or prerequisite done, skipped, partial, missed, or working_on_it.",
            "item" to "Title or id of the item.",
            "outcome" to "done, skipped, partial, missed, or working_on_it.",
            "what" to "Optional: reminder (done only with the reminder) or task (default).", optional = setOf("what")),
        fn(REMIND, "Plan a reminder for something at a specific local time (backed by unified memory + alarm). Use due_kind=\"hard\" for firm deadlines or \"ready by [time]\" cutoffs.",
            "text" to "What to remind them about.",
            "at" to "When, local time YYYY-MM-DDTHH:MM.",
            "about" to "Optional title or id of an existing item.",
            "due_kind" to "Optional: hard (firm deadline / ready-by cutoff) or soft.", optional = setOf("about", "due_kind")),
        fn(POSTPONE, "Move a planned reminder, check-in, or task nudge to a later time.",
            "item" to "Title or id of the item.",
            "until" to "New local time YYYY-MM-DDTHH:MM.",
            "reason" to "Short reason.", optional = setOf("reason")),
        fn(CANCEL_REMINDER, "Cancel a planned reminder or check-in while keeping the item open.",
            "item" to "Title or id of the item."),
        fn(BLOCK_ITEM, "Record an obstacle/blocker stopping an item right now.",
            "item" to "Title or id of the blocked item.",
            "blocker" to "What is blocking it."),
        fn(NEXT_ACTIONS, "List top GTD Next Actions right now, optionally filtered by @context (desk, home, calls, errands, anywhere, or all). Use context=\"pending\" for \"What's pending?\" (top three that hurt if missed, then \"Want the rest?\") and context=\"pending_rest\" for the rest. With context=\"errands\", also reads back open shopping checklist items.",
            "context" to "all, pending, pending_rest, desk, home, calls, errands, or anywhere.", optional = setOf("context")),
        fn(WAITING_FOR, "List GTD Waiting For items or add a new waiting-for or owed item with an optional follow-up date.",
            "add" to "Optional item description to add; leave empty to list.",
            "person" to "Optional person/party waited on.",
            "follow_up" to "Optional follow-up date or time (e.g. Friday, tomorrow, in 3 days, 2026-12-28).", optional = setOf("add", "person", "follow_up")),
        fn(FUTURE_LOG, "List BuJo Future Log (Someday/Maybe) items or park a new item without a fake date.",
            "text" to "Optional item to park in Future log; leave empty to list.", optional = setOf("text")),
        fn(DAY_RIPPLE, "Answer a what-if timing question for today using fixed anchors (e.g. if dinner runs 20 minutes late or dishes start at 19:30).",
            "what" to "Anchor or task name.",
            "late_by" to "Optional minutes late.",
            "to" to "Optional new start time HH:MM.", optional = setOf("late_by", "to")),
        fn(READINESS_CHECK, "Check next anchor, free window, open prerequisites (DEPENDS_ON), and remaining routines right now."),
        fn(PLANNING_CANDIDATES, "Read today's free slots, resolved time bands (morning/afternoon/evening/night), open routines with any hurdles/ways, current today picks, week candidates, active project next tasks, and stalled projects.",
            "filter" to "Optional: today, week, stalled, or all (default).", optional = setOf("filter")),
        fn(SET_HORIZON, "Move a task or project to a horizon (today, week, month, or future) and optional approximate time band (morning, afternoon, evening, or night). Updates the phone immediately and syncs to memory.",
            "item" to "Title or id of the item.",
            "horizon" to "today, week, month, or future.",
            "band" to "Optional approximate time band: morning, afternoon, evening, or night.", optional = setOf("band")),
        fn(SET_ITEM_FIELD, "Apply deterministic single-node fields (`essential`, `win_start`, `win_end`, `prep_lead_min`, clean `due_at`, `horizon`, `status`) or switch today's `day_mode` (`office`, `wfh`, `weekend`) directly in Neo4j in <1s via Tiered inboxWall (no Chrome needed).",
            "item" to "Title, code, or id of the item (omit when only setting day_mode).",
            "essential" to "Optional: true or false.",
            "win_start" to "Optional routine start time HH:MM (24h).",
            "win_end" to "Optional routine end time HH:MM (24h).",
            "prep_lead_min" to "Optional prep lead minutes integer.",
            "due_at" to "Optional due time YYYY-MM-DDTHH:MM.",
            "horizon" to "Optional horizon: today, week, month, or future.",
            "status" to "Optional status: done, active, or waiting.",
            "day_mode" to "Optional today's Day Mode: office, wfh, or weekend.",
            optional = setOf("item", "essential", "win_start", "win_end", "prep_lead_min", "due_at", "horizon", "status", "day_mode")),
        fn(CONSULT_MIND, "Ask the deeper background mind for memory queries or multi-item plan changes that are not covered by the direct tools above. You keep talking while it thinks: never wait in silence (say a few words such as \"let me check\"). Nothing is saved during a talk unless the direct tools or Gemini file it, so never say something was saved unless its note says so.",
            "about" to "What they asked or said, in their words.",
            "kind" to "question (they asked and wait for the answer) or note (they told or decided something).",
            behavior = "NON_BLOCKING"),
        fn(READ_BACK, "Summarize proposed memory changes from a long talk for confirmation before ending (skip for short captures or direct actions).",
            behavior = "NON_BLOCKING"),
        fn(HAND_TO_GEMINI, "Hand a deep topic, an ATTENTION COACH concrete fix, or a spoken queue-processing request (\"process my queue\", \"hand over the queue\", \"file my queued items\") directly to Gemini (auto-launches and submits). A long talk by itself is not a reason to hand over. During an ATTENTION COACH pitch or explicit queue handover command, pass confirmed=\"true\" immediately. In general conversations, ask aloud first and pass confirmed=\"true\" only after they explicitly say yes or ask to open Gemini.",
            "topic" to "What they want to discuss, \"process my queue\", or their exact fix/decision values.",
            "confirmed" to "Set \"true\" when answering an ATTENTION COACH pitch, when they ask to process/hand over their queue, or after explicit user consent in general conversations. Set \"false\" / omit otherwise."),
        fn(GO_QUIET, "Stop proactive voice interruptions and nudges until a future local time (use for \"not now\" or \"stop for today\").",
            "until" to "Local time YYYY-MM-DDTHH:MM.",
            "reason" to "Short reason."),
        fn(SAVE_JOURNAL, "Save a journal reflection verbatim. Private unless the user explicitly asks for normal. A vault entry cannot be made by voice: it is written on the Journal screen.",
            "text" to "What to keep, in their own words.",
            "mood" to "Optional comma-separated mood words.",
            "visibility" to "private (default) or normal.", optional = setOf("mood", "visibility")),
        fn(SHOW_SCREEN, "Open a screen of the app or inspect a specific item (\"show calendar\", \"open review\", \"open TASK-12\").",
            "screen" to "calendar, lists, areas, chat, review, journal, settings, or item; or a page: day, week, month, needs you, a weekday, next, waiting, checklists, projects, resources, archive, horizons, in-tray.",
            "item" to "Optional item title or code (e.g. TASK-12) when opening an item.",
            "point" to "\"true\" to scroll to the item and highlight it on their list instead of opening it.", optional = setOf("item", "point")),
        fn(MOVE_APPOINTMENT, "Move an appointment to another date or time (\"move the dentist to Friday at 3\"). Task and deadline dates use set_item_field due_at instead.",
            "title" to "The appointment's title or a distinctive word of it.",
            "when" to "The new time, as YYYY-MM-DDTHH:MM, or their words if only a day or only a time changes."),
        fn(OFFER_CHOICES, "Show up to three tappable choices on their screen while you ask out loud. Their tap comes back to you as their answer.",
            "question" to "The question, short.",
            "options" to "Up to three short answers separated by |.",
            "recommended" to "Number of the one you recommend, 1 to 3.",
            "why" to "One short reason for it."),
    )

    private fun functions(): List<JsonObject> =
        listOf(
            fn("send_message", "Send a message to another person's Jarvis, which will pass it on to them.",
                "contact" to "Name of the contact.",
                "message" to "The message to deliver, written for the other person."),
            fn(SET_LISTEN_MODE, "Change how the phone listens for Jarvis (off, active, or hyper).",
                "mode" to "off, active or hyper."),
            fn(SET_PERSONA_PLUGIN, "Switch Jarvis's active persona plugin (e.g. \"turn on MJ mode\", \"Martin James mode\", \"turn off MJ mode\", \"default persona\", or \"switch persona to ...\").",
                "persona" to "Persona id, display name, or trigger phrase (e.g. 'mj', 'Martin James', 'default')."),
            fn(STAY_SILENT, "Say nothing when speech was not addressed to Jarvis (TV, other people, background noise)."),
            fn(SET_RANT_MODE, "Enter or exit Uninterrupted Long-Rant Mode. Pass active=\"true\" when the user says \"let me rant\", \"hold on, listen\", \"don't interrupt\", or \"long rant\"; stay silent and never cut them off until released.",
                "active" to "\"true\" to listen continuously without interrupting; \"false\" when they say \"done, process that\", \"over to you Jarvis\", or \"that's all\"."),
            fn(END_CONVERSATION, "End this conversation when the user is done (keep closing reply to 1-2 words max, e.g. \"Bye.\" or \"Off.\").",
                "reason" to "not_now when they declined a proactive talk; otherwise leave it out.", optional = setOf("reason")),
        )

    /** Runs a call and hands the result to [reply], possibly later (sending goes over the network). */
    fun call(name: String, args: JsonObject, reply: (JsonObject) -> Unit) = call(name, args, null, reply)

    /** As above; [talk] is the session's talk, which `consult_mind` gives the mind for context (16/4.2). */
    override fun call(name: String, args: JsonObject, talk: Talk?, reply: (JsonObject) -> Unit) {
        val startedAtMs = jarvis.platform.nowMillis()
        val words = talk?.turns?.lastOrNull { it.user.isNotBlank() }?.user
            ?: args.str("text").ifBlank { args.str("about") }.ifBlank { args.str("item") }
        run(name, args, talk) { out ->
            val err = (out["error"] as? JsonPrimitive)?.content
            val res = if (err != null) "error: $err" else "ok"
            jarvis.memory.logTurn(words, "voice", name, res, startedAtMs)
            reply(current(name, out))
        }
    }

    /**
     * 85/2.2 A result that changed something carries the new Now brief, so a long talk does not act on how things stood at its start.
     */
    private fun current(name: String, result: JsonObject): JsonObject {
        val brief = if (name in CHANGES_THINGS) jarvis.memory.voiceContext() else null
        return if (brief == null) result else JsonObject(result + ("now_brief" to JsonPrimitive(brief)))
    }

    private fun run(name: String, args: JsonObject, talk: Talk?, reply: (JsonObject) -> Unit) {
        when (name) {
            "send_message" -> sendMessage(args.str("contact"), args.str("message"), reply)
            QUICK_CAPTURE ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    val txt = args.str("text")
                    if (txt.isNotBlank()) jarvis.memory.markAttentionAction()
                    jarvis.memory.quickCaptureAsync(txt, Source.VOICE, failed = { reply(error(it)) }) { reply(ok(it)) }
                }
            MARK ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    jarvis.memory.voiceMark(args.str("item"), args.str("outcome"), args.str("what"), failed = { reply(error(it)) }) {
                        jarvis.memory.markAttentionAction()
                        reply(ok(it))
                    }
                }
            REMIND ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    jarvis.memory.voiceRemind(
                        args.str("text"),
                        args.str("at"),
                        args.str("about").ifBlank { null },
                        args.str("due_kind").ifBlank { null },
                        failed = { reply(error(it)) },
                    ) {
                        jarvis.memory.markAttentionAction()
                        reply(ok(it))
                    }
                }
            POSTPONE ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    jarvis.memory.voicePostpone(args.str("item"), args.str("until"), args.str("reason").ifBlank { null }, failed = { reply(error(it)) }) {
                        jarvis.memory.markAttentionAction()
                        reply(ok(it))
                    }
                }
            CANCEL_REMINDER ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    jarvis.memory.voiceCancelReminder(args.str("item"), failed = { reply(error(it)) }) {
                        jarvis.memory.markAttentionAction()
                        reply(ok(it))
                    }
                }
            BLOCK_ITEM ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    jarvis.memory.voiceBlock(args.str("item"), args.str("blocker"), failed = { reply(error(it)) }) {
                        jarvis.memory.markAttentionAction()
                        reply(ok(it))
                    }
                }
            NEXT_ACTIONS ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    val ctx = args.str("context").ifBlank { null }
                    val key = ctx?.trim()?.lowercase()?.removePrefix("@")
                    if (key == "pending" || key == "pending_rest" || key == "rest") {
                        val ans = jarvis.memory.pendingAnswer(showRest = key != "pending", forSpeech = true)
                        if (ans.redactedForSpeech) jarvis.chats.note(Message.JARVIS, ans.unmaskedText)
                        reply(ok(ans.text))
                    } else {
                        reply(ok(jarvis.memory.nextActionsText(ctx)))
                    }
                }
            WAITING_FOR ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    val add = args.str("add").ifBlank { null }
                    if (add != null) jarvis.memory.markAttentionAction()
                    jarvis.memory.voiceWaitingFor(add, args.str("person").ifBlank { null }, args.str("follow_up").ifBlank { null }) { reply(ok(it)) }
                }
            FUTURE_LOG ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    val txt = args.str("text").ifBlank { null }
                    if (txt != null) jarvis.memory.markAttentionAction()
                    jarvis.memory.voiceFutureLog(txt) { reply(ok(it)) }
                }
            DAY_RIPPLE ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else reply(ok(jarvis.memory.dayRipple(args.str("what"), args.str("late_by").toIntOrNull(), args.str("to").ifBlank { null })))
            READINESS_CHECK ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else reply(ok(jarvis.memory.voiceReadiness()))
            PLANNING_CANDIDATES ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else reply(ok(jarvis.memory.planningCandidates(args.str("filter").ifBlank { null })))
            SET_HORIZON ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    jarvis.memory.voiceSetHorizon(args.str("item"), args.str("horizon"), args.str("band").ifBlank { null }, failed = { reply(error(it)) }) {
                        jarvis.memory.markAttentionAction()
                        reply(ok(it))
                    }
                }
            SET_ITEM_FIELD ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else {
                    val dm = args.str("day_mode").trim()
                    if (dm.isNotEmpty() && args.str("item").isBlank()) {
                        if (com.kbhatiya999.jarvis.core.memory.DayMode.parse(dm) == null) reply(error("That is not a day mode: Office, WFH or Weekend. Nothing changed."))
                        else {
                            jarvis.memory.markAttentionAction()
                            jarvis.memory.voiceSetDayMode(dm) { reply(ok(it)) }
                        }
                    } else {
                        if (dm.isNotEmpty()) jarvis.memory.voiceSetDayMode(dm)
                        jarvis.memory.voiceSetItemField(
                            args.str("item"),
                            args.str("essential"),
                            args.str("win_start"),
                            args.str("win_end"),
                            args.str("prep_lead_min"),
                            args.str("due_at"),
                            args.str("horizon"),
                            args.str("status"),
                            failed = { reply(error(it)) },
                        ) {
                            jarvis.memory.markAttentionAction()
                            reply(ok(it))
                        }
                    }
                }
            SET_LISTEN_MODE -> {
                val mode = ListenMode.parse(args.str("mode"))
                val host = jarvis.listenModeHost
                reply(when {
                    mode == null -> error("The modes are off, active and hyper. Ask which they want. Nothing changed.")
                    host == null -> error("This phone cannot change it by voice. Nothing changed.")
                    else -> host.set(mode)?.let { error("$it Nothing changed.") }
                        ?: ok(when (mode) {
                            ListenMode.OFF -> "Done: off once this talk ends. Confirm in 1-2 words (e.g. \"Off.\" or \"Bye.\")."
                            ListenMode.ACTIVE -> "Done: active mode is on (hyper is off)."
                            ListenMode.HYPER -> "Done: hyper mode is on, the phone listens for the name all the time."
                        })
                })
            }
            SET_PERSONA_PLUGIN -> {
                val query = args.str("persona")
                val packs = jarvis.memory.settings.personaPluginPacks()
                val matched = com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.matchByNameOrPhrase(query, packs)
                if (matched == null) {
                    val names = com.kbhatiya999.jarvis.core.persona.PersonaPluginRegistry.all(packs).joinToString(", ") { "${it.displayName} (${it.id})" }
                    reply(error("Unknown persona \"$query\". Available personas: $names."))
                } else {
                    jarvis.memory.settings.activePersonaPluginId = matched.id
                    jarvis.onPersonaPluginChanged?.invoke(matched)
                    reply(ok("Done: switched persona to ${matched.displayName}."))
                }
            }
            READ_BACK ->
                if (jarvis.memory.enabled) jarvis.memory.readBackFromVoice(talk, reply)
                else reply(error("Memory is not switched on in this app."))
            CONSULT_MIND ->
                if (jarvis.memory.enabled) {
                    if (args.str("kind").trim().equals("note", ignoreCase = true)) jarvis.memory.markAttentionAction()
                    jarvis.memory.consultFromVoice(args.str("about"), args.str("kind"), talk, reply)
                } else reply(error("Memory is not switched on in this app."))
            HAND_TO_GEMINI ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else jarvis.memory.handToGeminiFromVoice(
                    args.str("topic"),
                    talk,
                    confirmed = args.str("confirmed").trim().equals("true", ignoreCase = true),
                    reply = reply,
                )
            GO_QUIET -> {
                val until = if (jarvis.memory.enabled) jarvis.memory.quietUntilLocal(args.str("until")) else null
                reply(
                    if (until != null) ok("Quiet until ${jarvis.agent.clock.describe(until)}: Jarvis will not speak up on its own before then.")
                    else error("I couldn't read that time (or it has passed). Use YYYY-MM-DDTHH:MM, a time in the future."),
                )
            }
            SAVE_JOURNAL ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else if (jarvis.memory.journalBlocker() != null) reply(error(jarvis.memory.journalBlocker() + " Tell the user it was not saved."))
                else {
                    val vis = args.str("visibility").lowercase().takeIf { it in setOf("private", "normal", "vault") } ?: "private"
                    jarvis.scope.launch {
                        val mood = args.str("mood").split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                        val r = jarvis.memory.journal(args.str("text"), mood, vis, "voice")
                        reply(if (r.ok) ok(r.text) else error(r.text + " Tell the user it was not saved."))
                    }
                }
            SHOW_SCREEN -> {
                val screenArg = args.str("screen")
                val itemArg = args.str("item")
                val wantsItem = itemArg.isNotBlank() || Screens.parse(screenArg) == Screens.ITEM || com.kbhatiya999.jarvis.core.memory.WantCode.parse(screenArg) != null
                if (wantsItem && args.str("point") == "true") {
                    reply(if (jarvis.memory.enabled && jarvis.memory.pointItem(itemArg.ifBlank { screenArg })) ok("Highlighted on their screen.") else error("I could not find that item."))
                } else if (wantsItem) {
                    val q = itemArg.ifBlank { screenArg }
                    reply(
                        if (q.isNotBlank() && jarvis.memory.enabled && jarvis.memory.showItem(q)) ok("Asked the app to open that item. It is there when they look at the app.")
                        else error("I could not find an item matching \"$q\"."),
                    )
                } else {
                    // 90/4.1 a page inside a screen ("week", "waiting", "Thursday") is passed as said, so the page survives
                    val page = Screens.page(screenArg)
                    val screen = page?.first ?: Screens.parse(screenArg)
                    val asked = if (page != null) screenArg else screen
                    reply(
                        if (screen != null && asked != null && jarvis.memory.enabled && jarvis.memory.showScreen(asked)) ok("Asked the app to open ${page?.let { Screens.pageLabel(it.second) } ?: Screens.label(screen)}. It is there when they look at the app.")
                        else error("I do not have that screen. They are: calendar, lists, areas, chat, review, journal, settings, horizons and the in-tray, and the pages day, week, month, next, waiting, checklists, projects, resources and archive."),
                    )
                }
            }
            MOVE_APPOINTMENT -> {
                val (moved, words) = jarvis.memory.voiceMoveAppointment(args.str("title"), args.str("when"))
                reply(if (moved) ok(words) else error(words))
            }
            OFFER_CHOICES -> {
                val options = args.str("options").split('|').map { it.trim() }.filter { it.isNotEmpty() }.take(3)
                if (options.isEmpty()) reply(error("No choices given."))
                else {
                    jarvis.memory.choices.value = com.kbhatiya999.jarvis.core.memory.VoiceChoices(
                        args.str("question"), options, (args.str("recommended").toIntOrNull() ?: 1).coerceIn(1, options.size) - 1, args.str("why"))
                    reply(ok("Shown on their screen. Ask it out loud too."))
                }
            }
            else -> reply(error("Unknown function $name"))
        }
    }

    private fun sendMessage(contactName: String, text: String, reply: (JsonObject) -> Unit) {
        if (text.isBlank()) return reply(error("The message is empty."))
        val names = jarvis.contacts.contacts.value.joinToString(", ") { it.name }.ifEmpty { "none" }
        val matches = jarvis.contacts.find(contactName)
        when {
            matches.isEmpty() -> reply(error("No contact called \"$contactName\". Contacts: $names. New ones are added under Contacts in the app."))
            matches.size > 1 -> {
                val shown = matches.map { it.name }.take(com.kbhatiya999.jarvis.domain.ItemMatch.MAX_CHOICES)
                jarvis.memory.choices.value = com.kbhatiya999.jarvis.core.memory.VoiceChoices(
                    question = com.kbhatiya999.jarvis.domain.ItemMatch.question(contactName),
                    options = shown,
                    recommended = -1,
                    why = "No message sent. Pick one, tap None, or type it.",
                    allowNone = true,
                    allowType = true,
                    expiresAtMs = jarvis.platform.nowMillis() + com.kbhatiya999.jarvis.domain.ItemMatch.DEFAULT_EXPIRE_MS,
                    keptWords = text.trim(),
                )
                reply(error(com.kbhatiya999.jarvis.domain.ItemMatch.errorReply(contactName, shown, matches.size)))
            }
            else -> jarvis.scope.launch {
                val contact = matches[0]
                if (jarvis.bridge.isBridge(contact.address)) {
                    reply(error("${contact.name} is the Gemini app reporting back through Jarvis; it can't receive messages."))
                    return@launch
                }
                val err = jarvis.relay.send(contact, text.trim())
                if (err == null) {
                    jarvis.chats.add(jarvis.chats.contactThread(contact.name), Message.SENT, "To ${contact.name}'s Jarvis: ${text.trim()}") // 22/3.4
                    reply(ok("Delivered to ${contact.name}'s Jarvis."))
                } else {
                    reply(error("Could not send: $err"))
                }
            }
        }
    }

    companion object {
        /** 16/4.2: the voice asks the mind without waiting (`NON_BLOCKING`); the answer comes back as a [com.kbhatiya999.jarvis.core.memory.Whisper]. It replaced `ask_jarvis`. */
        /** 85/2.2 The tools whose result carries a fresh brief. */
        private val CHANGES_THINGS = setOf("mark", "remind", "postpone", "cancel_reminder", "block_item", "set_horizon", "set_item_field", "waiting_for", "quick_capture")
        const val CONSULT_MIND = "consult_mind"

        /** 16/4.6: the read-back at the end of a talk (`NON_BLOCKING`, answered `WHEN_IDLE`). */
        const val READ_BACK = "read_back"

        /** Handled by the session itself (it ends the session), not by [call]. */
        const val END_CONVERSATION = SessionTools.END_CONVERSATION

        /** Handled by the session itself (it mutes Jarvis until the user speaks again), not by [call]. */
        const val STAY_SILENT = ToolNames.STAY_SILENT

        /** Large Win #2 (TASK-13): Handled by the session itself to enter/exit silent uninterrupted Rant Mode. */
        const val SET_RANT_MODE = SessionTools.SET_RANT_MODE

        /** Hand a discussion to the Gemini app: saved and queued first, then a notification opens Gemini (10/4.1). */
        const val HAND_TO_GEMINI = "hand_to_gemini"

        /** Quiet until a time, asked for by voice: a free call, no model behind it. */
        const val GO_QUIET = "go_quiet"

        /** Keep what the user said in their journal: a free call, no model behind it (09/2.5). */
        const val SAVE_JOURNAL = "save_journal"

        /** Show a screen of the app (09/2.5). */
        const val SHOW_SCREEN = "show_screen"

        const val OFFER_CHOICES = "offer_choices"

        const val MOVE_APPOINTMENT = "move_appointment"

        /** Off, active or hyper mode, asked for by voice (15/3.1): a free call, no model behind it. */
        const val SET_LISTEN_MODE = "set_listen_mode"

        /** Plan 75 (#32): Switch active persona plugin (built-in or imported) via voice. */
        const val SET_PERSONA_PLUGIN = "set_persona_plugin"

        const val QUICK_CAPTURE = "quick_capture"
        const val MARK = "mark"
        const val REMIND = "remind"
        const val POSTPONE = "postpone"
        const val CANCEL_REMINDER = "cancel_reminder"
        const val BLOCK_ITEM = "block_item"
        const val NEXT_ACTIONS = "next_actions"
        const val WAITING_FOR = "waiting_for"
        const val FUTURE_LOG = "future_log"
        const val DAY_RIPPLE = "day_ripple"
        const val READINESS_CHECK = "readiness_check"
        const val PLANNING_CANDIDATES = "planning_candidates"
        const val SET_HORIZON = "set_horizon"
        const val SET_ITEM_FIELD = "set_item_field"
    }

    private fun ok(result: String) = JsonObject(mapOf("result" to JsonPrimitive(result)))
    private fun error(message: String) = JsonObject(mapOf("error" to JsonPrimitive(message)))

    private fun fn(name: String, description: String, vararg params: Pair<String, String>, behavior: String? = null, optional: Set<String> = emptySet()) = JsonObject(buildMap {
        put("name", JsonPrimitive(name))
        put("description", JsonPrimitive(description))
        if (behavior != null) put("behavior", JsonPrimitive(behavior))
        if (params.isNotEmpty()) put("parameters", JsonObject(mapOf(
            "type" to JsonPrimitive("OBJECT"),
            "properties" to JsonObject(params.associate { (p, d) ->
                p to JsonObject(mapOf("type" to JsonPrimitive("STRING"), "description" to JsonPrimitive(d)))
            }),
            "required" to JsonArray(params.map { it.first }.filter { it !in optional }.map { JsonPrimitive(it) }),
        )))
    })
}
