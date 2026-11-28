package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * What one run ended with. [stopped] is set when the run ended early (tool errors, out of calls); [text] then says so in plain words.
 * [escalation]: the quick side handed the request to the deep side (with its reason); nothing more was done. [spoken] / [quiet]: what a wake
 * decided. [saved]: the reason of every write that landed, so a deep run (or Gemini) never writes it again. [quietUntil]: the person asked for quiet
 * until this local time (YYYY-MM-DDTHH:MM). [outOfCalls]: the run used its whole budget.
 */
data class RunResult(
    val text: String,
    val toolCalls: Int,
    val wrote: Boolean,
    val stopped: String? = null,
    val timezone: String = "UTC",
    val escalation: String? = null,
    val spoken: String? = null,
    val quiet: String? = null,
    val saved: List<String> = emptyList(),
    val quietUntil: String? = null,
    val outOfCalls: Boolean = false,
)

/** What kind of run this is: the quick side (may escalate), the deep side (a heavy model on the phone), or a wake (ends with speak or stay quiet). */
enum class RunKind { QUICK, DEEP, WAKE }

/**
 * Runs the Jarvis skill on a model: the skill text is the system prompt, the model gets the graph's tools and the phone's own ([PhoneTools]), and
 * the loop runs the tools until the model answers or calls a tool that ends the run (03-android-thin-client.md 5). Every write is reported through
 * `onDecision` with the reason the model gave (Charter H1). A tool error goes back to the model once; a second one in a row ends the run (no silent
 * retry loops).
 */
class SkillRuntime(private val chat: ChatClient, private val graph: GraphStore) {
    companion object {
        /** [RunResult.stopped] when the database is not set up for the new layout. */
        const val NOT_SET_UP = "not set up"
    }

    /** The time zone to use while the profile has none: the phone's own (set by the app), so "6 pm" and "today" mean where the person is. */
    var defaultZone: () -> String = { "UTC" }

    /** The phone's word search, when the app has built one: words in (and whether private items may be shown), a few lines of matches out. */
    var searchHere: ((words: String, privateAllowed: Boolean) -> String)? = null

