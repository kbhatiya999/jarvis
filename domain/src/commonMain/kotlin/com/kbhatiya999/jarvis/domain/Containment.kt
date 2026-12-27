package com.kbhatiya999.jarvis.domain

/**
 * 145/40.55 Pure inherited put-off / closed state rule (D-127, docs/design-v2/14-revolution.md "Inside, and put off").
 *
 * Nothing is rewritten on a child item when a parent is put off or closed; the child keeps its own dates and state.
 * Readers and ring-time alarms ask [stateOf] / [decide] with the item and a lookup of its ancestors:
 * - Task / Appointment / Routine `IN` Project or Area (`homeId`)
 * - Project `SERVES` Area (`servesId`)
 * - Area `PART_OF` Area (`partOfId` / `homeId` / `servesId`)
 *
 * Cycle-safe and fail-open: if an ancestor cannot be found in [lookup], the walk stops and returns [State.Live]
 * (or the nearest already-found held state). Private/vault ancestor titles are masked as "something".
 */
object Containment {

    /** Snapshot of one item's containment links and status. Zero dependencies outside stdlib. */
    data class Node(
        val id: String,
        val title: String,
        val kinds: Set<String> = emptySet(),
        val status: String? = null,
        val waitingOn: String? = null,
        val wakeAtMs: Long? = null,
        val archived: Boolean = false,
        /** `IN` parent id (Project or Area) for Task/Appointment/Routine/Area. */
        val homeId: String? = null,
        /** `SERVES` parent id (Area) for Project. */
        val servesId: String? = null,
        /** Optional `PART_OF` parent id for Area (if known separately from [homeId]). */
        val partOfId: String? = null,
        val visibility: String = "normal",
        val isBill: Boolean = false,
        val dueKind: String? = null,
        val hasDate: Boolean = false,
        /** True = fixed/hard date, false = soft/flexible date, null = cannot tell (fail open -> rings). */
        val dateFixed: Boolean? = null,
    )

    /** Inherited state from an item's ancestors (never from the item's own status). */
    sealed interface State {
        data object Live : State

        data class Held(
            val byId: String,
            val byTitle: String,
            val untilMs: Long?,
            val isPrivate: Boolean = false,
        ) : State

        data class Closed(
            val byId: String,
            val byTitle: String,
            val status: String,
            val isPrivate: Boolean = false,
        ) : State
    }

    /** Result of the single gate check for a list, pick, nudge, plan, letter or alarm. */
    data class Decision(
        val state: State,
        val show: Boolean,
        val exceptionReason: String? = null,
        val ringSuffix: String = "",
    )

    private val CLOSED_STATUSES = setOf("done", "dropped", "declined", "lapsed")

    /**
     * Walk all ancestors of [node] using [lookup] (cycle-safe, fail-open).
     *
     * Rules:
     * - An expired pause (`waiting` / `paused` with `wakeAtMs <= nowMs`) is treated as no longer holding.
     * - A [State.Closed] ancestor further up overrides a [State.Held] ancestor closer in.
     * - If an ancestor id is missing from [lookup], stop safely (fail open).
     * - If an ancestor is `private` or `vault`, its title is withheld (`isPrivate = true`).
     */
    fun stateOf(node: Node, lookup: (String) -> Node?, nowMs: Long): State {
        val visited = HashSet<String>()
        visited.add(node.id)
        var held: State.Held? = null

        val queue = ArrayDeque<String>()
        enqueueParents(node, queue)

        while (queue.isNotEmpty()) {
            val parentId = queue.removeFirst()
            if (parentId.isBlank() || !visited.add(parentId)) continue
            val parent = lookup(parentId) ?: continue
            val parentPrivate = parent.visibility.trim().lowercase() != "normal"
            val shownTitle = if (parentPrivate) "" else parent.title.ifBlank { "parent" }

            val st = parent.status?.trim()?.lowercase()
            if (parent.archived || (st != null && st in CLOSED_STATUSES)) {
                val closedStatus = when {
                    st == "done" -> "done"
                    st == "dropped" || st == "declined" || st == "lapsed" -> "dropped"
                    else -> "archived"
                }
                return State.Closed(parent.id, shownTitle, closedStatus, isPrivate = parentPrivate)
            }

            if (st == "waiting" && parent.waitingOn?.trim()?.lowercase() == "paused") {
                val wake = parent.wakeAtMs
                val stillHeld = wake == null || wake > nowMs
                if (stillHeld && held == null) {
                    held = State.Held(parent.id, shownTitle, wake, isPrivate = parentPrivate)
                }
            }

            enqueueParents(parent, queue)
        }

        return held ?: State.Live
    }

    private fun enqueueParents(n: Node, out: ArrayDeque<String>) {
        n.homeId?.takeIf { it.isNotBlank() }?.let { out.addLast(it) }
        n.servesId?.takeIf { it.isNotBlank() }?.let { out.addLast(it) }
        n.partOfId?.takeIf { it.isNotBlank() }?.let { out.addLast(it) }
    }

    /**
     * Decide whether [node] still reaches the person (in a list, pick, nudge, plan, letter or ringing alarm).
     * When the ancestor is [State.Held] OR [State.Closed], the same exceptions still show and ring.
     *
     * Legacy cascade-paused children (`waiting`/`paused` themselves while their parent is also `Held` with the same
     * `wakeAtMs`) still let exceptions through.
     */
    fun decide(
        node: Node,
        lookup: (String) -> Node?,
        nowMs: Long,
        textHint: String = "",
    ): Decision {
        val state = stateOf(node, lookup, nowMs)
        if (state is State.Live) {
            return Decision(state = state, show = true, exceptionReason = null, ringSuffix = "")
        }
        val reason = exceptionReason(node, textHint)
        val suffix = suffixFor(state)
        return Decision(
            state = state,
            show = reason != null,
            exceptionReason = reason,
            ringSuffix = if (reason != null) suffix else "",
        )
    }

