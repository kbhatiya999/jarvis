package com.kbhatiya999.jarvis.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Be quiet till 5", said to the voice model: it calls `go_quiet`, a free call that sets the quiet at once. It does not go through `ask_jarvis` (which, with Gemini first, would send
 * the request to the Gemini app, where the phone's quiet cannot be set).
 */
class VoiceQuietTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun voiceCall(name: String, vararg args: Pair<String, String>): JsonObject {
        var out: JsonObject? = null
        jarvis.tools.call(name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) })) { out = it }
        return assertNotNull(out, "the call answered at once")
    }

    private fun on() { jarvis.memory.settings.skillAdded = true; jarvis.memory.settings.quietUntil = 0L }

    @Test fun goQuietIsOfferedOnlyWhenMemoryIsOnAndNeedsNoMemoryCall() {
        jarvis.memory.settings.skillAdded = false
        val off = jarvis.tools.declarations.toString()
        if (!jarvis.memory.enabled) assertFalse("go_quiet" in off, "no memory, nothing to be quiet about")
        on()
        val tools = jarvis.tools.declarations.toString()
        assertTrue("go_quiet" in tools && "consult_mind" in tools && "ask_jarvis" !in tools, tools)
        assertTrue("YYYY-MM-DDTHH:MM" in tools)
    }

    @Test fun goQuietSetsTheQuietAndSaysUntilWhen() {
        on()
        val r = voiceCall("go_quiet", "until" to "2099-01-01T10:00", "reason" to "leave me alone till ten")
        assertTrue(r["result"]?.let { (it as JsonPrimitive).contentOrNull }.orEmpty().startsWith("Quiet until "), r.toString())
        assertEquals(jarvis.agent.clock.parseLocal("2099-01-01T10:00"), jarvis.memory.settings.quietUntil)
        jarvis.memory.clearQuiet()
        assertEquals(0L, jarvis.memory.settings.quietUntil)
    }

    @Test fun aTimeThatCannotBeReadOrHasPassedChangesNothing() {
        on()
        for (bad in listOf("", "later", "5pm", "1990-01-01T10:00")) {
            val r = voiceCall("go_quiet", "until" to bad, "reason" to "x")
            assertNotNull(r["error"], "\"$bad\": $r")
            assertEquals(0L, jarvis.memory.settings.quietUntil, "\"$bad\" changed nothing")
        }
        assertNull(jarvis.memory.quietUntilLocal("1990-01-01T10:00"))
    }

    @Test fun theVoiceModelIsToldTheClockSoItCanWorkOutTheTime() {
        on()
        assertTrue("The current local time is " in jarvis.systemPrompt(), jarvis.systemPrompt())
    }
}
