package com.kbhatiya999.jarvis.core.memory

import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The safety net for cutting the skill into parts: the texts Jarvis sends to models, by length and SHA-256. A refactor that only moves text between parts must leave
 * every one of these as it was; a change on purpose updates the line it changes (and the commit says why). On purpose so far: the postpone, cancel and inbox write shapes and the "later" line of the
 * playbook (skill version 5), the wake lane reading fewer parts (24,584 to 15,534 characters), and the journal parts that only the Gemini text carries (skill version 6, 09/1.4:  the four phone lanes did not change), and plan 14 (skill version 8, 14/2.5: the TRUTH vs PLAN charter part, the PLANNED ask and query, the planned-not-truth host paragraphs; the edit lane's host paragraph routes truth and plan; 14/3.1 the Basics record, its write shape, the refresh ask and the age query, which only the Gemini text carries: the phone lanes did not change), and 14/4 (the `ackTalk` write shape, which every lane that reads all the shapes and the Gemini text carry, and the edit lane's two rules about misheard words and done-with-a-reminder), and 14/5 (the `setRepeat` write shape, the wake rules' reminder sentence and the edit lane's reminder rule), and 14/6 (the quick side's decide-again rule, the wake's look-before-you-decide and offload_later sentence, the edit lane's search_here rule), and 14/7 (the brief lane's text, `phone brief`, new; the edit lane's brief routing line), and 14/8 (the `graph.talk` part, the `shape.talk` write shape, the `RECENT TALKS` and `TALKS ABOUT` queries on every full lane; the Gemini text's session record, the `talk=` explanation and the 7-call rule). The Gemini skill and its convert variant are also compared whole with
 * docs/v3/gemini-skill.md by [GeminiSkillTest].
 *
 * 30/3.5: "phone wake" (16,861 to 17,383), "wake rules" (2,157 to 2,679) and the new "wake talk" (the talk Jarvis opens) changed on purpose; the Gemini skill is untouched.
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
        "phone brief" to SkillText.build(tz, profile, now, Briefs.CALLS, thirdParty = false, known = known, brief = true),
        "phone read" to SkillText.build(tz, profile, now, 8, thirdParty = true, known = known, voice = true, read = true), // 19/5.1
        "gemini skill" to SkillText.gemini(),
        "gemini convert instructions" to SkillText.convertInstructions(),
        "digest" to SkillText.digest("User: remind me at 6\nJarvis: done"),
        "wake rules" to SkillText.WAKE,
        "wake talk" to com.kbhatiya999.jarvis.core.Prompts.wakeTalk("Item 1 is due. Shall we do it now?", "10:00 UTC"), // 30/3.5 the talk Jarvis opens: one sentence and a question, 45 s, not now
    )

    /** The version the Gemini text below is pinned at. When the Gemini skill's hash changes, raise [SkillText.SKILL_VERSION] and this together: Gemini's copy has to be pasted again. */
    private val geminiVersion = "19"

    private val golden = mapOf(
        "phone quick" to (29278 to "487d7b8a4a032364c628edd2f75fd92bac7c2caab199e131effaab07f4225f88"),
        "phone quick, third party" to (29648 to "bab77a5b3b8e30716a357b73b8985a518b37fec6ea114a67091ff6d15b40ddf6"),
        "phone quick, voice, no profile" to (29295 to "597a26da09c9b113edff3ef7941ba00e996c8f53915def0719d21a140ecc24f5"),
        "phone deep" to (28847 to "90a349815adda44e18f71f826033790b34fde99aa1036a1c62d04f7adf04299d"),
        "phone wake" to (18418 to "b471eba50ef701230255e1793646942bce0c9ab3c1b504707fbbb9aebfbbf184"),
        "phone brief" to (29680 to "fcb086aaf2ff4a6601ee456aea1bb79edc42d2acff545ea2e35bbaaa8385609e"),
        "phone read" to (15688 to "a5ffa3dc8bdb5f7e74108e07d3c60fc255bf4830030a437de42ba6b3e4bf5ac8"),
        "gemini skill" to (111895 to "1ee378ff1bb3f69d2b2d6bf173d1f99c0a8a116a29b86f133a5eaf08309c1923"),
        "gemini convert instructions" to (125329 to "42c29d3f63b7bec7ecd11db96a84e71f6c4f2131b88952309331ce5dfa6e861a"),
        "digest" to (691 to "868d200b47bd4bdce2970f02effeb74162331914762e4c837a9f8885c9e59e58"),
        "wake rules" to (2705 to "f9d9fa913a0f1e0e6d10e62f2ba4c498898687853bd043af5a7b84ece083554f"),
        "wake talk" to (950 to "0dd086a5c4d31f09a05982fb2d7c2fa03d5fb459818191a4a2d1b03f82d42443"),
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
