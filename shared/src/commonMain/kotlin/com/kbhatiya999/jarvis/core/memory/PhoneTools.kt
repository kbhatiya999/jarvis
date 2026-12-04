package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import dev.freellm.ToolCall
import dev.freellm.ToolDef

/**
 * The phone's own tools, offered next to the graph's: they are how the model tells the app what to do, not reads or writes. Which ones a run
 * gets depends on what it is: the quick side may [ESCALATE]; a wake ends with [SPEAK] or [STAY_QUIET]; any phone run may set a [QUIET_UNTIL] when
 * the person asks for quiet, and search the phone's own index ([SEARCH_HERE], when the app has one).
 */
object PhoneTools {
    const val ESCALATE = "escalate"
    const val SPEAK = "speak"
    const val STAY_QUIET = "stay_quiet"
    const val QUIET_UNTIL = "quiet_until"
    const val SEARCH_HERE = "search_here"
    const val OFFLOAD_LATER = "offload_later"

    /** The tools that end the run: nothing after them is read or written. */
    val terminal = setOf(ESCALATE, SPEAK, STAY_QUIET)

    val escalate = ToolDef(
        ESCALATE,
        "Hand this request to the deep side (a stronger model, or the Gemini app) because it needs searching widely or thinking long. Call it first, before reading anything.",
        toolSchema(Triple("reason", "One line: why this needs the deep side.", true)),
    )
    val speak = ToolDef(
        SPEAK,
        "Say this to the user now, out loud (it opens a conversation; they will answer by voice). At most two sentences.",
        toolSchema(Triple("text", "What to say, in the user's language.", true)),
    )
    val stayQuiet = ToolDef(
        STAY_QUIET,
        "Say nothing now: nothing is worth raising, or it is not a good moment.",
        toolSchema(Triple("reason", "One line: why staying quiet is right.", true)),
    )
    val quietUntil = ToolDef(
        QUIET_UNTIL,
        "The user asked you not to speak up on your own for a while (\"not today\", \"leave me alone till 5\"). The phone stops at once until then.",
        toolSchema(
            Triple("until", "The local time it ends, as YYYY-MM-DDTHH:MM.", true),
            Triple("reason", "Their words, in short.", true),
        ),
    )
    /** 14/6.2 A wake may put work in the Gemini tray for later without saying anything now (a review, sorting, research); it still ends with speak or stay quiet. */
    val offloadLater = ToolDef(
        OFFLOAD_LATER,
        "Hand something to the Gemini app to do later, without saying anything now: a review of the week, sorting, research, a long plan. It waits in the tray; you still end with speak or stay_quiet. Use it for what is too big for a look around.",
        toolSchema(
            Triple("request", "What to ask the Gemini app, in the user's words.", true),
            Triple("reason", "One line: why it needs the deep side.", true),
        ),
    )
    val searchHere = ToolDef(
        SEARCH_HERE,
        "Searches the phone's own index by words (fast and free): titles of everything in memory, recent conversation, what was said lately. " +
            "Forgives typos and half words. Use it before reading the graph to find an item's id.",
        toolSchema(Triple("words", "A few words to look for.", true)),
    )

    fun arg(call: ToolCall, name: String): String = (call.arguments[name] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
}
