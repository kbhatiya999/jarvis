package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.ScreenRequest
import com.kbhatiya999.jarvis.core.Screens
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.agent.AgentClock
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry

/**
 * 131/1.1 Screen navigation requests, item pointing, and voice-driven reorganise preview/queueing.
 * Extracted from `JournalOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class NavigationUseCase(
    private val showChoices: (VoiceChoices) -> Unit = {},
    private val catalogue: Watchable<Catalogue.Saved>,
    private val connectionKey: () -> String,
    private val screenRequest: Watchable<ScreenRequest?>,
    private val nextRequestId: () -> Long,
    private val pointAt: Watchable<String?>,
    private val resolvePlanningCandidate: (String) -> Candidate?,
    private val resolveVoiceCandidate: (String) -> Candidate?,
    private val projectedCatalogue: () -> List<CatalogueEntry>,
    private val voiceOps: Set<ReorgRequest.Op>,
    private val clock: () -> AgentClock,
    private val now: () -> Long,
    private val undoable: () -> List<ReorgUndo.Offer>,
    private val reorgPreview: (ReorgRequest.Op, ReorgRequest.Target, ReorgRequest.Arg) -> ReorgRequest.Preview,
    private val askGeminiToReorganise: (ReorgRequest.Preview) -> String,
) {
    /** Asks the app to show [name] (chat, today, journal, settings, an item code, or "item"). False when unknown. */
    fun showScreen(name: String, item: String? = null): Boolean {
        if (!item.isNullOrBlank()) return showItem(item)
        val trimmed = name.trim()
        if (WantCode.parse(trimmed) != null) return showItem(trimmed)
        // 90/4.1 a page inside a screen wins over the screen ("calendar week" is the Week)
        val page = Screens.page(trimmed)
        val screen = page?.first ?: Screens.parse(trimmed) ?: return false
        screenRequest.value = ScreenRequest(screen, nextRequestId(), page = page?.second)
        return true
    }

    /** 47/3.1 Resolves [queryOrId] via voice/planning code + title lookup and opens the nested Item detail screen. */
    fun itemIdFor(queryOrId: String): String? {
        val q = queryOrId.trim()
        if (q.isEmpty()) return null
        return resolvePlanningCandidate(q)?.id
            ?: resolveVoiceCandidate(q)?.id
            ?: projectedCatalogue().firstOrNull {
                val parsed = WantCode.parse(q)
                it.id == q || (parsed != null && (it.code.equals(parsed, true) || it.altCodes.any { a -> a.equals(parsed, true) }))
            }?.id
    }

    /** 86/3.1 Points at an item where it stands, without opening it. */
    fun pointItem(queryOrId: String): Boolean {
        pointAt.value = itemIdFor(queryOrId) ?: return false
        return true
    }

    /** 47/3.1 Opens the item's own page. */
    fun showItem(queryOrId: String): Boolean {
        val id = itemIdFor(queryOrId) ?: return false
        screenRequest.value = ScreenRequest(Screens.ITEM, nextRequestId(), itemId = id)
        return true
    }

    /**
     * 31/5.5 The `reorganise` tool (voice, and the edit lane that shares it). 40/1.1: the person already said it, so it is **queued at once** through [askGeminiToReorganise], like the old Queue button, with no
     * sheet and no second yes. It checks that the op fits the item (from the phone's own copy) and, when a word it needs is missing (a new name, an area, a date, a kind), asks for that in words instead of guessing.
     * Returns what to tell them.
     */
    fun reorganiseByVoice(opWord: String, id: String, to: String, candidates: Map<String, Candidate> = emptyMap()): String {
        val op = ReorgRequest.Op.parse(opWord.trim().lowercase())?.takeIf { it in voiceOps } ?: return "I can end, retire, pause, resume, rename, move, merge or convert something, or take a change back: which one do you mean?"
        val cat = catalogue.value.takeIf { it.connection == connectionKey() }?.items.orEmpty()
        val entry = cat.firstOrNull { it.id == id }
        val title = entry?.title ?: candidates[id]?.title ?: return "I could not find that item to ${op.title.lowercase()}. Which one do you mean?"
        val kind = entry?.let { ParaTree.kindOf(it) } ?: candidates[id]?.kind?.replaceFirstChar { it.uppercase() } ?: "Task"
        val c = clock()
        refusal(op, kind, entry)?.let { return it }
        fun area(word: String) = cat.firstOrNull { !it.archived && "Area" in it.kinds && it.id != id && (it.id == word.trim() || it.title.equals(word.trim(), ignoreCase = true)) }
        val arg = when (op) {
            ReorgRequest.Op.PAUSE -> ReorgRequest.Arg(atMs = c.parseLocal("${to.trim().take(10)}T09:00")?.takeIf { it > now() })
            ReorgRequest.Op.CONVERT -> ReorgRequest.Arg(toKind = to.trim().lowercase().replaceFirstChar { it.uppercase() }.takeIf { it in setOf("Task", "Routine", "Project") })
            ReorgRequest.Op.MOVE, ReorgRequest.Op.MERGE_AREA -> area(to)?.let { ReorgRequest.Arg(toId = it.id, toTitle = it.title) } ?: ReorgRequest.Arg()
            ReorgRequest.Op.RENAME -> ReorgRequest.Arg(title = to.trim().takeIf { it.isNotEmpty() })
            ReorgRequest.Op.UNDO -> undoable().firstOrNull { it.change.target.id == id }?.let { ReorgRequest.Arg(group = it.change.id) } ?: return "There is nothing to take back for “$title”: only changes Gemini applied in the last ${ReorgUndo.DAYS} days can be undone."
            else -> ReorgRequest.Arg()
        }
        val p = runCatching { reorgPreview(op, ReorgRequest.Target(id, title, kind), arg) }.getOrNull()
            ?: return when (op) {
                ReorgRequest.Op.RENAME -> "What should “${title.take(60)}” be called?"
                ReorgRequest.Op.MOVE, ReorgRequest.Op.MERGE_AREA -> "Which area should “${title.take(60)}” go to?"
                ReorgRequest.Op.PAUSE -> "Until when should “${title.take(60)}” be paused?"
                ReorgRequest.Op.CONVERT -> "What should “${title.take(60)}” become: a task, a routine or a project?"
                else -> "I could not queue that: tell me which item and what to do."
            }
        // 145/37.1 ending takes a tap: a misheard "finish it" changes nothing
        if (op == ReorgRequest.Op.TERMINATE || op == ReorgRequest.Op.RETIRE) {
            showChoices(
                VoiceChoices(
                    question = "End “${title.take(60)}”?",
                    options = listOf("Yes, end it"),
                    recommended = -1,
                    why = "Nothing changes until you tap.",
                    allowNone = true,
                    expiresAtMs = now() + 120_000L,
                    onPick = { askGeminiToReorganise(p) },
                ),
            )
            return "Nothing changed yet. Tap “Yes, end it” on the screen to end “${title.take(60)}”."
        }
        val said = askGeminiToReorganise(p)
        return if ("queued" in said) "Queued for Gemini: ${op.title} ${title.take(60)}. It is applied when you hand over on the Gemini tab." else said
    }

    /** Why [op] does not fit an item of [kind] (and [entry] as the copy knows it), or null when it does. */
    fun refusal(op: ReorgRequest.Op, kind: String, entry: CatalogueEntry?): String? = when {
        op == ReorgRequest.Op.RETIRE && kind != "Routine" -> "Only a routine is retired: a ${kind.lowercase()} is terminated."
        op == ReorgRequest.Op.TERMINATE && kind in setOf("Area", "Resource") -> "An area is merged into another one, not terminated: which area should its things go to?"
        op == ReorgRequest.Op.MERGE_AREA && kind != "Area" -> "Only an area is merged into another one."
        op == ReorgRequest.Op.RESUME && entry?.status != "waiting" -> "That is not paused."
        else -> null
    }

    fun screenRequestHandled(request: ScreenRequest) {
        if (screenRequest.value == request) screenRequest.value = null
    }
}
