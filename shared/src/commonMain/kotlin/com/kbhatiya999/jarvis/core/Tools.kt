package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.agent.TimedReminders
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Functions Gemini may call during a conversation. Main thread only. */
class Tools internal constructor(private val jarvis: Jarvis) {
    /** What the voice model may call. Read when a session starts: `ask_jarvis` is offered only once the memory feature is switched on. */
    val declarations: JsonArray
        get() = JsonArray(listOf(JsonObject(mapOf("functionDeclarations" to JsonArray(functions() + memoryFunctions())))))

    private fun memoryFunctions(): List<JsonObject> = if (!jarvis.memory.enabled) emptyList() else listOf(
        fn("ask_jarvis", "Look up or change the user's long-term memory: their plans, routines, goals, deadlines, what is due today, " +
            "or anything they told you before that memory should hold. Call it whenever they ask about, or tell you, something their " +
            "memory should keep, or decide something (done, later, a new time, a problem, a plan), passing their request in their words, " +
            "once per decision rather than for every sentence. Then say the result in your own words. If it says it will come back " +
            "with a deeper answer, say so and carry on. If it says the request was copied for the Gemini app, tell them to open Gemini, " +
            "start a Task chat and paste. Never decide, promise or say something was saved unless the result says so.",
            "request" to "The user's request, in their words."),
        fn(HAND_TO_GEMINI, "The user wants a long discussion, to go deeper, or to take this to Gemini (\"let's discuss this properly\", \"take this to Gemini\", \"transfer this\"). Pass the topic in their words. " +
            "Jarvis saves it, copies it for the Gemini app and posts a notification that opens Gemini; Gemini cannot open by itself during a talk. Tell them to tap the notification, then end the conversation. " +
            "Never say Gemini is open or the topic is handed over unless the result says so.",
            "topic" to "What they want to discuss, in their words."),
        fn(GO_QUIET, "The user asks you not to speak up on your own for a while (\"be quiet for an hour\", \"not today\", \"leave me alone till 5\"). " +
            "Jarvis then stays quiet until then; they can still talk to you. Say a very short acknowledgement with the time. No need for ask_jarvis.",
            "until" to "When the quiet ends, local time, as YYYY-MM-DDTHH:MM, worked out from the current local time.",
            "reason" to "Their words, in short."),
        fn(SAVE_JOURNAL, "The user wants something kept in their journal: they say journal (\"journal: ...\", \"put this in my journal\"), or they tell you about their day or how they feel and want it " +
            "written down. Pass their own words as they said them (joined if they spoke over several turns), never a summary and never your own words. Then say in a few words that it is kept. " +
            "Never say it is kept unless the result says so. First ask them whether it should be private or normal, and use exactly their answer: never choose for them. No need for ask_jarvis.",
            "text" to "What to keep, in their own words.",
            "mood" to "How they feel, in a few words separated by commas, or an empty string if they did not say.",
            "visibility" to "private or normal, exactly as the user answered when you asked."),
        fn(SHOW_SCREEN, "The user asks to see a screen of the app (\"open the journal\", \"show me today\", \"go to settings\", \"back to the chat\"). Say a very short acknowledgement.",
            "screen" to "chat, today, journal or settings."),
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
            fn(STAY_SILENT, "Say nothing: call this instead of speaking when what you heard wasn't meant for you " +
                "(the user talking to someone else, a TV, noise, a half-heard fragment). It makes no sound."),
            fn(END_CONVERSATION, "End this conversation: the user wants you to stop or is done (\"stop\", \"that's " +
                "enough\", \"never mind\", \"goodbye\", \"power down\"). Say a very short acknowledgement first."),
        )

    /** Runs a call and hands the result to [reply], possibly later (sending goes over the network). */
    fun call(name: String, args: JsonObject, reply: (JsonObject) -> Unit) {
        when (name) {
            "send_message" -> sendMessage(args.str("contact"), args.str("message"), reply)
            "set_timed_reminder" -> reply(timed(jarvis.agent.timedReminders.add(args.str("reminder"), args.str("time")), "Set"))
            "move_timed_reminder" -> reply(timed(jarvis.agent.timedReminders.move(args.str("reminder"), args.str("time")), "Moved"))
            "cancel_timed_reminder" -> reply(timed(jarvis.agent.timedReminders.cancel(args.str("reminder")), "Cancelled"))
            "list_timed_reminders" -> reply(ok("Timed reminders still to come: ${jarvis.agent.timedReminders.describePending()}"))
            "ask_jarvis" ->
                if (jarvis.memory.enabled) jarvis.memory.askFromVoice(args.str("request"), reply)
                else reply(error("Memory is not switched on in this app."))
            HAND_TO_GEMINI ->
                if (jarvis.memory.enabled) jarvis.memory.handToGeminiFromVoice(args.str("topic"), reply)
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
                    else error("I do not have that screen. They are: chat, today, journal and settings."),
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
                    jarvis.conversation.addSent(contact.name, text.trim())
                    reply(ok("Delivered to ${contact.name}'s Jarvis."))
                } else {
                    reply(error("Could not send: $err"))
                }
            }
        }
    }

    companion object {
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
    }

    private fun timed(r: TimedReminders.Result, verb: String) = when (r) {
        is TimedReminders.Result.Ok -> ok("$verb: \"${r.reminder.text}\" at ${jarvis.agent.clock.describe(r.reminder.at)}.")
        is TimedReminders.Result.Error -> error(r.message)
    }

    private fun ok(result: String) = JsonObject(mapOf("result" to JsonPrimitive(result)))
    private fun error(message: String) = JsonObject(mapOf("error" to JsonPrimitive(message)))

    private fun fn(name: String, description: String, vararg params: Pair<String, String>) = JsonObject(buildMap {
        put("name", JsonPrimitive(name))
        put("description", JsonPrimitive(description))
        if (params.isNotEmpty()) put("parameters", JsonObject(mapOf(
            "type" to JsonPrimitive("OBJECT"),
            "properties" to JsonObject(params.associate { (p, d) ->
                p to JsonObject(mapOf("type" to JsonPrimitive("STRING"), "description" to JsonPrimitive(d)))
            }),
            "required" to JsonArray(params.map { JsonPrimitive(it.first) }),
        )))
    })
}
