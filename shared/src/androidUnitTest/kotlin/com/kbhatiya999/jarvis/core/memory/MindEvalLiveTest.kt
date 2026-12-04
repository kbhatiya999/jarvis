package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import dev.freellm.ChatClient
import dev.freellm.ChatMessage
import dev.freellm.Grade
import dev.freellm.ModelRef
import dev.freellm.OpenAiCompatClient
import dev.freellm.Provider

/**
 * 16/7.1: runs the eval set ([EvalSet]) on a real model, [RUNS] times, and records the result in `eval/last-run.json` with the hash of the
 * mind's prompts (the pin [EvalSetTest] holds). Skipped unless a model and its key are given:
 *
 *   JARVIS_EVAL_MODEL=gemini:gemini-3.8-flash  JARVIS_EVAL_KEY=...  [JARVIS_EVAL_RUNS=3]  [JARVIS_EVAL_GAP_S=6]
 *   and for the memory questions, the owner's memory, read only: JARVIS_EVAL_NEO4J_URL=neo4j+s://...  JARVIS_EVAL_NEO4J_USER=...  JARVIS_EVAL_NEO4J_PASSWORD=...
 *
 * The talks go through the mind exactly as a talk does at its end (one notes call on the whole talk, then the sweep when it is long, then
 * [Questions.mark]); the questions through the read-only skill run with the fast reads, as `consult_mind` behind the wall. Prints ids and
 * counts; the file records numbers only, and a personal case only as `personal#n`.
 *
 * Free models are busy or rate-limited often, so every call goes through [EvalSet.Caller]: one call per JARVIS_EVAL_GAP_S seconds and
 * [WAITS_MS] between tries. A case the model still never answered is an error, kept apart from the scores, and a run with any error is
 * printed but not recorded (the pin keeps waiting for a whole run).
 */
class MindEvalLiveTest {
    private val modelArg = System.getenv("JARVIS_EVAL_MODEL")
    private val key = System.getenv("JARVIS_EVAL_KEY")
    private val runs = System.getenv("JARVIS_EVAL_RUNS")?.toIntOrNull() ?: RUNS
    private val caller = EvalSet.Caller((System.getenv("JARVIS_EVAL_GAP_S")?.toLongOrNull() ?: GAP_S) * 1000, WAITS_MS, System::currentTimeMillis, QUOTA_STOP) { kotlinx.coroutines.delay(it) }

    private fun model(): ModelRef {
        val provider = Provider.entries.first { it.name.equals(modelArg!!.substringBefore(':'), ignoreCase = true) }
        return ModelRef(provider, modelArg!!.substringAfter(':'))
    }

    /** A talk's list as the Capture would hold it: the notes call, the sweep when long, marked. Mirrors Memory.followTalkNow and sweepTalk on one model. */
    private suspend fun draft(chat: ChatClient, model: ModelRef, case: EvalSet.TalkCase): List<Proposals.Proposal> {
        val talk = case.talk()
        val reply = caller.call { chat.chat(model, listOf(ChatMessage.System(Mind.SYSTEM), ChatMessage.User(Mind.request(talk, "", case.now, privateWithheld = false))), emptyList(), Mind.TIMEOUT_MS) }.text.orEmpty()
        talk.proposals = Proposals.read(reply, talk)?.proposals ?: return emptyList<Proposals.Proposal>().also { println("  ${case.id}: no JSON in the reply") }
        if (talk.transcript().length >= Mind.SWEEP_MIN_CHARS) {
            val parts = Mind.parts(talk, Mind.partChars(talk.proposals))
            parts.forEachIndexed { i, part ->
                val r = caller.call { chat.chat(model, listOf(ChatMessage.System(Mind.SWEEP_SYSTEM), ChatMessage.User(Mind.sweepRequest(talk.proposals, part, i, parts.size))), emptyList(), Mind.TIMEOUT_MS) }.text.orEmpty()
                talk.proposals = Proposals.mergeSweep(talk.proposals, r, talk) ?: talk.proposals
            }
        }
        return Questions.mark(talk.proposals)
    }

