package com.kbhatiya999.jarvis.core.memory

/**
 * 16/6.2: "N changes ready". After a talk is captured into the inbox (behind the wall), the phone says how many changes wait for Gemini, in a
 * notification and in the chat; a tap hands off to Gemini (the existing hand-off: the app or the web per the Gemini switch) already asked to
 * file those talks. Only Gemini files them (16/6.1); the skill also finds every waiting Capture itself (CAPTURES COUNT), so a dismissed
 * notification or an unsent prompt loses nothing.
 */
object ChangesReady {
    /** One captured talk waiting for Gemini: its Capture id, how many changes the mind drafted, how many of those need the owner's yes. */
    data class Ready(val capture: String, val changes: Int, val needYes: Int, val at: Long)

    /** At most this many talks are remembered (the oldest dropped); Gemini finds the rest itself. */
    const val MAX_KEPT = 100

    /** The request the hand-off sends, in the words the skill's `ask.inbox` listens for. */
    const val REQUEST = "file my talks"

    const val WHY = "the inbox of talks waits for you"

    /** The ready talk for a Capture. */
    fun of(capture: Inbox.Capture, proposals: List<Proposals.Proposal>, at: Long) =
        Ready(capture.id, proposals.size, proposals.count(ReadBack::needsYes), at)

    /** "3 changes ready", or "A talk is ready to file" when the talks drafted no change (Gemini still reads them). */
    fun title(list: List<Ready>, phone: Int = 0): String {
        val n = list.sumOf { it.changes } + phone // 21/4.5 what the phone changed on its own copy counts too
        return when {
            n > 0 -> "$n change${if (n == 1) "" else "s"} ready"
            list.size > 1 -> "${list.size} talks are ready to file"
            else -> "A talk is ready to file"
        }
    }

    /** "From 2 talks; 1 needs your yes. Tap to file them with Gemini." */
    fun text(list: List<Ready>, phone: Int = 0): String {
        val yes = list.sumOf { it.needYes }
        val from = (if (list.size == 1) "From your talk" else "From ${list.size} talks") + (if (phone > 0) " and $phone change${if (phone == 1) "" else "s"} on the phone" else "")
        return from + (if (yes > 0) "; $yes need${if (yes == 1) "s" else ""} your yes" else "") + ". Tap to file ${if (list.size == 1) "it" else "them"} with Gemini."
    }

    /** The request in the skill's words: the count and the Capture ids (oldest first). 30/4.3 The Gemini card's tap puts it in the tray with the other requests. */
    fun request(list: List<Ready>, more: List<String> = emptyList(), total: Int = 0): String {
        val n = list.sumOf { it.changes }
        val named = (list.sortedBy { it.at }.map { it.capture } + more).distinct()
        val ids = named.joinToString(", ") { "capture=$it" }
        return "$REQUEST: " + (if (n > 0) "$n change${if (n == 1) "" else "s"} ready" else "${named.size} talk${if (named.size == 1) "" else "s"} ready") + " in the inbox ($ids)" +
            // 38/2.2 the graph holds more than the phone can name: Gemini files the named ones first, then the oldest
            (if (total > named.size) ", $total talks waiting in all" else "")
    }

    /** 33/4.3 The request when the phone's own list is empty but the graph still holds [n] Captures waiting: Gemini finds them with its CAPTURES read. */
    fun waitingRequest(n: Int): String = "$REQUEST: $n talk${if (n == 1) "" else "s"} still waiting in the inbox"

    /** The hand-off prompt: the request with the count and the Capture ids (oldest first), and the usual context line. */
    fun prompt(list: List<Ready>, nowLocal: String): String = HandOff.prompt(request(list), nowLocal, Source.NOTIFICATION, WHY)
}
