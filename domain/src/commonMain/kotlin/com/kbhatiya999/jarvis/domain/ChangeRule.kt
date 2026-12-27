package com.kbhatiya999.jarvis.domain

/** 148/3.1 One rule for every change a sentence can ask for: done at once, waits for a yes, or waits for an unlocked phone. */
object ChangeRule {
    enum class Change { HOLD_WEEK, PICK_DAY, WAITING_FOR, NEW_TASK, NEW_NUMBER, DELETE, SEND, PAY }

    enum class Gate {
        /** Plainly said about this thing: done, read back, with Undo. */
        DO,
        /** Waits for a yes. */
        ASK,
        /** Waits for an unlocked phone and the person's own tap. Words alone never do it. */
        UNLOCK,
    }

    fun gate(change: Change): Gate = when (change) {
        Change.HOLD_WEEK, Change.PICK_DAY -> Gate.DO
        Change.WAITING_FOR, Change.NEW_TASK, Change.NEW_NUMBER -> Gate.ASK
        Change.DELETE, Change.SEND, Change.PAY -> Gate.UNLOCK
    }
}
