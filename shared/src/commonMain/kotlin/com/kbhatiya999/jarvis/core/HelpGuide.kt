package com.kbhatiya999.jarvis.core

/**
 * 39/1.1 The Help tab's words: how to use Jarvis, told as moments of a real day (not a list of features). Each [Scenario] is a short story: when it happens, then its steps in the
 * order they happen, each a title, one short sentence of what you do or what Jarvis does, and a detail behind "Why?". Pure: the app draws them as playbooks (39/1.3).
 *
 * The one idea under every scenario: the phone listens, reminds and keeps everything you say, but it never changes your memory itself. It queues; Gemini (with the Jarvis skill)
 * files it when you tap Hand over on the Gemini tab.
 */
object HelpGuide {
    data class Step(val title: String, val line: String, val more: String = "")

    data class Scenario(val id: String, val title: String, val moment: String, val steps: List<Step>)

    /** 40/5.1 A word you see on a screen, and what it means in plain words. */
    data class Word(val term: String, val meaning: String)

    /** 40/5.1 & 41/4.1 The words on the screens, in the order you meet them. */
    val WORDS: List<Word> = listOf(
        Word("Next look around", "When Jarvis will next check your memory on its own: a talk it planned, its first look of the day, or a regular check. It speaks only if something is worth it."),
        Word("Look around now", "Makes Jarvis do that check in a few seconds, to try it or to hear its take."),
        Word("Quiet (Zzz)", "Jarvis does not speak up on its own for an hour, the evening or until morning. You can still talk to it."),
        Word("Now | Review", "Switch between your calm 3-block Now screen (do this next) and Review (triage, waiting for, agenda, and Future log)."),
        Word("Blocked", "When something stops a task, tap Blocked to note what is in the way and advance to the next item."),
        Word("Clear until", "Nothing fits the current window or everything for now is done."),
        Word("Next actions", "Concrete GTD tasks for right now, filterable by context (@desk, @home, @calls, @anywhere)."),
        Word("Waiting for", "GTD delegated or external items you cannot advance until someone or something replies."),
        Word("Queued", "Waiting for Gemini: your talks, the phone's changes and your requests. Nothing changes in your memory until you hand over."),
        Word("Hand over", "Under Settings → Memory & Gemini: sends everything queued to Gemini, which files it with the Jarvis skill."),
        Word("Basics", "Gemini's short snapshot of your memory for the phone, with how old it is."),
        Word("Capture", "Your words kept exactly as you said them, waiting for Gemini to file."),
        Word("Project", "Something with a finish line, even weeks away (NeetCode 150, buy shoes). At most 8 active; the rest wait on hold."),
        Word("Area", "A standard you keep up with no end: ignore it for a month and it slips (Health, Home, Work)."),
        Word("Resource", "A topic or exploration for later (Explore OmniRoute, DSA notes). Not a project until you act on it."),
        Word("Archive", "What is done or on hold. Nothing is deleted; a project on hold comes back when a slot frees."),
        Word("Routine", "Something you repeat, in an Area (drink water daily)."),
        Word("Note", "A note, principle, protocol, lesson, dynamic, or price quote filed inside an Area, Project, or Resource."),
        Word("Weekly review", "Guided 5-step GTD and CCAR checklist (Capture, Clarify, Organise, Reflect, Engage) in Review before queuing for Gemini."),
        Word("Cleanse", "What Gemini does at Hand over before filing: spots duplicates, gives each thing one home, keeps projects under the cap, aligns contexts and obstacles, and asks you."),
        Word("Keep, schedule or drop", "When something slipped 3 times, Review asks whether to keep it, move it to Future log, or drop it."),
    )

    /** One line on top of the Help screen: the idea every scenario follows. */
    const val IDEA = "Talk to Jarvis any time. It keeps what you say and reminds you. Gemini sorts it into your memory when you tap Hand over."

