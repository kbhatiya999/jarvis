package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import com.kbhatiya999.jarvis.core.AudioIO
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.KeyValueStore
import com.kbhatiya999.jarvis.core.MemStore
import com.kbhatiya999.jarvis.core.Platform
import com.kbhatiya999.jarvis.core.agent.Agent
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.agent.Output
import com.kbhatiya999.jarvis.core.agent.Scheduler
import com.kbhatiya999.jarvis.core.agent.TimedReminders
import com.kbhatiya999.jarvis.domain.HeavyMoment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 145/40.117 + 145/40.116: person-set timed reminders ring via notifyReminder and FaintAlarms is not gated. */
class QuietHoursReminderRoutingTest {
    private class RecordingPlatform(var now: Long = 1_794_960_000_000L) : Platform {
        private val stores = mutableMapOf<String, MemStore>()
        val plain = mutableListOf<Pair<String, String>>()
        val reminders = mutableListOf<Triple<String, String, Boolean>>()
        override fun store(namespace: String): KeyValueStore = stores.getOrPut(namespace) { MemStore() }
        override val secrets: KeyValueStore = MemStore()
        override fun readFile(name: String): String? = null
        override fun writeFile(name: String, text: String) {}
        override fun deleteFile(name: String) {}
        override fun notify(title: String, text: String) { plain += title to text }
        override fun notifyReminder(title: String, text: String, sensitive: Boolean) {
            reminders += Triple(title, text, sensitive)
        }
        override fun createAudio(speakOnly: Boolean): AudioIO = error("no audio in tests")
        override fun nowMillis(): Long = now
        override fun log(message: String) {}
    }

    @Test fun timedReminderFallbackUsesNotifyReminderNotPlainNotify() {
        val platform = RecordingPlatform()
        val agent = Agent(platform, CoroutineScope(Dispatchers.Unconfined)).apply {
            scheduler = object : Scheduler {
                override fun schedule(id: String, atMillis: Long, payload: String) {}
                override fun cancel(id: String) {}
            }
            // Mirrors ActiveModeService.speak returning false for ask-first TIMED_REMINDER.
            output = Output { false }
        }
        agent.timedReminders.addAt("Take medicine", platform.now + 60_000L)
        platform.now += 60_000L
        val id = agent.timedReminders.items.value.first().id
        agent.onAlarm(TimedReminders.timerId(id))

        assertTrue(platform.plain.isEmpty(), "Timed reminder must not fall back to plain notify")
        assertEquals(1, platform.reminders.size, "Timed reminder must route to notifyReminder")
        assertTrue(platform.reminders.first().second.contains("Take medicine"))
    }

    @Test fun interruptedTimedReminderStillNotifiesDuringHeavyMomentPause() {
        val platform = RecordingPlatform()
        val jarvis = Jarvis.fresh(platform)
        jarvis.active.ifCannotSpeak = com.kbhatiya999.jarvis.core.ActiveMode.CANNOT_NOTIFY
        val mem = Memory(jarvis, FakeGraph { _, _, _ -> qr(emptyList()) }, FakeChat()).also {
            it.scope = CoroutineScope(Dispatchers.Unconfined)
            it.settings.heavyPauseUntilMs = HeavyMoment.pauseUntilMs(platform.now)
        }
        val outcome = Outcome.Speak(
            prompt = "Take medicine",
            cue = "Remind them",
            fallbackTitle = "Jarvis",
            fallbackText = "Take medicine",
            source = TimedReminders.SOURCE,
            why = "timed reminder",
            proactive = false,
            sensitive = true,
        )
        mem.talkInterrupted(outcome)

        assertEquals(1, platform.reminders.size)
        assertTrue(platform.reminders.first().third, "Sensitive flag must be preserved")
        assertTrue(platform.plain.isEmpty())
    }

    @Test fun faintAlarmsDoesNotGateTypedDatesWithQuietHoursApprovals() {
        val src = File(AppSources.main, "FaintAlarms.kt").readText()
        assertFalse(
            "QuietHoursApprovals" in src,
            "FaintAlarms holds only the person's typed dates and must not be gated as unknown-author",
        )
    }
}
