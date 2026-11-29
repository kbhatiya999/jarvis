package com.kbhatiya999.jarvis.core.memory

import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The safety net for cutting the skill into parts: the texts Jarvis sends to models, by length and SHA-256. A refactor that only moves text between parts must leave
 * every one of these as it was; a change on purpose updates the line it changes (and the commit says why). On purpose so far: the postpone, cancel and inbox write shapes and the "later" line of the
 * playbook (skill version 5), the wake lane reading fewer parts (24,584 to 15,534 characters), and the journal parts that only the Gemini text carries (skill version 6, 09/1.4:  the four phone lanes did not change). The Gemini skill and its convert variant are also compared whole with
 * docs/v3/gemini-skill.md by [GeminiSkillTest].
 *
 * To print the table after a change on purpose: `JARVIS_PRINT_GOLDEN=1 mise exec -- ./gradlew :shared:cleanTestDebugUnitTest :shared:testDebugUnitTest --tests '*PromptGoldenTest' -i`
 */
class PromptGoldenTest {
    private val tz = "Asia/Kolkata"
    private val profile = "name kb; pronouns he/him/his; timezone Asia/Kolkata; language en"
    private val now = "Sat 2026-11-29 09:40 (Asia/Kolkata)"
    private val known = "(read Sat 09:30)\nTalks you planned: Sat 6 pm remind about \"device purchase\" (id w1)"
    private val situation = "It is Sat 6:00 pm. You planned this moment: a talk about \"device purchase\" (id w1)."

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Every text that goes to a model, by name. */
    private fun texts(): Map<String, String> = linkedMapOf(
        "phone quick" to SkillText.build(tz, profile, now, 8, thirdParty = false, known = known, eventId = "ev1"),
        "phone quick, third party" to SkillText.build(tz, profile, now, 8, thirdParty = true, known = known, eventId = "ev1"),
        "phone quick, voice, no profile" to SkillText.build(tz, "", now, 8, thirdParty = false, voice = true),
        "phone deep" to SkillText.build(tz, profile, now, 12, thirdParty = false, known = known, eventId = "ev1", deep = true, alreadySaved = listOf("noted the new deadline")),
        "phone wake" to SkillText.build(tz, profile, now, 6, thirdParty = false, known = known, wake = situation),
        "gemini skill" to SkillText.gemini(),
        "gemini convert instructions" to SkillText.convertInstructions(),
        "digest" to SkillText.digest("User: remind me at 6\nJarvis: done"),
        "wake rules" to SkillText.WAKE,
    )

    /** The version the Gemini text below is pinned at. When the Gemini skill's hash changes, raise [SkillText.SKILL_VERSION] and this together: Gemini's copy has to be pasted again. */
    private val geminiVersion = "7"

    private val golden = mapOf(
        "phone quick" to (22986 to "572f00f4525fb273028cbda4e1c73cac3d2e0cf72cecf0a221126cba2f6b78e2"),
        "phone quick, third party" to (23356 to "0da2a56919d99e42ebad7ad5661002175b07c9d81b6a671cf0af5a0bde67ef28"),
        "phone quick, voice, no profile" to (23024 to "ca6458c2d5f6398cf4752441a5ac0d0afbdfd067728d10dda982403321cfbe70"),
        "phone deep" to (22858 to "bbb302dea0c3e9102fb5821fc64f4afd5193de72fdcb6aa20bd73d78bbae9a99"),
        "phone wake" to (15534 to "a3eeccd867a0a304f69838f1f3afd937a9da2b02d00a16023c58cc8554117fe6"),
        "gemini skill" to (27915 to "37326b219a382f61f465620e99e3b1265064db0b026bea8457715055da2d51ef"),
        "gemini convert instructions" to (41363 to "ef13dc8e6cd7e0d702c03144c0eba539002bb9c5cc9f1724f94e404112c110d7"),
        "digest" to (691 to "868d200b47bd4bdce2970f02effeb74162331914762e4c837a9f8885c9e59e58"),
        "wake rules" to (1567 to "8b02cb690580e7dfd097318789cf30326942d9df7aa6a1a88ffffc25aba10d94"),
    )

    @Test fun everyTextThatGoesToAModelIsAsItWasBeforeTheCut() {
        val all = texts()
        if (System.getenv("JARVIS_PRINT_GOLDEN") != null) {
            all.forEach { (name, text) -> println("GOLDEN \"$name\" to (${text.length} to \"${sha(text)}\"),") }
            return
        }
        assertEquals(geminiVersion, SkillText.SKILL_VERSION, "the Gemini skill is pinned at version $geminiVersion: raise both when its text changes")
        assertEquals(golden.keys, all.keys, "the table lists exactly the texts")
        for ((name, text) in all) assertEquals(golden.getValue(name), text.length to sha(text), "$name changed: now ${text.length} chars, sha ${sha(text)}")
    }
}