    val SCENARIOS: List<Scenario> = listOf(
        Scenario(
            "first-day", "The first day", "You just installed Jarvis",
            listOf(
                Step("Add the free keys", "Jarvis asks for a Gemini and a Groq key first, and shows the page that makes each.", "Both are free. Jarvis does not open until it has them."),
                Step("Connect your memory", "Settings, Memory & Gemini, Connection: sign in to Neo4j Aura and let Jarvis set up the empty database.", "Your memory lives there, not on the phone. The phone keeps a copy to read."),
                Step("Teach Gemini", "The setup guide (⋮ → Setup steps) walks you through adding the connector and the Jarvis skill in Gemini.", "The connector lets Gemini reach your memory; the skill teaches it to be Jarvis. Both are added once."),
                Step("Say hello", "Tap Wake and tell Jarvis a little about your life, your work and what you want.", "Ramble. It is kept as you said it, and Gemini files it later."),
            ),
        ),
        Scenario(
            "morning", "Morning", "You wake up and want to know the day",
            listOf(
                Step("Wake Jarvis", "Tap Wake, the round button in the middle, or say “Hey Google, hey Jarvis” near a Google speaker.", "The Google Home way needs a routine made once: Settings, Talking & voice, Google Home wake."),
                Step("Ask for the day", "Say “brief me” or “what is on today”.", "Jarvis reads your memory and tells you what is due, the routines of the day and anything stuck."),
                Step("Look at Now", "Open Now to see your next anchor, any open prerequisite, and your single best next action.", "Tick Done, defer with Later, or tap Blocked if something is in the way."),
            ),
        ),
        Scenario(
            "on-the-go", "A thought on the go", "Walking, cooking or driving, something comes to mind",
            listOf(
                Step("Just say it", "Tap Wake and say it the way it comes: a task, a worry, an idea, a date.", "You do not need commands or the right words."),
                Step("Jarvis keeps it", "It says back what it understood in a line, and keeps your words as a capture.", "A capture waits in the inbox. Nothing you say is lost, even if the talk is cut."),
                Step("Get on with your day", "You do not have to sort anything now.", "Gemini files the captures the next time you hand over."),
            ),
        ),
        Scenario(
            "long-talk", "A long ramble", "You want to think aloud for 10 or 20 minutes",
            listOf(
                Step("Start talking", "Tap Wake and talk freely; pause as long as you like to think.", "Jarvis waits for you to finish instead of jumping in, and keeps listening through pauses."),
                Step("Jarvis follows along", "It answers when you stop, asks only what it needs, and notes everything you mention.", "A second, slower model follows the whole talk so details are not missed."),
                Step("End it", "Say you are done, or tap Sleep. Jarvis reads back a short list of what it kept.", "The whole talk becomes one capture for Gemini to file."),
            ),
        ),
        Scenario(
            "evening-sort", "Evening: sorting with Gemini", "Once a day, the Gemini tab shows a dot",
            listOf(
                Step("Open the Gemini tab", "The dot means something is waiting: your talks, the phone's changes, unsorted notes.", "Tap ? on that tab for what each button does."),
                Step("Tap Hand over", "Jarvis sends everything waiting to Gemini in one go. You do not need to queue first.", "Gemini, with the Jarvis skill, files it into your memory."),
                Step("Read what changed", "Gemini says what it filed. The phone reads the new memory back in a few minutes.", "Today and Structure then show the filed things."),
            ),
        ),
        Scenario(
            "journal", "Writing a journal", "You want to get the day off your chest",
            listOf(
                Step("Tell Jarvis", "Talk or type how the day went, how you feel.", "Jarvis notices it sounds like a journal entry."),
                Step("Choose how it is kept", "Jarvis asks: Private, Normal, or not a journal.", "Private entries stay out of searches and history unless you ask for them."),
                Step("Read it later", "The Journal tab keeps your entries, with Save to write one by hand.", "Gemini sorts the journal into your memory when you hand over."),
            ),
        ),
        Scenario(
            "nudged", "Something is slipping", "A deadline is close or a task has not moved",
            listOf(
                Step("Jarvis speaks up", "When something urgent is close, Jarvis tells you; the rest waits as a card on Today.", "It keeps quiet in quiet hours and when you asked for quiet."),
                Step("Say what you want", "Each card on Today shows what you can say, like “move it to next Friday” or “drop it”.", "Jarvis queues what you said; Gemini decides the details when you hand over. Later hides a card for a while."),
                Step("Need quiet?", "In the chat, the Zzz button keeps Jarvis quiet for an hour, the evening or until morning.", "Tap it again to let Jarvis speak up."),
            ),
        ),
        Scenario(
            "sunday", "Sunday evening: plan the week", "A review card shows in Review",
            listOf(
                Step("Start the review", "Open Review to go through your 5-step checklist, settle stalled items, and queue it for Gemini.", "The weekly review comes on Sunday evening, the monthly from the first Sunday."),
                Step("Check Waiting For & Agenda", "Look at Waiting For, chronological upcoming dates, and Future log in Review.", "Move anything stalled cleanly without cluttering Now."),
                Step("Hand over", "Under Settings → Memory & Gemini, tap Hand over to review and plan the week with Gemini.", "Gemini reads your projects, areas, waiting-for list, and routines and plans with you."),
            ),
        ),
        Scenario(
            "reorganise", "Tidying up your life", "Your projects and areas no longer fit",
            listOf(
                Step("Look at Structure", "Open the Projects, Areas, Resources and Archive to see what lives where.", "Structure is a map to look at. Tap a heading to open or close it."),
                Step("Tell Jarvis the change", "Say it: “move the wardrobe project to Home”, “retire my routines”, “pause NeetCode”.", "Nothing is ever deleted: a retired item goes to the Archive and can come back."),
                Step("Hand over", "The change shows in the queue at the bottom until you tap Hand over on the Gemini tab.", "Gemini makes the change with the Jarvis skill and asks if anything is unclear."),
            ),
        ),
        Scenario(
            "skill-update", "After an app update", "The Gemini tab says an update is waiting",
            listOf(
                Step("Copy the new skill", "Gemini tab: follow the steps to copy the skill text from the app.", "The skill is made inside the app, so it always matches this version."),
                Step("Paste it in Gemini", "In Gemini, open the Jarvis skill, Edit manually, replace everything, Save.", "Your memories are not touched."),
                Step("Reconnect", "In Gemini on the web, type “@jarvis brief” and send it.", "The skill writes its version to your memory, and the dot goes away."),
            ),
        ),
    )
}
