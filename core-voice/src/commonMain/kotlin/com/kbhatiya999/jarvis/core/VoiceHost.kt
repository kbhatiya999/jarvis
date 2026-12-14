package com.kbhatiya999.jarvis.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** 86 Everything the live voice session asks of the app. [Jarvis] in `:shared` is the one implementation. */
interface VoiceHost {
    val platform: Platform
    val scope: CoroutineScope
    val languages: Languages
    val talkAudio: TalkAudioStore?
    /** A talk's sound is kept only when memory is on. */
    val memoryOn: Boolean
    val voiceTools: VoiceTools
}

/** The tools the voice may call; the handlers live with the memory they write to. */
interface VoiceTools {
    val declarations: JsonArray
    fun call(name: String, args: JsonObject, talk: Talk?, reply: (JsonObject) -> Unit)
}

/** The tools the session itself acts on, before any handler sees them. */
object SessionTools {
    const val STAY_SILENT = "stay_silent"
    const val END_CONVERSATION = "end_conversation"
    const val SET_RANT_MODE = "set_rant_mode"
}
