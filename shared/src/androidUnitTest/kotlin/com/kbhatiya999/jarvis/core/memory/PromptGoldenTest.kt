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
    private val geminiVersion = "14"

    private val golden = mapOf(
        "phone quick" to (29794 to "0f4de38c2da6271e59f6cf3ef53206b61cd9b2c9498cfa20050f09daf4709cd1"),
        "phone quick, third party" to (30164 to "56701a23e6a90f40205de8b1bd643af46ec7a9d07ac12bef5b110a812aab68c3"),
        "phone quick, voice, no profile" to (29811 to "a2811a39210c236e6f41d878f74487e6003cca5e62077f8be28e9b00eb71d945"),
        "phone deep" to (29363 to "3d4b9175ac9924059cbc4651cd16243343a966966635b67047fb18c50f0238fe"),
        "phone wake" to (19647 to "24295fe9c3b6ebf43b77cca50df98bafc645a0c13386acc002784f73814c0e0a"),
        "phone brief" to (29887 to "19482846bc80a1afede7c7b2865fd60567b0796b86c1b714c723fd13e15b1396"),
        "phone read" to (15760 to "1b1fef0be0bfeb02d6fa6a096e7feb7866864504fd0a4ad85901b5bda70c4c75"),
        "gemini skill" to (110760 to "6eaa4ecfffd90a8ba5337d9af79f2fff50edef4b3b0318f4c0319138478dc817"),
        "gemini convert instructions" to (124208 to "d0e1b23fac54b9c2d6cce3b1fe2ee78b5ad2665a0b7fdb61eba096ee5983dd3a"),
        "digest" to (691 to "868d200b47bd4bdce2970f02effeb74162331914762e4c837a9f8885c9e59e58"),
        "wake rules" to (2679 to "44a1b449b1809f2be5a41ab83cd9aae3a20786800439bc7df2a0e1c20837a69d"),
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
