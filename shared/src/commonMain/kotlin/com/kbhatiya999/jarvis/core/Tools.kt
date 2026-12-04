package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.agent.TimedReminders
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Functions Gemini may call during a conversation. Main thread only. */
class Tools internal constructor(private val jarvis: Jarvis) {
    /** What the voice model may call. Read when a session starts: `consult_mind` (16/4.2) is offered only once the memory feature is switched on. */
    val declarations: JsonArray
        get() = JsonArray(listOf(JsonObject(mapOf("functionDeclarations" to JsonArray(functions() + memoryFunctions())))))

    internal fun memoryFunctions(enabled: Boolean = jarvis.memory.enabled): List<JsonObject> = if (!enabled) emptyList() else listOf(
        fn(CONSULT_MIND, "Ask the mind, which reads the user's long-term memory (plans, routines, goals, deadlines, what is due, how things stand, what they told you before) " +
            "and follows this talk. Call it when they ask about any of that (kind question), or when they tell you or decide something memory should know: done, later, a new time, " +
            "a problem, a plan (kind note), once per thing rather than for every sentence, passing their words. You keep talking while it thinks: never wait in silence for it; for a question, first say a few words such as \"let me check\" (it can take up to half a minute). " +
            "Its answer arrives later as a mind's note of facts and intents: say what matters in your own words. Nothing is saved during a talk: the whole talk goes to the " +
            "inbox and Gemini files it afterwards, so never say something was saved, changed or scheduled unless the note says so.",
            "about" to "What they asked or said, in their words.",
            "kind" to "question (they asked and wait for the answer) or note (they told or decided something).",
            behavior = "NON_BLOCKING"),
        fn(READ_BACK, "The user is wrapping up a talk in which they told you about changes to their plans or memory (they say bye, that's all, done), or asks what you got. " +
            "Call it before you end: say a short line such as \"one moment, let me go over what I have\" and wait for it. Its answer is the read-back as facts: say them " +
            "briefly in your own words and ask for a yes only on the ones it says need one. If they correct something, call consult_mind with their words (kind note), then read_back again. " +
            "Skip it when they want to stop at once or nothing was said that memory should keep.",
            behavior = "NON_BLOCKING"),
        fn(HAND_TO_GEMINI, "The user says to take this to Gemini (\"take this to Gemini\", \"transfer this\", \"open Gemini for this\"), or wants something only Gemini can do (deep research, long documents). A long talk by itself is not a reason: stay in it. Pass the topic in their words. " +
            "Jarvis saves it, copies it for the Gemini app and posts a notification that opens Gemini; Gemini cannot open by itself during a talk. Tell them to tap the notification, then end the conversation. " +
            "Never say Gemini is open or the topic is handed over unless the result says so.",
            "topic" to "What they want to discuss, in their words."),
        fn(GO_QUIET, "The user asks you not to speak up on your own for a while (\"be quiet for an hour\", \"not today\", \"leave me alone till 5\"). " +
            "Jarvis then stays quiet until then; they can still talk to you. Say a very short acknowledgement with the time. No need for consult_mind.",
            "until" to "When the quiet ends, local time, as YYYY-MM-DDTHH:MM, worked out from the current local time.",
            "reason" to "Their words, in short."),
        fn(SAVE_JOURNAL, "The user wants something kept in their journal: they say journal (\"journal: ...\", \"put this in my journal\"), or they tell you about their day or how they feel and want it " +
            "written down. Pass their own words as they said them (joined if they spoke over several turns), never a summary and never your own words. Then say in a few words that it is kept. " +
            "Never say it is kept unless the result says so. First ask them whether it should be private or normal, and use exactly their answer: never choose for them. No need for consult_mind.",
            "text" to "What to keep, in their own words.",
            "mood" to "How they feel, in a few words separated by commas, or an empty string if they did not say.",
            "visibility" to "private or normal, exactly as the user answered when you asked."),
        fn(SHOW_SCREEN, "The user asks to see a screen of the app (\"open the journal\", \"show me today\", \"go to settings\", \"back to the chat\"). Say a very short acknowledgement.",
            "screen" to "chat, today, structure, journal or settings."),
    )

