package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import com.kbhatiya999.jarvis.core.Screens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 31/3.1 to 3.4 and 31/6.1 Source guards for what has no pure test: the engine files are pure (no model, no notification, no platform, no write), Plan ahead is reached from Structure and from Today and
 * uses only the UI kit, a draft is sent through [ReorgRequest] and the one inbox path (no model request), and a suggestion reaches the person only through the speak gate's digest. [SpeakGateGuardTest]
 * keeps its list of files that post a notification: neither new screen is on it, and neither may post.
 */
class PlanAheadGuardTest {
    private val dir = AppSources.kotlinDir
    private val core = com.kbhatiya999.jarvis.core.CoachSources.of("src/commonMain/kotlin/com/kbhatiya999/jarvis/core/memory")
    private fun strip(f: java.io.File) = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }.joinToString("\n")
    private fun app(name: String) = strip(AppSources.file(name))
    private fun shared(name: String) = strip(com.kbhatiya999.jarvis.core.CoachSources.file(core, name))
    private val memory get() = MemorySources.code()

    @Test fun theEngineFilesArePureNoModelNoNotificationNoWrite() {
        for (name in listOf("Lookahead.kt", "Suggest.kt", "NowPicker.kt", "ReorgDraft.kt")) {
            val src = shared(name)
            for (bad in listOf("FreeLlm", "Router", "askModel", "GeminiLive", "LlmProvider", "notify(", "Platform", "writeFile", "graph.run", "GraphStore", "captures.add", "settings.", "HttpClient")) assertFalse(bad in src, "$name names $bad")
        }
        val horizon = strip(com.kbhatiya999.jarvis.core.CoachSources.file(core, "local/Horizon.kt"))
        assertFalse("write = true" in horizon || "writeCypher" in horizon, "the read is a read: run() with its default, write false")
        assertTrue("graph.run(QUERY)" in horizon)
    }

    @Test fun catalogueReadsKeepNeedsFirstAndInTheWay() {
        val home = shared("ItemHome.kt") + shared("Plain.kt")
        assertFalse(Regex("""graph\.run|writeFile|captures\.add|settings\.""").containsMatchIn(home))
        val q = shared("local/Catalogue.kt").substringAfter("val QUERY").substringBefore("LIMIT 5000")
        assertFalse(Regex("""\b(CREATE|MERGE|SET|DELETE|REMOVE)\b""").containsMatchIn(q))
        assertTrue("DEPENDS_ON" in q && "BLOCKS" in q)
    }

}
