package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Duration
import kotlin.time.TimeSource
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.DEFAULT_CHAT_TIMEOUT_MS
import dev.freellm.LlmException
import dev.freellm.ModelRef
import dev.freellm.TokenBudget
import dev.freellm.ToolResults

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
    /** 14/6.2 Requests a wake put in the Gemini tray for later (request, reason): nothing was said about them. */
    val offloaded: List<Pair<String, String>> = emptyList(),
)

/** What kind of run this is: the quick side (may escalate), the deep side (a heavy model on the phone), or a wake (ends with speak or stay quiet). */
enum class RunKind { QUICK, DEEP, WAKE, BRIEF }

/**
 * Runs the Jarvis skill on a model: the skill text is the system prompt, the model gets the graph's tools and the phone's own ([PhoneTools]), and
 * the loop runs the tools until the model answers or calls a tool that ends the run (03-android-thin-client.md 5). Every write is reported through
 * `onDecision` with the reason the model gave (Charter H1). A tool error goes back to the model once; a second one in a row ends the run (no silent
 * retry loops).
 */
class SkillRuntime(private val chat: ChatClient, private val graph: GraphStore) {
    companion object {
        /** 16/3.3 */
        const val WRITE_TOOL = "write-cypher"

        /** 16/3.3: added to the skill when the run is behind the inbox wall. */
        const val READ_ONLY = "INBOX WALL: in this run you can read the memory graph but never write to it; only the Gemini app writes memory. " +
            "Answer questions from what you read. When the user tells you something to remember or change (done, later, a new time, a plan), " +
            "do not try to save it: say in one short sentence that it is in their inbox for Gemini to file, and never say it was saved."

        /** 21/3.5: added to a wake run behind the wall (the wake rules ask for a log a talk and a plan a step, which are refused there: the phone records what it raises itself). */
        const val WAKE_READ_ONLY = "INBOX WALL: skip the paragraph that asks you to log a talk or plan a step: you cannot write here, and the phone records what you raise itself. Look, then end with speak or stay_quiet."

        const val READ_ONLY_REFUSAL = "Refused: behind the inbox wall this run cannot write. Tell the user it is in their inbox for Gemini to file."

        /** [RunResult.stopped] when the database is not set up for the new layout. */
        const val NOT_SET_UP = "not set up"
    }

    /** The time zone to use while the profile has none: the phone's own (set by the app), so "6 pm" and "today" mean where the person is. */
    var defaultZone: () -> String = { "UTC" }

    /** The phone's word search, when the app has built one: words in (and whether private items may be shown), a few lines of matches out. */
    var searchHere: ((words: String, privateAllowed: Boolean) -> String)? = null

    /** 16/4.7: the reader the fast reads run through ([FastReads]); offered to read-only runs (the mind, behind the wall) when set. */
    var fastReads: MemoryReader? = null

