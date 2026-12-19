package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 103/1.1 The Chrome Skills page matching: the new layout is the default, the earlier one stays reachable, and the choice is kept. */
class SkillsUiFlagTest {
    @Test fun theNewSkillsPageLayoutIsTheDefaultAndTheOldOneStaysOneSwitchAway() {
        val platform = FakePlatform()
        val s = MemorySettings(platform, { null }) {}
        assertTrue(s.geminiSkillsUiV2, "new layout by default")
        s.geminiSkillsUiV2 = false
        assertFalse(s.geminiSkillsUiV2)
        assertFalse(MemorySettings(platform, { null }) {}.geminiSkillsUiV2, "kept")
        s.geminiSkillsUiV2 = true
        assertTrue(s.geminiSkillsUiV2)
    }
}

/** 103/1.3 Recreate all: the outcome of each skill is kept per skill, so one that failed can be run again alone. */
class SkillRecreateStateTest {
    @Test fun eachSkillKeepsItsOwnOutcome() {
        val s = MemorySettings(FakePlatform(), { null }) {}
        assertTrue(s.skillRecreate("jarvis").isEmpty())
        s.setSkillRecreate("jarvis", "ok")
        s.setSkillRecreate("jarvis-coach", "failed: fill skill (could not fill Name)")
        assertTrue(s.skillRecreate("jarvis") == "ok")
        assertTrue(s.skillRecreate("jarvis-coach").startsWith("failed"))
        s.setSkillRecreate("jarvis-coach", "")
        assertTrue(s.skillRecreate("jarvis-coach").isEmpty())
    }

    @Test fun recreateAllQueuesEverySkillAndHandsThemToTheHostInOrder() {
        val seen = ArrayList<List<String>>()
        val host = object : HandOffHostByFake() {
            override fun recreateSkillsOnWeb(items: List<HandOffHost.SkillItem>): String { seen += items.map { it.name }; return "ok" }
        }
        val m = Memory(com.kbhatiya999.jarvis.core.Jarvis.setUp(FakePlatform()), FakeGraph(), FakeChat())
        m.handOffHost = host
        m.recreateAllSkills()
        val names = GeminiSkill.registry().map { it.name }
        assertTrue(seen == listOf(names), "all skills, registry order")
        assertTrue(names.all { m.settings.skillRecreate(it) == "queued" })
        names.forEach { m.settings.setSkillRecreate(it, "") }
    }
}

private open class HandOffHostByFake : HandOffHost by FakeHost()

/** 103/1.5 Check in Gemini: a read-only run whose result is kept per skill. */
class SkillCheckTest {
    @Test fun theCheckOnlyWaitsForThePageAndReads() {
        assertTrue(GeminiDrive.planCheckSkillsWeb() == listOf(GeminiDrive.Step.WAIT_SKILLS_PAGE, GeminiDrive.Step.CHECK_SKILLS))
    }

    @Test fun theSummarySaysWhatTheCheckFound() {
        val line = "Gemini is missing: jarvis-coach. Recreate them from the Skill screen."
        val said = GeminiDrive.summary(listOf(GeminiDrive.Result(GeminiDrive.Step.CHECK_SKILLS, false, line)), null)
        assertTrue(said == line)
    }

    @Test fun whatTheCheckFoundIsKeptPerSkillAndTheButtonAsksForEveryRegisteredSkill() {
        val s = MemorySettings(FakePlatform(), { null }) {}
        s.setSkillInGemini("jarvis", "yes"); s.setSkillInGemini("jarvis-coach", "no")
        assertTrue(s.skillInGemini("jarvis") == "yes" && s.skillInGemini("jarvis-coach") == "no" && s.skillInGemini("jarvis-ledger").isEmpty())
        s.setSkillInGemini("jarvis", ""); s.setSkillInGemini("jarvis-coach", "")
        val asked = ArrayList<List<String>>()
        val host = object : HandOffHostByFake() { override fun checkSkillsOnWeb(names: List<String>): String { asked += names; return "ok" } }
        val m = Memory(com.kbhatiya999.jarvis.core.Jarvis.setUp(FakePlatform()), FakeGraph(), FakeChat())
        m.handOffHost = host
        m.checkSkillsInGemini()
        assertTrue(asked == listOf(GeminiSkill.registry().map { it.name }))
    }
}
