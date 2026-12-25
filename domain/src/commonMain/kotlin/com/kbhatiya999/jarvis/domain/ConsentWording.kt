package com.kbhatiya999.jarvis.domain

/**
 * 145/40.121 Single :domain source for app-side consent wording (screens and the app's own model prompts).
 * Pure KMP commonMain: zero external or platform dependencies.
 *
 * Where existing copies differ today, each sentence is kept verbatim side by side here rather than reworded.
 * Gemini's skill text (`SkillParts.kt`) is not changed by this file.
 */
object ConsentWording {
    // 145/40.118 One-time speak-up reset card on Home.
    const val SPEAK_UP_RESET_MESSAGE =
        "Jarvis can speak on its own. An earlier update may have switched this back on."
    const val SPEAK_UP_TURN_OFF_LABEL = "Turn off"
    const val SPEAK_UP_KEEP_ON_LABEL = "Keep on"

    // Hand-over consent wording in the app's own model prompts and tool declarations (kept verbatim side by side).
    const val HANDOVER_CONSENT_GENERAL_CONTEXT =
        "GEMINI HANDOVER: call hand_to_gemini with confirmed=\"true\" only when they asked to open Gemini or said yes to your question."
    const val HANDOVER_CONSENT_ATTENTION_RULE =
        "In general conversations, never call hand_to_gemini with confirmed=\"true\" unless you asked aloud first and they explicitly said yes (or explicitly asked to open Gemini)."
    const val HANDOVER_CONSENT_TOOL_DESCRIPTION =
        "During an ATTENTION COACH pitch or explicit queue handover command, pass confirmed=\"true\" immediately. In general conversations, ask aloud first and pass confirmed=\"true\" only after they explicitly say yes or ask to open Gemini."
    const val HANDOVER_CONSENT_TOOL_PARAM =
        "Set \"true\" when answering an ATTENTION COACH pitch, when they ask to process/hand over their queue, or after explicit user consent in general conversations. Set \"false\" / omit otherwise."
}
