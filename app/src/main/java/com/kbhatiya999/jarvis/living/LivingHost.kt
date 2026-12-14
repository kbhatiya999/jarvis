package com.kbhatiya999.jarvis.living

/** 84/1.5 What a living screen can ask the shell for. Lanes build their screens against this and [LivingData] only. */
interface LivingHost {
    val reads: LivingReads
    val actions: LivingActions
    /** Opens [route]; a different workspace plays the switch reveal, a page inside the same workspace opens at once. */
    fun open(route: LivingRoute)
    fun back()
    /** Marks [row] done and plays the celebration reveal. */
    fun done(row: TaskRow)
    /** Says what a write did when it was not applied at once ("Saved, will sync", "Sent to Gemini"). */
    fun note(outcome: Outcome)
    fun capture()
    fun peek()
    fun openQueue()
    fun openSettings()
    /** The persona reacts (pushback, listening...) on the next reveal. */
    fun react(cue: Cue)
    /** 86/3.5 A short persona moment after a miss or a stall; Jarvis then offers the way out. */
    fun beat(line: String) {}
}