    /**
     * @param known what the app already knows (the working set), shown to the model before it reads anything.
     * @param profileOverride the profile and `ready` flag from the working set; null reads them from the graph (one statement).
     * @param eventId the Event the app wrote with the user's words.
     * @param wake the situation of a wake; set only for [RunKind.WAKE].
     * @throws GraphException when the profile read cannot reach the graph (the caller treats memory as unavailable)
     * @throws LlmException when the provider refuses (quota, unknown model, bad key)
     */
    suspend fun run(
        request: String,
        model: ModelRef,
        nowLocal: String,
        history: List<ChatMessage> = emptyList(),
        maxCalls: Int = 8,
        allowPrivate: Boolean = false,
        confirm: suspend (String) -> Boolean = { false },
        onDecision: (String) -> Unit = {},
        /** What is happening now, for the chat header ("Asking Gemini gemini-3.8-flash…"). */
        onStep: (String) -> Unit = {},
        /** A line for the chat for each tool call and its result. */
        onTrace: (String) -> Unit = {},
        /** How long each model call may take before it counts as not answering. */
        modelTimeoutMs: Long = DEFAULT_CHAT_TIMEOUT_MS,
        kind: RunKind = RunKind.QUICK,
        known: String = "",
        profileOverride: Map<String, String>? = null,
        eventId: String? = null,
        alreadySaved: List<String> = emptyList(),
        wake: String? = null,
        voice: Boolean = false,
    ): RunResult {
        val profile = profileOverride ?: readProfile()
        // The skill writes the new layout. A database that is not set up for it (empty, or holding the earlier memory) must not be written to.
        if (profile["ready"] == "0") {
            return RunResult(
                "This database is not set up for the new layout, so I did not read or write anything. If it holds your earlier memory it is untouched. See Settings, Setup.",
                0, false, NOT_SET_UP,
            )
        }
        val tz = profile["timezone"]?.takeIf { it.isNotBlank() } ?: defaultZone()
        val tools = GraphTools(graph, GraphPolicy(thirdParty = model.provider.thirdParty, allowPrivate = allowPrivate), confirm)
        val phoneTools = buildList {
            if (kind == RunKind.QUICK) add(PhoneTools.escalate)
            if (kind == RunKind.WAKE) { add(PhoneTools.speak); add(PhoneTools.stayQuiet) }
            add(PhoneTools.quietUntil)
            if (searchHere != null) add(PhoneTools.searchHere)
        }
        val messages = ArrayList<ChatMessage>()
        messages += ChatMessage.System(
            SkillText.build(
                tz, profileText(profile), nowLocal, maxCalls, model.provider.thirdParty,
                known = known, eventId = eventId, deep = kind == RunKind.DEEP, alreadySaved = alreadySaved,
                wake = if (kind == RunKind.WAKE) wake.orEmpty() else null, voice = voice,
            ),
        )
        messages += history
        messages += ChatMessage.User(request)

        var calls = 0
        var wrote = false
        var errorsInARow = 0
        var rounds = 0
        val saved = ArrayList<String>()
        var quietUntil: String? = null
        fun result(text: String, stopped: String? = null, escalation: String? = null, spoken: String? = null, quiet: String? = null, outOfCalls: Boolean = false) =
            RunResult(text, calls, wrote, stopped, tz, escalation, spoken, quiet, saved.toList(), quietUntil, outOfCalls)

        while (true) {
            val offerTools = calls < maxCalls
            onStep("Asking $model" + if (rounds > 0) " (round ${rounds + 1})…" else "…")
            val asked = TimeSource.Monotonic.markNow()
            // The phone's own tools stay on offer after the graph budget is spent: a wake must still be able to end with speak or stay quiet.
            val offered = (if (offerTools) tools.definitions else emptyList()) + phoneTools
            val reply = chat.chat(model, messages, offered, modelTimeoutMs)
            JarvisLog.i("Memory", "$model answered in ${seconds(asked.elapsedNow())}" + if (reply.toolCalls.isEmpty()) "" else ", ${reply.toolCalls.size} tool call(s)")
            if (reply.toolCalls.isEmpty()) {
                val text = reply.text?.trim().orEmpty()
                // A wake that forgot to choose: what it wrote is what it would say (or silence when it wrote nothing).
                if (kind == RunKind.WAKE) return result(text, spoken = text.ifEmpty { null }, quiet = if (text.isEmpty()) "the model chose nothing" else null)
                return result(text.ifEmpty { "(The model gave no answer.)" }, outOfCalls = !offerTools)
            }
            messages += ChatMessage.Assistant(reply.text, reply.toolCalls)
            for (call in reply.toolCalls) {
                // The phone's own tools: free, and some end the run.
                when (call.name) {
                    PhoneTools.ESCALATE -> {
                        val why = PhoneTools.arg(call, "reason").ifEmpty { "needs the deep side" }
                        onTrace("Handing to the deep side: $why")
                        return result("", escalation = why)
                    }
                    PhoneTools.SPEAK -> return result(PhoneTools.arg(call, "text"), spoken = PhoneTools.arg(call, "text").ifEmpty { null })
                    PhoneTools.STAY_QUIET -> return result("", quiet = PhoneTools.arg(call, "reason").ifEmpty { "nothing to raise" })
                    PhoneTools.QUIET_UNTIL -> {
                        quietUntil = PhoneTools.arg(call, "until").ifEmpty { null }
                        onTrace("Quiet until ${quietUntil ?: "?"}: ${PhoneTools.arg(call, "reason")}")
                        messages += ChatMessage.ToolResult(call.id, call.name, "Done: the phone will not speak up on its own until then.")
                        continue
                    }
                    PhoneTools.SEARCH_HERE -> {
                        val found = searchHere?.invoke(PhoneTools.arg(call, "words"), !model.provider.thirdParty || allowPrivate) ?: "No index on this phone yet."
                        onTrace("Searched here: ${PhoneTools.arg(call, "words")}")
                        messages += ChatMessage.ToolResult(call.id, call.name, found)
                        continue
                    }
                }
                if (calls >= maxCalls) {
                    messages += ChatMessage.ToolResult(call.id, call.name, "No tool calls left for this request: answer now.")
                    continue
                }
                calls++
                onStep("Calling ${call.name}…")
                val query = (call.arguments["query"] as? JsonPrimitive)?.contentOrNull
                val started = TimeSource.Monotonic.markNow()
                val out = tools.execute(call)
                val took = seconds(started.elapsedNow())
                val rows = Regex("\"rowCount\":(\\d+)").find(out.text)?.groupValues?.get(1)
                // On screen the person sees which query ran; the log keeps only sizes and counts, never what was asked.
                onTrace(
                    "Tool ${call.name} " + (if (out.isError) "✗ ${out.text.replace(Regex("\\s+"), " ").take(160)}" else if (out.wrote) "✓ saved" else "✓ ${rows ?: "0"} rows") +
                        " · $took" + (query?.let { " — " + it.replace(Regex("\\s+"), " ").take(110) } ?: ""),
                )
                JarvisLog.i("Memory", "tool ${call.name}: ${query?.length ?: 0} chars, " + (if (out.isError) "failed" else if (out.wrote) "wrote" else "$rows rows") + ", $took")
                if (out.unreachable) throw GraphException(out.text, unreachable = true)
                if (out.wrote && !out.isError) {
                    wrote = true
                    val reason = tools.lastReason ?: "a change to your memory"
                    saved += reason
                    onDecision("Saved: $reason")
                }
                errorsInARow = if (out.isError) errorsInARow + 1 else 0
                messages += ChatMessage.ToolResult(call.id, call.name, out.text)
                if (errorsInARow >= 2) {
                    return result("I stopped: the memory tools failed twice in a row (${out.text.take(200)}). Nothing more was saved.", stopped = "tool errors")
                }
            }
            if (++rounds > maxCalls + 3) {
                return result("I stopped: the model kept asking for tools.", stopped = "too many rounds")
            }
        }
    }

    private suspend fun readProfile(): Map<String, String> {
        val r = graph.run(SkillText.PROFILE_QUERY)
        return r.fields.mapIndexedNotNull { i, f ->
            (r.rows.firstOrNull()?.getOrNull(i) as? kotlinx.serialization.json.JsonPrimitive)?.content?.takeIf { it != "null" }?.let { f to it }
        }.toMap()
    }

    private fun profileText(p: Map<String, String>): String {
        if (p.isEmpty()) return ""
        val pron = listOfNotNull(p["pronoun_subject"], p["pronoun_object"], p["pronoun_possessive"]).joinToString("/")
        return listOfNotNull(
            p["name"]?.let { "name $it" },
            pron.takeIf { it.isNotEmpty() }?.let { "pronouns $it" },
            p["timezone"]?.let { "timezone $it" },
            p["language"]?.let { "language $it" },
        ).joinToString("; ")
    }

    private fun seconds(d: Duration): String { val ms = d.inWholeMilliseconds; return "${ms / 1000}.${(ms % 1000) / 100} s" }
}
