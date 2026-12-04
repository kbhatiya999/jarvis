package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.LiveSession
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 16/5.1: the names from memory go to the voice's transcription as `customVocabulary`, so they are heard as names. */
class VocabularyTest {
    private val jarvis = Jarvis.setUp(FakePlatform())
    private val platform get() = jarvis.platform as FakePlatform

    private fun e(id: String, kind: String, title: String, updated: Long = 0, status: String? = "active", archived: Boolean = false, vis: String = "normal") =
        CatalogueEntry(id, listOf(kind), title, null, status, vis, updated, archived)

    @Test fun peopleFirstThenAreasAndProjectsRecentFirstNothingEndedAndNoSentences() {
        val cat = listOf(
            e("p1", "Project", "Jarvis app", updated = 5),
            e("p2", "Project", "Kubernetes migration", updated = 9),
            e("p3", "Project", "Old site", status = "done"),
            e("p4", "Project", "Archived thing", archived = true),
            e("t1", "Task", "Remember to call the bank about the card"),
            e("a1", "Area", "Health"),
            e("x1", "Person", "Priya Sharma"),
            e("x2", "Person", "priya sharma."),
            e("r1", "Resource", "Bhagavad Gita"),
        )
        val v = Vocabulary.of(cat, listOf("KB", "Anand"))
        assertEquals(listOf("KB", "Anand", "Priya Sharma", "Health", "Kubernetes migration", "Jarvis app", "Bhagavad Gita"), v)
        assertNull(Vocabulary.term("a very long title that is really a sentence"))
        assertNull(Vocabulary.term("42"))
        assertEquals("Gym", Vocabulary.term(" Gym. "))
        assertEquals(Vocabulary.MAX_TERMS, Vocabulary.of((1..300).map { e("n$it", "Note", "Name $it") }, emptyList()).size, "about a hundred: what works best")
    }

    private class Audio : AudioIO {
        override fun startCapture(onChunk: (ByteArray) -> Unit) {}
        override fun stopCapture() {}
        override fun play(pcm: ByteArray) {}
        override fun flush() {}
        override fun remainingMs() = 0L
        override fun shutdown() {}
    }

    private class Quiet : LiveSession.Listener {
        override fun onReady() {}
        override fun onUserText(delta: String) {}
        override fun onJarvisText(delta: String) {}
        override fun onTurnComplete() {}
        override fun onInterrupted() {}
        override fun onClosed(reason: String?) {}
        override fun onEndRequested() {}
    }

    private fun transcription(s: LiveSession) = (s.setupMessage()["setup"] as JsonObject)["inputAudioTranscription"] as JsonObject

    @Test fun theSetupCarriesTheVocabularyBesideTheLanguagesAndARefusalIsRetriedWithout() {
        val s = LiveSession(jarvis, "key", "prompt", Quiet(), audioOverride = Audio())
        assertFalse("customVocabulary" in transcription(s), "none set: none sent")
        s.vocabulary = listOf("Priya Sharma", "Kubernetes")
        val t = transcription(s)
        assertEquals(listOf("Priya Sharma", "Kubernetes"), t["customVocabulary"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertTrue("languageCodes" in t)
        val refused = LiveSession.Drop(1007, "Invalid JSON payload received. Unknown name \"customVocabulary\"", null)
        assertTrue(LiveSession.dropVocabulary(refused, everReady = false, hasVocabulary = true))
        assertFalse(LiveSession.dropVocabulary(refused, everReady = true, hasVocabulary = true), "after a ready connection it is not about the setup")
        assertFalse(LiveSession.dropVocabulary(refused, everReady = false, hasVocabulary = false))
        assertFalse(LiveSession.dropVocabulary(LiveSession.Drop(1011, "Resource has been exhausted", null), everReady = false, hasVocabulary = true))
    }

    @Test fun memoryGivesTheNamesUnlessSwitchedOffOrTheModelRefusedThem() {
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also { m ->
            m.settings.apply {
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"; neo4jUser = "neo4j"; neo4jPassword = "pw"; graphReady = true; skillAdded = true
                voiceVocabulary = true; vocabularyRefusedBy = ""
            }
        }
        m.catalogue.value = Catalogue.Saved(listOf(e("x1", "Person", "Priya Sharma")), platform.now, "api:neo4j+s://test.databases.neo4j.io/" + m.settings.neo4jDatabase)
        assertEquals(listOf("Anand", "Priya Sharma"), m.vocabulary(listOf("Anand"), LiveSession.MODEL))
        m.settings.vocabularyRefusedBy = LiveSession.MODEL
        assertEquals(emptyList(), m.vocabulary(listOf("Anand"), LiveSession.MODEL), "refused once: not sent to that model again")
        assertEquals(listOf("Anand", "Priya Sharma"), m.vocabulary(listOf("Anand"), "models/another-live"), "another model may take it")
        m.settings.vocabularyRefusedBy = ""; m.settings.voiceVocabulary = false
        assertEquals(emptyList(), m.vocabulary(listOf("Anand"), LiveSession.MODEL))
        m.settings.voiceVocabulary = true
    }
}