    private fun functions(): List<JsonObject> =
        listOf(
            fn("send_message", "Send a message to another person's Jarvis, which will pass it on to them.",
                "contact" to "Name of the contact, as listed in your contacts.",
                "message" to "The message to deliver, written for the other person."),
            fn("set_timed_reminder", "Remind the user of something at a set time: Jarvis says it when it's due.",
                "reminder" to "What to remind them, in their words, e.g. \"call Mom\".",
                "time" to "When it's due, local time, as YYYY-MM-DDTHH:MM, worked out from the current local time."),
            fn("move_timed_reminder", "Change when a timed reminder is due.",
                "reminder" to "The reminder, as the user calls it or as listed.",
                "time" to "The new local time, as YYYY-MM-DDTHH:MM."),
            fn("cancel_timed_reminder", "Cancel a timed reminder that hasn't come due yet.",
                "reminder" to "The reminder, as the user calls it or as listed."),
            fn("list_timed_reminders", "The timed reminders still to come, with their times."),
            fn(SET_LISTEN_MODE, "The user asks to change how the phone listens for Jarvis (\"turn hyper mode on\", \"switch to active mode\", \"stop listening\", \"turn active mode off\"). " +
                "Off: Jarvis stops listening. Active: Jarvis can speak up and listens while you talk with it. Hyper: the phone listens for the name all the time. Say a very short acknowledgement. " +
                "Never say it changed unless the result says so.",
                "mode" to "off, active or hyper."),
            fn(SET_GEMINI_TARGET, "The user says which Gemini Jarvis should use from now on (\"use the Gemini app\", \"switch to Gemini web\", \"use the browser for Gemini\"). This only changes the setting; " +
                "it does not open Gemini or hand anything over (for that, hand_to_gemini).",
                "target" to "app (the Gemini app) or web (gemini.google.com in the browser)."),
            fn(STAY_SILENT, "Say nothing: call this instead of speaking when what you heard wasn't meant for you " +
                "(the user talking to someone else, a TV, noise, a half-heard fragment). It makes no sound."),
            fn(END_CONVERSATION, "End this conversation: the user wants you to stop or is done (\"stop\", \"that's " +
                "enough\", \"never mind\", \"goodbye\", \"power down\"). Say a very short acknowledgement first. " +
                "When memory is on and they told you about changes, call read_back first unless they want to stop at once. " +
                "30/3.5 When you started this talk and they say not now, later or that they are busy, pass reason \"not_now\": the phone then keeps the item quiet for longer.",
                "reason" to "not_now when they declined a talk you started (not now, later, busy); otherwise leave it out.", optional = setOf("reason")),
        )

    /** Runs a call and hands the result to [reply], possibly later (sending goes over the network). */
    fun call(name: String, args: JsonObject, reply: (JsonObject) -> Unit) = call(name, args, null, reply)

