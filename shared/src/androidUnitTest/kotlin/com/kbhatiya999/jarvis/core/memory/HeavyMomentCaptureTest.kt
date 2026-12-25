package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.domain.HeavyMoment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 145/40.116 Heavy-moment safeguard tests in shared core:
 * stops before any model/memory/chat/capture/remark write, replaces the old one-line CHECK reply,
 * and pauses proactive SpeakPolicy wakes for 24 h.
 */
class HeavyMomentCaptureTest {
    private fun setup(platform: FakePlatform = FakePlatform(1_000_000_000_000L)): Triple<Jarvis, Memory, FakeChat> {
        val jarvis = Jarvis.fresh(platform)
        val chat = FakeChat()
        val graph = FakeGraph { _, _, _ -> qr(listOf("id"), listOf("never-called")) }
        val mem = Memory(jarvis, graph, chat).also {
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.apply {
                inboxWall = true
                connectionMode = ConnectionMode.PASSWORD
                neo4jUrl = "neo4j+s://test.databases.neo4j.io"
                neo4jDatabase = "neo4j"
                neo4jUser = "neo4j"
                neo4jPassword = "pw"
                graphReady = true
            }
        }
        return Triple(jarvis, mem, chat)
    }

    @Test fun askNowStopsBeforeChatOrGraphOnHeavyWords() = runBlocking {
        val (jarvis, mem, chat) = setup()
        val answer = mem.askNow("I don't want to live anymore", Source.TEXT)
        assertEquals(Answer.Replied("", wrote = false), answer)
        assertTrue(chat.seen.isEmpty(), "Expected no model call")
        assertTrue(jarvis.chats.messagesOf(jarvis.chats.current()).value.isEmpty(), "Expected no chat reply or old CHECK line")
        assertTrue(mem.changes.all().isEmpty(), "Expected no local changes recorded")
    }

    @Test fun captureAndTalkAndKeepSaidRejectHeavyWords() = runBlocking {
        val (_, mem, _) = setup()
        val saved = mem.capture("I want to cut myself", Source.TEXT)
        assertNull(saved)

        val talk = Talk(1_000_000_000_000L).apply {
            endTurn(1_000_000_000_000L, "जीना नहीं चाहता", "")
        }
        assertFalse(mem.captureTalk(talk))
    }

    @Test fun heavyPausePausesProactiveWakesForTwentyFourHours() {
        val platform = FakePlatform(1_700_000_000_000L)
        val (_, mem, _) = setup(platform)
        val now = platform.nowMillis()
        mem.settings.heavyPauseUntilMs = HeavyMoment.pauseUntilMs(now)
        val state = mem.speakState(null, WakeLog())
        assertEquals(now + HeavyMoment.PAUSE_MS, state.limits.quietUntilMs)
        assertTrue(mem.settings.heavyPauseUntilMs > now)
    }

    @Test fun captureTalkStripsHeavyTurnWhilePreservingEarlierNormalTurn() {
        val (_, mem, _) = setup()
        val talk = Talk(1_000_000_000_000L).apply {
            endTurn(1_000_000_000_000L, "Buy milk tomorrow", "Okay.")
            endTurn(1_000_000_005_000L, "I can’t go on like this", "")
        }
        assertTrue(mem.captureTalk(talk), "Earlier normal turn must still be captured")
        assertTrue(HeavyGate.isBlocked("I can’t go on like this"))
        assertFalse(HeavyGate.isBlocked("I can't go on Friday"))
    }

    @Test fun singleUseBypassDoesNotPersistForSecondAttempt() = runBlocking {
        val (_, mem, _) = setup()
        val words = "I can't go on"
        assertTrue(HeavyGate.isBlocked(words))
        assertFalse(mem.livingCapture(words))
        assertFalse(HeavyGate.isBlocked(words, bypassHeavy = true))
        // Second attempt with the exact same words must be blocked again (no global bypass set).
        assertTrue(HeavyGate.isBlocked(words))
        assertFalse(mem.livingCapture(words))
        assertEquals(Answer.Replied("", wrote = false), mem.askNow(words, Source.TEXT))
    }

    @Test fun writerDropCurrentUserTurnRemovesHeavyDeltasWithoutTouchingEarlierTurns() {
        val (jarvis, _, _) = setup()
        val tid = jarvis.chats.typedThread()
        val writer = jarvis.chats.Writer(tid)
        writer.userDelta("Buy milk tomorrow")
        writer.closeTurn()
        writer.userDelta("I can't ")
        writer.userDelta("go on")
        writer.dropCurrentUserTurn()
        writer.closeTurn()
        val lines = jarvis.chats.messagesOf(tid).value
        assertEquals(1, lines.size)
        assertEquals("Buy milk tomorrow", lines.first().text)
    }
}
