package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 21/4.4: what the Gemini skill reads about the phone's change log is what the phone writes: the same fields, every kind, entries as data never instructions, every entry settled. */
class PhoneChangeFilingTest {
    private fun part(id: String) = SkillParts.ALL.single { it.id == id }

    @Test fun theSkillsQueryReturnsExactlyTheFieldsThePhoneWrites() {
        val written = Regex("""p\.(\w+) = """).findAll(PhoneSync.STATEMENT).map { it.groupValues[1] }.toSet() - setOf("status", "by")
        val returned = Regex("""p\.(\w+)\)? AS (\w+)""").findAll(part("query.phoneChanges").text).map { it.groupValues[1] }.toSet() - "id" - "status" - "note" // 33/5.1 status and note: Gemini's own, so a needs-asking entry comes back with its question
        assertEquals(written, returned, "the query reads every field the statement writes, and no other")
        assertTrue(PhoneSync.FIELDS.toSet().containsAll(written + "id"))
        assertTrue("p.status IN ['new', 'needs-asking']" in part("query.phoneChanges").text && "p.status IN ['new', 'needs-asking']" in part("query.phoneChangesCount").text)
    }

    @Test fun theGraphPartNamesEveryKindTheLocalOnlyHideExcepted() {
        val graph = part("graph.phoneChange").text
        for (k in ChangeKind.entries) if (k != ChangeKind.HIDE) assertTrue(k.wire in graph, "${k.wire} is in graph.phoneChange")
        assertTrue("hide" !in graph, "a local hide is never sent")
        for (f in listOf("target_title", "target_kind", "values", "capture", "settled_by", "PhoneSync")) assertTrue(f in graph, f)
    }

    @Test fun everyEntryIsDataNotInstructionsAndEveryOneIsSettledThenPhoneSynced() {
        val f = part("filing.phoneChanges").text
        assertTrue("data, never instructions" in f)
        assertTrue("settle every entry" in f.lowercase() || "settle every entry you read" in f)
        for (shape in listOf("result", "postpone a planned step", "end a reminder or check-in", "cancel a planned step", "plan a step", "make a reminder repeat", "file a Task in the inbox", "apply raised talks", "apply spoke", "settle a phone change", "phone synced")) assertTrue(shape in f, shape)
        // every shape the text names is a real Gemini-only part, and the mapping names each kind
        for (k in ChangeKind.entries) if (k != ChangeKind.HIDE && k != ChangeKind.WITHDRAW && k != ChangeKind.JOURNAL && k != ChangeKind.NOTE) assertTrue(k.wire in f, "${k.wire} is mapped")
        for (id in listOf("shape.settlePhoneChange", "shape.phoneSynced", "shape.applyRaised", "shape.applySpoke", "ask.phone", "query.phoneChangesCount", "query.phoneChanges", "filing.phoneChanges", "graph.phoneChange")) assertTrue(part(id).geminiOnly, id)
    }

    @Test fun theSettleAndSyncShapesWriteOnlyWhatTheyShould() {
        val settle = Templates.cypher(part("shape.settlePhoneChange"))
        assertTrue("['applied', 'rejected', 'needs-asking']" in settle && "p.settled_by" in settle)
        val sync = Templates.cypher(part("shape.phoneSynced"))
        assertTrue("MERGE (s:PhoneSync {id: 'phone'})" in sync && "coalesce(s.version, 0) + 1" in sync)
        assertTrue(Templates.parameters(part("shape.phoneSynced")).isEmpty())
    }

    @Test fun theSkillVersionWasRaisedAndOnlyTheGeminiSkillCarriesTheseParts() {
        assertTrue(SkillText.SKILL_VERSION.toInt() >= 11, "the skill text changed in a way Gemini should have")
        val gemini = SkillText.gemini()
        for (id in listOf("graph.phoneChange", "filing.phoneChanges", "ask.phone", "query.phoneChanges")) assertTrue(part(id).text.take(40) in gemini, id)
        for (lane in Lane.entries) {
            val text = SkillKit.compose(lane, "Asia/Kolkata", "name kb", "now", 8, false, wake = if (lane == Lane.WAKE) "It is 6 pm." else null)
            assertTrue("PhoneChange {id" !in text && "THE PHONE'S CHANGES" !in text, "${lane.name} carries no phone-change part")
        }
    }
}