    /** As above; [talk] is the session's talk, which `consult_mind` gives the mind for context (16/4.2). */
    fun call(name: String, args: JsonObject, talk: Talk?, reply: (JsonObject) -> Unit) {
        when (name) {
            "send_message" -> sendMessage(args.str("contact"), args.str("message"), reply)
            "set_timed_reminder" -> {
                val r = jarvis.agent.timedReminders.add(args.str("reminder"), args.str("time"))
                // 21/3.7 behind the wall Gemini hears of it too: an entry in the phone's change log (the timer on the phone is what speaks).
                (r as? TimedReminders.Result.Ok)?.let { jarvis.memory.noteTimedReminder(it.reminder.text, it.reminder.at) }
                reply(timed(r, "Set"))
            }
            "move_timed_reminder" -> reply(timed(jarvis.agent.timedReminders.move(args.str("reminder"), args.str("time")), "Moved"))
            "cancel_timed_reminder" -> reply(timed(jarvis.agent.timedReminders.cancel(args.str("reminder")), "Cancelled"))
            "list_timed_reminders" -> reply(ok("Timed reminders still to come: ${jarvis.agent.timedReminders.describePending()}"))
            SET_LISTEN_MODE -> {
                val mode = ListenMode.parse(args.str("mode"))
                val host = jarvis.listenModeHost
                reply(when {
                    mode == null -> error("The modes are off, active and hyper. Ask which they want. Nothing changed.")
                    host == null -> error("This phone cannot change it by voice. Nothing changed.")
                    else -> host.set(mode)?.let { error("$it Nothing changed.") }
                        ?: ok(when (mode) {
                            ListenMode.OFF -> "Done: Jarvis stops listening once this talk ends."
                            ListenMode.ACTIVE -> "Done: active mode is on (hyper is off)."
                            ListenMode.HYPER -> "Done: hyper mode is on, the phone listens for the name all the time."
                        })
                })
            }
            SET_GEMINI_TARGET -> {
                val said = args.str("target").trim().lowercase()
                val web = when {
                    "google.com" in said -> true
                    said.removePrefix("gemini").trim() in setOf("web", "browser", "website") -> true
                    said.removePrefix("gemini").trim() in setOf("app", "application", "phone") -> false
                    else -> null
                }
                reply(
                    if (web == null) error("The targets are app and web. Ask which they want. Nothing changed.")
                    else {
                        jarvis.memory.settings.handOffInBrowser = web
                        ok(if (web) "Done: Gemini opens on the web (gemini.google.com) from now on." else "Done: Gemini opens in the Gemini app from now on.")
                    },
                )
            }
            READ_BACK ->
                if (jarvis.memory.enabled) jarvis.memory.readBackFromVoice(talk, reply)
                else reply(error("Memory is not switched on in this app."))
            CONSULT_MIND ->
                if (jarvis.memory.enabled) jarvis.memory.consultFromVoice(args.str("about"), args.str("kind"), talk, reply)
                else reply(error("Memory is not switched on in this app."))
            HAND_TO_GEMINI ->
                if (jarvis.memory.enabled) jarvis.memory.handToGeminiFromVoice(args.str("topic"), talk, reply)
                else reply(error("Memory is not switched on in this app."))
            GO_QUIET -> {
                val until = if (jarvis.memory.enabled) jarvis.memory.quietUntilLocal(args.str("until")) else null
                reply(
                    if (until != null) ok("Quiet until ${jarvis.agent.clock.describe(until)}: Jarvis will not speak up on its own before then.")
                    else error("I couldn't read that time (or it has passed). Use YYYY-MM-DDTHH:MM, a time in the future."),
                )
            }
            SAVE_JOURNAL ->
                if (!jarvis.memory.enabled) reply(error("Memory is not switched on in this app."))
                else if (args.str("visibility").lowercase() !in setOf("private", "normal")) reply(error("Ask the user whether it should be private or normal, then call save_journal again with their answer. Nothing was saved."))
                else if (jarvis.memory.journalBlocker() != null) reply(error(jarvis.memory.journalBlocker() + " Tell the user it was not saved."))
                else jarvis.scope.launch {
                    val mood = args.str("mood").split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
                    val r = jarvis.memory.journal(args.str("text"), mood, args.str("visibility").lowercase(), "voice")
                    reply(if (r.ok) ok(r.text) else error(r.text + " Tell the user it was not saved."))
                }
            SHOW_SCREEN -> {
                val screen = Screens.parse(args.str("screen"))
                reply(
                    if (screen != null && jarvis.memory.enabled && jarvis.memory.showScreen(screen)) ok("Asked the app to open ${Screens.label(screen)}. It is there when they look at the app.")
                    else error("I do not have that screen. They are: chat, today, structure, journal and settings."),
                )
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
            matches.size > 1 -> reply(error("\"$contactName\" matches ${matches.joinToString(", ") { it.name }}; ask the user which one."))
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
        const val CONSULT_MIND = "consult_mind"

        /** 16/4.6: the read-back at the end of a talk (`NON_BLOCKING`, answered `WHEN_IDLE`). */
        const val READ_BACK = "read_back"

        /** Handled by the session itself (it ends the session), not by [call]. */
        const val END_CONVERSATION = "end_conversation"

        /** Handled by the session itself (it mutes Jarvis until the user speaks again), not by [call]. */
        const val STAY_SILENT = "stay_silent"

        /** Hand a discussion to the Gemini app: saved and queued first, then a notification opens Gemini (10/4.1). */
        const val HAND_TO_GEMINI = "hand_to_gemini"

        /** Quiet until a time, asked for by voice: a free call, no model behind it. */
        const val GO_QUIET = "go_quiet"

        /** Keep what the user said in their journal: a free call, no model behind it (09/2.5). */
        const val SAVE_JOURNAL = "save_journal"

        /** Show a screen of the app (09/2.5). */
        const val SHOW_SCREEN = "show_screen"

        /** Off, active or hyper mode, asked for by voice (15/3.1): a free call, no model behind it. */
        const val SET_LISTEN_MODE = "set_listen_mode"

        /** Which Gemini Jarvis uses, the app or the web, asked for by voice (15/3.2): a free call. */
        const val SET_GEMINI_TARGET = "set_gemini_target"
    }

    private fun timed(r: TimedReminders.Result, verb: String) = when (r) {
        is TimedReminders.Result.Ok -> ok("$verb: \"${r.reminder.text}\" at ${jarvis.agent.clock.describe(r.reminder.at)}.")
        is TimedReminders.Result.Error -> error(r.message)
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