    @Test fun theEvalSetOnARealModel() = runBlocking {
        if (modelArg.isNullOrBlank() || key.isNullOrBlank()) { println("MindEvalLiveTest skipped: set JARVIS_EVAL_MODEL and JARVIS_EVAL_KEY"); return@runBlocking }
        val model = model()
        val http = HttpClient { install(HttpTimeout) }
        val chat = OpenAiCompatClient(http) { if (it == model.provider) key else null }
        val talkFiles = EvalSet.files("talks").map { (where, text) -> where to EvalSet.talks(text) }
        val personal = talkFiles.filter { it.first.startsWith("personal") }.flatMap { it.second }.mapIndexed { i, c -> c.id to "personal#${i + 1}" }.toMap()
        val cases = talkFiles.flatMap { it.second }
        val allRuns = (1..runs).map { run ->
            println("run $run of $runs on ${model.provider.label} ${model.id}")
            cases.map { c ->
                val s = try { EvalSet.score(c, draft(chat, model, c)) } catch (e: Exception) { EvalSet.errored(c, e.message ?: e.toString()) }
                println("  ${personal[c.id] ?: c.id}: " + when {
                    s.error != null -> "ERROR (not scored): ${s.error.take(120)}"
                    s.clean -> "ok"
                    else -> "missed ${s.missed} wrong target ${s.wrongTarget} invented ${s.invented.size} flag ${s.flagWrong} forbidden ${s.forbidden.size}"
                })
                s
            }
        }
        val summaries = allRuns.map(EvalSet::summary)
        val flaky = EvalSet.flaky(allRuns).map { personal[it] ?: it }
        summaries.forEachIndexed { i, s ->
            println(if (s.errors == cases.size) "run ${i + 1}: nothing scored, all ${s.errors} talks errors"
            else "run ${i + 1}: precision %.2f recall %.2f, %d invented, %d wrong targets, %d missed, %d errors (not scored)".format(s.precision, s.recall, s.invented, s.wrongTargets, s.missed, s.errors))
        }
        println("flaky: $flaky")

        // the memory questions, on the owner's memory, read only
        var asked = 0; var passed = 0; var questionErrors = 0
        val url = System.getenv("JARVIS_EVAL_NEO4J_URL")
        val questions = EvalSet.files("questions").flatMap { EvalSet.questions(it.second) }.filter { !it.skip }
        if (!url.isNullOrBlank() && questions.isNotEmpty()) {
            val graph = WalledGraph(Neo4jClient(http) { Neo4jConnection(url, System.getenv("JARVIS_EVAL_NEO4J_USER") ?: "neo4j", System.getenv("JARVIS_EVAL_NEO4J_PASSWORD").orEmpty()) }) { true }
            val runtime = SkillRuntime(chat, graph).also { it.fastReads = GraphReader(graph) }
            repeat(runs) { run ->
                for (q in questions) {
                    val answer = try { caller.call { runtime.run(q.question, model, "now", readOnly = true, allowPrivate = !model.provider.thirdParty) }.text } catch (e: Exception) {
                        questionErrors++; println("  question run ${run + 1} ${q.kind.name.lowercase()}: ERROR (not scored): ${e.message?.take(120)}"); continue
                    }
                    val s = EvalSet.score(q, answer)
                    asked++; if (s.pass) passed++
                    println("  question run ${run + 1} ${q.kind.name.lowercase()}: ${if (s.pass) "pass" else "fail (${s.why})"}")
                }
            }
        } else println("memory questions skipped (no JARVIS_EVAL_NEO4J_URL, or no question without skip)")

        val errors = summaries.sumOf { it.errors } + questionErrors
        println("${caller.retries} call(s) tried again after a wait")
        if (caller.quotaGone) println("STOPPED calling: the quota gave out on $QUOTA_STOP calls in a row (likely the day's free requests); run it again after the reset (midnight Pacific for Gemini) or with another model")
        if (errors > 0) {
            println("NOT recorded in eval/last-run.json: $errors call(s) never answered after the retries; run it again when the free tier is quieter (or raise JARVIS_EVAL_GAP_S)")
            return@runBlocking
        }
        fun avg(f: (EvalSet.Summary) -> Double) = JsonPrimitive("%.3f".format(summaries.map(f).average()).toDouble())
        fun min(f: (EvalSet.Summary) -> Double) = JsonPrimitive("%.3f".format(summaries.minOf(f)).toDouble())
        val grade = Grades.of(
            summaries.map { it.precision }.average(), summaries.map { it.recall }.average(),
            summaries.sumOf { it.invented }, summaries.sumOf { it.wrongTargets }, summaries.sumOf { it.forbidden },
        )
        val record = JsonObject(mapOf(
            "prompt_hash" to JsonPrimitive(EvalSet.promptHash()),
            "model" to JsonPrimitive("${model.provider.name.lowercase()}:${model.id}"),
            "date" to JsonPrimitive(java.time.LocalDate.now().toString()),
            "runs" to JsonPrimitive(runs),
            "talks" to JsonPrimitive(cases.size),
            "personal_talks" to JsonPrimitive(personal.size),
            "precision_mean" to avg { it.precision }, "precision_min" to min { it.precision },
            "recall_mean" to avg { it.recall }, "recall_min" to min { it.recall },
            "invented" to JsonPrimitive(summaries.sumOf { it.invented }), "wrong_targets" to JsonPrimitive(summaries.sumOf { it.wrongTargets }),
            "missed" to JsonPrimitive(summaries.sumOf { it.missed }), "flag_wrong" to JsonPrimitive(summaries.sumOf { it.flagWrong }),
            "forbidden" to JsonPrimitive(summaries.sumOf { it.forbidden }),
            "flaky" to JsonArray(flaky.map { JsonPrimitive(it) }),
            "questions_asked" to JsonPrimitive(asked), "questions_passed" to JsonPrimitive(passed),
            // 20/2.3: the grade this earns for the mind, tied to the prompts as they are now (the app's own short hash of them)
            "grade" to JsonPrimitive(grade.name), "grade_hash" to JsonPrimitive(MindPrompts.hash()),
        ))
        EvalSet.lastRun.writeText(record.toString().replace(",\"", ",\n  \"").replaceFirst("{", "{\n  ").removeSuffix("}") + "\n}\n")
        println("recorded in eval/last-run.json")
        println("grade for the mind: $grade. To use it, add to Grades.shipped: GradeRecord(ModelRef(Provider.${model.provider.name}, \"${model.id}\"), ModelPool.Role.MIND, Grade.$grade, \"${MindPrompts.hash()}\", \"${java.time.LocalDate.now()}\")")
    }

