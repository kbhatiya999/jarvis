package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 30/3.1 Every unprompted notification path asks the gate. It reads the sources: the paths that raise something Jarvis chose to raise call `admit(` (or are the talk the gate already admitted), and every
 * file that posts a notification is in the classified list below, so a new one has to be classified here by whoever adds it (and the handover, page 30/3.1, lists them).
 */
class SpeakGateGuardTest {
    private val app = AppSources.kotlinDir
    private val core = com.kbhatiya999.jarvis.core.CoachSources.of("../shared/src/commonMain/kotlin/com/kbhatiya999/jarvis/core")
    private fun lines(f: java.io.File) = f.readLines().filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || it.trim().startsWith("/*") }
    private fun appCode(name: String) = lines(AppSources.file(name)).joinToString("\n")
    private fun memory() = MemorySources.code()

    /** The body of the function that starts at the first line containing [header], up to the next function at the same indent. */
    private fun body(code: String, header: String): String {
        val start = code.indexOf(header); assertTrue(start >= 0, "30/3.1 $header exists")
        val indent = code.substring(code.lastIndexOf('\n', start) + 1, start).takeWhile { it == ' ' }
        val end = Regex("\n$indent(private |internal |override |suspend )*fun ").find(code, start + header.length)?.range?.first ?: code.length
        return code.substring(start, end)
    }

    @Test fun theNoticesThatAreNotTalksAskTheGate() {
        val m = memory()
        // 30/4.3 'N changes ready' is no notification per talk any more: the one quiet notification a day at the sort time asks, and nothing else posts it
        assertTrue("admit(SpeakPolicy.Origin.DAILY_NOTICE" in body(m, "fun Memory.dailyNoticeImpl("), "30/4.3 the daily notice asks")
        assertTrue("handOffHost" !in body(m, "fun Memory.changesReadyImpl(") && "admit(" !in body(m, "fun Memory.changesReadyImpl("), "30/4.3 a captured talk posts nothing by itself")
        assertEquals(1, Regex("""handOffHost\?\.changesReady\(""").findAll(m).count(), "30/4.3 only the daily notice posts 'Waiting for Gemini'")
        assertTrue("admit(SpeakPolicy.Origin.ANSWER_READY" in body(m, "fun Memory.followUp("), "30/3.1 the answer that arrived later asks")
        assertTrue("admit(" in body(appCode("GeminiHandOff.kt"), "fun offer("), "30/3.1 the 'Open Gemini' card asks")
        assertTrue("memory.admit(" in body(appCode("GeminiAccountWatcher.kt"), "fun say("), "30/3.1 the helper's notice asks")
        assertTrue("memory.admit(" in body(appCode("ActiveModeService.kt"), "fun lateToolResult("), "30/3.1 a tool result that came late asks")
    }

    /** A talk is gated before the model: the wake asks `SpeakPolicy.decide` before it runs one, and the old rule is gone. */
    @Test fun theWakeAsksTheGateBeforeTheModelAndTheOldRuleIsGone() {
        val wake = body(memory(), "suspend fun Memory.wakeNow(")
        val gate = wake.indexOf("SpeakPolicy.decide("); val model = wake.lastIndexOf("runWake(") // the night sort runs a model before it, and asks for nothing: it is the phone sorting, not an interruption
        assertTrue(gate in 0 until model, "30/3.1 the gate comes before the model run")
        assertTrue("SpeakPolicy.hold(" in wake, "30/3.1 the holds are the gate's")
        assertTrue("mustStayQuiet" !in memory() && "mustStayQuiet" !in lines(com.kbhatiya999.jarvis.core.CoachSources.file(core, "memory/Wake.kt")).joinToString("\n"), "30/3.1 mustStayQuiet is gone: SpeakPolicy.hold replaced it")
    }

    /**
     * Every file that posts a notification, classified. "gated" calls the gate itself; "delivery" only delivers what the gate admitted (a talk it chose a notification for, an answer it let through); "own" is the
     * person's own doing (a timer they set, a message from a contact, the test button, the service's standing notification).
     */
    @Test fun everyFileThatPostsANotificationIsClassified() {
        val classified = mapOf(
            "ActiveModeService.kt" to "gated: the late result; own: the standing notification and the asleep note",
            "AndroidPlatform.kt" to "delivery: Platform.notify, called only by gated paths and by the person's own timers and contacts",
            "AndroidProactive.kt" to "delivery: offerTalk and offerHandOff are what a gated talk becomes when it cannot be spoken",
            "CalendarAlarms.kt" to "own: the person's own appointments, deadlines and reminders (86/1.3), which notify at once",
            "GeminiHandOff.kt" to "gated: offer() asks; changesReady is called only after Memory.changesReady asked",
            "GeminiAccountWatcher.kt" to "gated: say() asks; own: standing Accessibility status notification",
            "A11yReminders.kt" to "own: the accessibility-off reminders (72/1.4, 72/1.6): the person turned it off, and a forgotten off is the risk; capped, silent, never at night",
            "SelfCheck.kt" to "own: the test-notification button",
            "VoiceChatService.kt" to "own: the foreground notification of a chat the person started",
        )
        val posting = AppSources.kotlinFiles().filter { f -> f.readText().let { "nm.notify(" in it || ".notify(NOTIFICATION" in it || "startForeground(" in it } }.map { it.name }.sorted()
        // RoutineListener only reads notifications (it matched by name before 30/3): it must not post
        assertEquals(classified.keys.sorted(), posting, "30/3.1 a file posts a notification that is not classified: add it to this list and to handover page 30/3.1")
        // The contact relay's messages are the person's contacts' doing, not Jarvis's own initiative: ungated on purpose (page 30/3.1).
        val relay = lines(com.kbhatiya999.jarvis.core.CoachSources.file(core, "Relay.kt")).joinToString("\n")
        assertTrue("platform.notify(" in relay && "admit(" !in relay, "30/3.1 the relay is classified own")
    }

    @Test fun theThreeFiveSeamsExist() {
        val service = appCode("ActiveModeService.kt")
        assertTrue("openedTalkLimit" in service && "addressedThisTalk" in service, "30/3.5 the 45 s limit and the addressed turn")
        assertTrue("talkEnded(" in service, "30/3.2 the service settles the ledger when a talk ends")
        assertTrue("\"reason\"" in lines(com.kbhatiya999.jarvis.core.CoachSources.file(core, "Tools.kt")).joinToString("\n") && "not_now" in lines(com.kbhatiya999.jarvis.core.CoachSources.file(core, "LiveSession.kt")).joinToString("\n"), "30/3.5 'not now' ends the talk with a reason")
    }
}
