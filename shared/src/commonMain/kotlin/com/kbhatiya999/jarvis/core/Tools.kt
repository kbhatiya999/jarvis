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
        fn(GO_QUIET, "The user asks you not to speak up on your own for a while (\"be quiet for an hour\", \"not today\", \"leave me alone till 5\"). " +
            "Jarvis then stays quiet until then; they can still talk to you. Say a very short acknowledgement with the time. No need for ask_jarvis.",
            "until" to "When the quiet ends, local time, as YYYY-MM-DDTHH:MM, worked out from the current local time.",
            "reason" to "Their words, in short."),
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
            GO_QUIET -> {
                val until = if (jarvis.memory.enabled) jarvis.memory.quietUntilLocal(args.str("until")) else null
                reply(
                    if (until != null) ok("Quiet until ${jarvis.agent.clock.describe(until)}: Jarvis will not speak up on its own before then.")
                    else error("I couldn't read that time (or it has passed). Use YYYY-MM-DDTHH:MM, a time in the future."),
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

        /** Quiet until a time, asked for by voice: a free call, no model behind it. */
        const val GO_QUIET = "go_quiet"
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