    /** Convenience suffix when a caller already has a [State]. Never leaks private/vault parent titles. */
    fun suffixFor(state: State): String = when (state) {
        is State.Live -> ""
        is State.Held -> if (state.isPrivate || state.byTitle.isBlank()) {
            "(inside something put off)"
        } else {
            "(inside ${state.byTitle}, put off)"
        }
        is State.Closed -> {
            val word = if (state.status == "done") "finished" else "dropped"
            if (state.isPrivate || state.byTitle.isBlank()) {
                "(inside something $word)"
            } else {
                "(inside ${state.byTitle}, $word)"
            }
        }
    }

    /** Append [suffixFor] to [text] once, leaving [text] unchanged when [State.Live]. */
    fun withContext(text: String, state: State): String {
        val suffix = suffixFor(state)
        if (suffix.isEmpty()) return text
        if (text.contains(suffix)) return text
        return "$text $suffix"
    }

    /**
     * Plain-English reason why [node] must still reach the person even inside a held or closed parent,
     * or `null` if it should go quiet.
     *
     * A person's own soft day goes quiet; fixed appointments, hard deadlines, bills, forms, renewals, medicine,
     * family/pet, cost/legal terms, and unconfirmed or unclassified dates still ring.
     */
    fun exceptionReason(node: Node, textHint: String = ""): String? {
        if ("Appointment" in node.kinds) return "appointment"
        if (node.isBill) return "bill"
        if (node.dueKind?.trim()?.lowercase() == "hard") return "hard deadline"

        val hay = buildString {
            append(node.title)
            if (textHint.isNotBlank()) {
                append(' ')
                append(textHint)
            }
        }.lowercase()

        if (isMedicineOrHealth(hay)) return "medicine"
        if (DEPOSIT_RE.containsMatchIn(hay)) return "paid deposit"
        if (MONEY_OWED_RE.containsMatchIn(hay)) return "money owed"
        if (HOUSE_VISIT_RE.containsMatchIn(hay)) return "someone coming"
        if (EXPIRES_RE.containsMatchIn(hay)) return "expires"
        if (BILL_RE.containsMatchIn(hay)) return "bill"
        if (FORM_RE.containsMatchIn(hay)) return "form"
        if (FAMILY_PET_RE.containsMatchIn(hay)) return "family or pet"
        if (COST_OR_UNKNOWN_RE.containsMatchIn(hay)) return "may cost something"

        // A person's own soft day goes quiet; fixed or unconfirmed/unclassified dates still ring.
        if (node.hasDate) return when (node.dateFixed) {
            true -> "fixed date"
            null -> "date not confirmed fixed"
            false -> null
        }

        return null
    }

    internal fun isMedicineOrHealth(lowerText: String): Boolean =
        MEDICINE_RE.containsMatchIn(lowerText)

    internal fun isMoneyOrLegal(lowerText: String): Boolean =
        DEPOSIT_RE.containsMatchIn(lowerText) ||
            MONEY_OWED_RE.containsMatchIn(lowerText) ||
            BILL_RE.containsMatchIn(lowerText) ||
            COST_OR_UNKNOWN_RE.containsMatchIn(lowerText)

    internal fun isFormOrExpiry(lowerText: String): Boolean =
        EXPIRES_RE.containsMatchIn(lowerText) ||
            FORM_RE.containsMatchIn(lowerText)

    private val MEDICINE_RE = Regex(
        """\b(medicine|medication|meds|pill|pills|prescription|tablet|tablets|insulin|inhaler|antibiotic|antibiotics|pharmacy|chemist|dose|refill|doctor|dentist|clinic|hospital)\b""",
    )
    private val DEPOSIT_RE = Regex(
        """\b(deposit|prepaid|non-?refundable|booking fee|retainer)\b""",
    )
    private val MONEY_OWED_RE = Regex(
        """\b(owes me|owes us|owed to me|owed to us|money owed|refund|reimburse|reimbursement|pay me back|pay us back|claim back)\b""",
    )
    private val HOUSE_VISIT_RE = Regex(
        """\b(coming to the house|coming over|coming round|plumber|electrician|handyman|builder|contractor|technician|engineer|surveyor|inspector|inspection|gas check|boiler service|delivery|booked for)\b""",
    )
    private val EXPIRES_RE = Regex(
        """\b(expire|expires|expiry|expiration|expiring|renewal|renew|renewing|passport|visa|licen[cs]e|warranty|mot|insurance)\b""",
    )
    private val BILL_RE = Regex(
        """\b(bill|bills|invoice|rent|mortgage|council tax|tax due|tax return|utility|electricity bill|gas bill|water bill|broadband bill|payment due|payment)\b""",
    )
    private val FORM_RE = Regex(
        """\b(form|forms|application|filing|submission|submit|registration|register|permit|certificate|declaration|paperwork|deadline|notice period)\b""",
    )
    private val FAMILY_PET_RE = Regex(
        """\b(mum|mom|dad|parent|parents|family|child|children|kid|kids|school|baby|vet|dog|cat|pet)\b""",
    )
    private val COST_OR_UNKNOWN_RE = Regex(
        """\b(fine|penalty|fee|charge|late fee|interest|cancel|cancellation|court|legal|summons|contract|lease)\b""",
    )
}