    /**
     * @param known what the app already knows (the working set), shown to the model before it reads anything.
     * @param profileOverride the profile and `ready` flag from the working set; null reads them from the graph (one statement).
     * @param eventId the Event the app wrote with the user's words.
     * @param wake the situation of a wake; set only for [RunKind.WAKE].
     * @throws GraphException when the profile read cannot reach the graph (the caller treats memory as unavailable)
     * @throws LlmException when the provider refuses (quota, unknown model, bad key)
     */
    /** 19/4.1 What one request to a model may come to, in tokens (null: no limit). [TokenBudget.limit] until each model has a learned budget (19/3.1). */
    var limitOf: (ModelRef) -> Int? = TokenBudget::limit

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
        /** 16/3.3: behind the inbox wall the run may read the graph but never write it: no write-cypher on offer, and one refused if called. */
        readOnly: Boolean = false,
    ): RunResult {
        val profile = profileOverride ?: readProfile()
        // The skill writes the new layout. A database that is not set up for it (empty, or holding the earlier memory) must not be written to.
        if (profile["ready"] == "0") {
            return RunResult(
                "This database is not set up for the new layout, so I did not read or write anything. If it holds your earlier memory it is untouched. See Settings, Memory & Gemini, Connection.",
                0, false, NOT_SET_UP,
            )
        }
        val tz = profile["timezone"]?.takeIf { it.isNotBlank() } ?: defaultZone()
        // 19/5.2 a small model gets smaller tool results
        val tools = GraphTools(graph, GraphPolicy(thirdParty = model.provider.thirdParty, allowPrivate = allowPrivate, maxResultChars = FreeTiers.resultCap(model, GraphPolicy.DEFAULT_RESULT_CHARS)), confirm)
        val phoneTools = buildList {
            if (kind == RunKind.QUICK) add(PhoneTools.escalate)
            if (kind == RunKind.WAKE) { add(PhoneTools.speak); add(PhoneTools.stayQuiet); add(PhoneTools.offloadLater) }
            add(PhoneTools.quietUntil)
            if (searchHere != null) add(PhoneTools.searchHere)
        }
        val messages = ArrayList<ChatMessage>()
        fun system(known: String) =
            SkillText.build(
                tz, profileText(profile), nowLocal, maxCalls, model.provider.thirdParty,
                known = known, eventId = eventId, deep = kind == RunKind.DEEP, alreadySaved = alreadySaved,
                wake = if (kind == RunKind.WAKE) wake.orEmpty() else null, voice = voice, brief = kind == RunKind.BRIEF,
                // 19/5.1 a quick read-only run reads the lean lane; it always has the fast reads it relies on
                read = readOnly && kind == RunKind.QUICK && fastReads != null,
            ) + (if (readOnly) "\n\n" + READ_ONLY else "") + (if (readOnly && kind == RunKind.WAKE) "\n" + WAKE_READ_ONLY else "") + (if (readOnly && fastReads != null) "\n" + FastReads.PREFER else "")
        messages += ChatMessage.System(system(known))
        // 19/5.5 the system text without the working set, made only if a request has to shrink that far
        val leanSystem = { if (known.isBlank()) null else system("") }
        messages += history
        messages += ChatMessage.User(request)
        // 19/5.2 where the run's own messages start: earlier rounds' tool results after this are shortened for a small model
        val runStart = messages.size

        var calls = 0
        var wrote = false
        var errorsInARow = 0
        var rounds = 0
        val saved = ArrayList<String>()
        var quietUntil: String? = null
        val offloaded = ArrayList<Pair<String, String>>()
        fun result(text: String, stopped: String? = null, escalation: String? = null, spoken: String? = null, quiet: String? = null, outOfCalls: Boolean = false) =
            RunResult(text, calls, wrote, stopped, tz, escalation, spoken, quiet, saved.toList(), quietUntil, outOfCalls, offloaded.toList())

        while (true) {
            val offerTools = calls < maxCalls
            onStep("Asking $model" + if (rounds > 0) " (round ${rounds + 1})…" else "…")
            val asked = TimeSource.Monotonic.markNow()
            // The phone's own tools stay on offer after the graph budget is spent: a wake must still be able to end with speak or stay quiet.
            val graphTools = if (readOnly) tools.definitions.filter { it.name != WRITE_TOOL } + (if (fastReads != null) FastReads.definitions else emptyList()) else tools.definitions
            val offered = (if (offerTools) graphTools else emptyList()) + phoneTools
            val compacted = if (FreeTiers.small(model)) ToolResults.compact(messages, runStart) else messages
            if (compacted !== messages) JarvisLog.i("Memory", "shortened ${compacted.indices.count { compacted[it] !== messages[it] }} earlier tool result(s) for $model")
            // 19/4.1 + 19/5.5 sized before it is sent, and shrunk in a set order when it would not fit; too big even then, the next model takes it
            val fit = RequestFit.fit(model, compacted, history.size, leanSystem, offered, limitOf(model))
            if (fit.steps.isNotEmpty()) JarvisLog.i("Memory", "made the request fit $model: ${fit.steps.joinToString("; ")} (about ${fit.tokens} of ${fit.limit} tokens)")
            if (!fit.fits) throw LlmException(
                "$model: the request is too big for this model even after shrinking (about ${fit.tokens} tokens; it takes ${fit.limit}).", tooLarge = true,
                brief = "too big for this model even after shrinking (about ${fit.tokens} of ${fit.limit} tokens)",
            )
            val reply = chat.chat(model, fit.messages, offered, modelTimeoutMs)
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
                    PhoneTools.OFFLOAD_LATER -> {
                        val ask = PhoneTools.arg(call, "request")
                        if (ask.isNotEmpty()) offloaded += ask to PhoneTools.arg(call, "reason").ifEmpty { "needs the deep side" }
                        onTrace("For the Gemini app later: ${ask.take(100)}")
                        messages += ChatMessage.ToolResult(call.id, call.name, "Queued for the Gemini app. Carry on: end with speak or stay_quiet.")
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
                val reader = fastReads
                val out = when {
                    readOnly && call.name == WRITE_TOOL -> ToolOutput(READ_ONLY_REFUSAL, isError = true)
                    readOnly && reader != null && call.name in FastReads.NAMES -> FastReads.execute(call, reader, !model.provider.thirdParty || allowPrivate, FreeTiers.resultCap(model, FastReads.MAX_RESULT_CHARS))
                    else -> tools.execute(call)
                }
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
