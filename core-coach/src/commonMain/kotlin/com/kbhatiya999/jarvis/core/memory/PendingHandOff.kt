package com.kbhatiya999.jarvis.core.memory

/** A request handed to the Gemini app, remembered until the graph shows what Gemini did (or it goes stale). */
data class PendingHandOff(val request: String, val at: Long)

/** The tray text a phone-change request starts with; [Memory.PHONE_REQUEST] re-exports it (76/5.19). */
object PhoneRequest { const val TEXT = "check what the phone did" }
