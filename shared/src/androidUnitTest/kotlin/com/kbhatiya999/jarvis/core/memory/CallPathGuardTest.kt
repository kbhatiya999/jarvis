package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * To keep Jarvis from hearing itself on the loudspeaker, the phone is put in the communication audio mode while the mic listens (`CallPath`). That mode reads as "a call is going" to
 * any code that looks at it, so Jarvis would refuse to speak up in the middle of its own conversation. Everything that asks whether a call is going asks `CallPath.otherCall` (or
 * `modeBusy`), which leaves out the mode the app made itself. This fails for any other file that names the communication mode.
 */
class CallPathGuardTest {
    private val dir = AppSources.kotlinDir

    @Test fun onlyTheCallPathNamesTheCommunicationMode() {
        assertTrue(dir.exists(), "the app's sources were found")
        val offenders = dir.walkTopDown().filter { it.extension == "kt" && it.name != "CallPath.kt" }.flatMap { file ->
            file.readLines().withIndex().mapNotNull { (n, line) ->
                val t = line.trim()
                if (t.startsWith("*") || t.startsWith("//") || t.startsWith("/*")) return@mapNotNull null
                if ("MODE_IN_COMMUNICATION" in line) "${file.name}:${n + 1}: $t" else null
            }
        }.toList()
        assertEquals(emptyList(), offenders, "ask CallPath.otherCall(audio) whether a call is going, so the app's own call path is not mistaken for one")
    }

    @Test fun theMicOnlyListensOnTheCallPathAndPlaybackFollowsIt() {
        val audio = AppSources.file("AndroidAudio.kt").readText()
        // The path is opened before the recorder is made, closed when the mic stops, and the voice is played as voice-communication audio while it is on.
        assertTrue(audio.indexOf("CallPath.open(") in 0 until audio.indexOf("MicHub.add("), "the path is opened before the mic")
        assertTrue("CallPath.close(" in audio && "USAGE_VOICE_COMMUNICATION" in audio && "CallPath.active" in audio)
    }
}
