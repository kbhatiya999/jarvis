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
 * 09/2.5: "journal: ..." and "open the journal", said to the voice model, are free calls: it keeps their own words and shows the screen, with no model behind them and no promise the memory
 * did not make.
 */
class VoiceJournalTest {
    private val jarvis = Jarvis.setUp(FakePlatform())

    private fun voiceCall(name: String, vararg args: Pair<String, String>): JsonObject {
        var out: JsonObject? = null
        jarvis.tools.call(name, JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) })) { out = it }
        return assertNotNull(out, "the call answered at once")
    }

    private fun on() { jarvis.memory.settings.skillAdded = true }

    @Test fun theJournalToolsAreOfferedOnlyWhenMemoryIsOn() {
        jarvis.memory.settings.skillAdded = false
        if (!jarvis.memory.enabled) {
            val off = jarvis.tools.declarations.toString()
            assertFalse("save_journal" in off || "show_screen" in off)
        }
        on()
        val tools = jarvis.tools.declarations.toString()
        assertTrue("save_journal" in tools && "show_screen" in tools && "calendar, lists, areas, chat, review, journal, settings, or item" in tools, tools)
        assertTrue("their own words" in tools, "the model is told to keep their words, not a summary")
    }

    @Test fun showScreenAsksTheAppAndSaysItIsThereWhenTheyLook() {
        on()
        val r = voiceCall("show_screen", "screen" to "the journal")
        assertTrue((r["result"] as JsonPrimitive).content.startsWith("Asked the app to open the journal"), r.toString())
        val req = assertNotNull(jarvis.memory.screenRequest.value)
        assertEquals("journal", req.screen)
        jarvis.memory.screenRequestHandled(req)
        assertNull(jarvis.memory.screenRequest.value)
    }

    /** 90/4.1 "show my week": the request carries the page, and the reply names it. */
    @Test fun aPageIsAskedForInsideItsScreen() {
        on()
        val r = voiceCall("show_screen", "screen" to "week")
        assertTrue((r["result"] as JsonPrimitive).content.startsWith("Asked the app to open Week"), r.toString())
        val req = assertNotNull(jarvis.memory.screenRequest.value)
        assertEquals("calendar", req.screen)
        assertEquals("Week", req.page)
        jarvis.memory.screenRequestHandled(req)
    }

    @Test fun anUnknownScreenIsRefusedInWords() {
        on()
        val r = voiceCall("show_screen", "screen" to "the moon")
        assertTrue((r["error"] as JsonPrimitive).content.contains("journal"), r.toString())
        assertNull(jarvis.memory.screenRequest.value)
    }

    @Test fun anEntryThatCannotBeWrittenIsNeverSaidToBeSaved() {
        on()
        jarvis.memory.settings.graphReady = false
        val r = voiceCall("save_journal", "text" to "a long day", "mood" to "tired", "visibility" to "private")
        val error = (r["error"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        // The reply may arrive a moment later (the write is asynchronous); either way it is an error that says nothing was saved.
        assertTrue(r["result"] == null, r.toString())
        assertTrue("not saved" in error || "not connected" in error, error)
    }

    /** Step 8.2: save_journal defaults visibility to private without blocking to ask every time, while allowing private, normal, or vault. */
    @Test fun aSpokenJournalEntryDefaultsToPrivateAndAllowsPrivateNormalOrVault() {
        on()
        jarvis.memory.settings.graphReady = false
        val tools = jarvis.tools.declarations.toString().lowercase()
        assertTrue("defaults to private" in tools && "private" in tools && "normal" in tools && "vault" in tools, tools)
        val none = voiceCall("save_journal", "text" to "a long day", "mood" to "tired")
        val error = (none["error"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        assertTrue("visibility" !in error.lowercase() && "private or normal" !in error.lowercase(), "does not block asking for visibility: $none")
        assertTrue("not connected" in error, "reached journal write gate directly with default private visibility: $none")
    }
}
