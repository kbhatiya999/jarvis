package com.kbhatiya999.jarvis.core

/**
 * What the Wake button in the bottom bar does on a tap, from the three things that matter: whether active mode (the standing listening) is on, whether a conversation is going now
 * (Jarvis awake), and whether the chat's own Talk session is listening. Pure, so it is tested. The button wakes Jarvis up, like saying "Jarvis wake up".
 */
enum class WakeAction {
    /** Active mode is off: turn it on (asking for the microphone and notifications), then wake. */
    ENABLE_AND_WAKE,

    /** Active mode is on and Jarvis is idle: wake it (an instant chime, then it listens). */
    WAKE,

    /** A conversation is going: put Jarvis to sleep, as "Jarvis power down" does. */
    SLEEP,

    /** The chat's Talk session is listening: stop it. */
    STOP_CHAT;

    companion object {
        fun next(activeOn: Boolean, awake: Boolean, chatListening: Boolean): WakeAction = when {
            chatListening -> STOP_CHAT
            awake -> SLEEP
            activeOn -> WAKE
            else -> ENABLE_AND_WAKE
        }

        /** The button shows "awake" (blue, "Sleep") while a conversation is going or the chat is listening. */
        fun isAwake(awake: Boolean, chatListening: Boolean): Boolean = awake || chatListening
    }
}