    /**
     * The owner's own talks as draft cases: the newest Captures (at most 25) from their memory, read only, into `eval/personal/talks-draft.json`
     * (out of git), each with the mind's list as a first guess at the right changes. The owner corrects the list (the right action, target and
     * words) and moves the case into `eval/personal/talks.json`. Skipped unless JARVIS_EVAL_EXPORT=1 and JARVIS_EVAL_NEO4J_URL are set.
     */
    @Test fun theOwnersCapturesAsDraftCases() = runBlocking {
        val url = System.getenv("JARVIS_EVAL_NEO4J_URL")
        if (System.getenv("JARVIS_EVAL_EXPORT") != "1" || url.isNullOrBlank()) { println("draft export skipped: set JARVIS_EVAL_EXPORT=1 and JARVIS_EVAL_NEO4J_URL"); return@runBlocking }
        val graph = WalledGraph(Neo4jClient(HttpClient { install(HttpTimeout) }) { Neo4jConnection(url, System.getenv("JARVIS_EVAL_NEO4J_USER") ?: "neo4j", System.getenv("JARVIS_EVAL_NEO4J_PASSWORD").orEmpty()) }) { true }
        val r = graph.run("MATCH (c:Capture) RETURN c.id AS id, c.transcript AS transcript, c.proposals AS proposals ORDER BY c.started_at DESC LIMIT 25")
        val drafts = r.rows.map { row ->
            val v = r.fields.zip(row.map { (it as? JsonPrimitive)?.content }).toMap()
            val turns = mutableListOf<Pair<String, String>>()
            for (line in v["transcript"].orEmpty().lines()) {
                when {
                    line.startsWith("User: ") -> turns += line.removePrefix("User: ") to ""
                    line.startsWith("Jarvis: ") && turns.isNotEmpty() && turns.last().second.isEmpty() -> turns[turns.size - 1] = turns.last().first to line.removePrefix("Jarvis: ")
                    line.startsWith("Jarvis: ") -> turns += "" to line.removePrefix("Jarvis: ")
                }
            }
            val guessed = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(v["proposals"] ?: "[]") as JsonArray }.getOrDefault(JsonArray(emptyList()))
            JsonObject(mapOf(
                "id" to JsonPrimitive("talk-" + v["id"].orEmpty().takeLast(8)),
                "note" to JsonPrimitive("DRAFT from the inbox: correct the expected list, then move this case into talks.json"),
                "known" to JsonArray(emptyList()),
                "talk" to JsonArray(turns.map { (u, j) -> JsonObject(mapOf("user" to JsonPrimitive(u), "jarvis" to JsonPrimitive(j))) }),
                "expected" to JsonArray(guessed.mapNotNull { g ->
                    val o = g as? JsonObject ?: return@mapNotNull null
                    fun s(k: String) = (o[k] as? JsonPrimitive)?.content
                    JsonObject(buildMap {
                        put("action", JsonPrimitive(s("action") ?: "note"))
                        s("target")?.substringBefore(':')?.trim()?.let { put("target", JsonPrimitive(it)) }
                        put("mentions", JsonArray(Proposals.normalize(s("what").orEmpty()).split(' ').filter { it.length > 3 }.take(2).map { JsonPrimitive(it) }))
                    })
                }),
                "never" to JsonArray(emptyList()),
            ))
        }
        val out = java.io.File(EvalSet.root, "personal/talks-draft.json")
        out.parentFile.mkdirs()
        out.writeText(JsonArray(drafts).toString() + "\n")
        println("${drafts.size} draft case(s) in eval/personal/talks-draft.json (out of git); a target needs its item in known to count")
    }

    companion object {
        const val RUNS = 3
        /** Seconds between calls: 10 a minute, inside the free per-minute limits. */
        const val GAP_S = 6L
        /** The waits before each try again of a busy, timed-out or rate-limited call. */
        val WAITS_MS = listOf(15_000L, 30_000L, 60_000L)
        /** After this many calls in a row given up on the quota, no more are made. */
        const val QUOTA_STOP = 3
    }
}
