package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.agent.Feature
import com.kbhatiya999.jarvis.core.agent.Outcome
import com.kbhatiya999.jarvis.core.agent.Trigger
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet

/** The memory's wake-ups as an agent feature: one timer, `wake:next`, re-armed after every look; a stale one re-plans quietly. */
class WakeFeature(private val memory: Memory) : Feature {
    override val name = "wake"
    override fun owns(id: String) = id.startsWith(PREFIX)
    override fun handles(trigger: Trigger) = trigger is Trigger.Timer && owns(trigger.id)

    override suspend fun handle(trigger: Trigger): Outcome {
        val t = trigger as Trigger.Timer
        return memory.wake(WakePlan.parse(t.scheduledAt, t.payload))
    }

    override fun missed(id: String, at: Long): Boolean {
        memory.planNextWake()
        return true
    }

    companion object {
        const val PREFIX = "wake:"
        const val TIMER = "wake:next"
    }
}
