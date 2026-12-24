package dev.freellm

/** One key of a provider as the router sees it: [group] is its account (keys of one group share every allowance); [restUntil] is when it may be used again (0: now). */
data class KeyOption(val id: String, val label: String, val group: String, val restUntil: Long = 0L)

/**
 * The configuration of [FreeLlm], in one place (25/6.3; it was `FreeWorld`): what the library asks the app, and the few things the app tells it. **The library holds no secrets and no
 * state of the app's**: keys, rests and grades are read through these functions, and what the library decides about them (a key put aside, a provider held, a key made the one in use) is
 * written back through [restKey], [rotateKey], [holdProvider], [useKey] and [keyHealth]. Fakes in tests; the settings in the app.
 */
class FreeLlmConfig(
    val now: () -> Long,
    /** The keys of a provider, with their accounts and rests. The app passes accounts in; the secret itself is read by the client ([OpenAiCompatClient]'s `keyFor`). */
    val keys: (Provider) -> List<KeyOption>,
    val modelRestUntil: (ModelRef) -> Long = { 0L },
    /** When a provider's free limit holds all its free models (Gemini's day pause, OpenRouter's day), 0 when it does not. */
    val providerHeldUntil: (Provider) -> Long = { 0L },
    val grade: (ModelRef, Duty) -> Grade = { _, _ -> Grade.UNTESTED },
    /** 0..1: answers against failures over the last day, newer counting more. */
    val reliability: (ModelRef) -> Double = { 1.0 },
    /** Why the key test says key [keyId]'s account cannot call the model (gone, refused); null when nothing says so. */
    val unavailable: (ModelRef, String) -> String? = { _, _ -> null },
    val activeKey: (Provider) -> String? = { null },
    /** A time as the app's user reads it ("20:14"). */
    val describe: (Long) -> String = { it.toString() },
    val providers: Set<Provider> = Provider.entries.toSet(),
    /** Called when a call is about to go out on key [KeyOption.id] of the provider: the client reads the key in use, so the app makes it the one in use. */
    val useKey: (Provider, String) -> Unit = { _, _ -> },
    /** The account group of key [String] of the provider: the app's word first, else what a refusal's organisation said, else the key alone. */
    val groupOf: (Provider, String) -> String = { _, id -> "key:$id" },
    /** A refusal named an organisation (as a hash): the app files the key under it. */
    val noteOrg: (Provider, String, String) -> Unit = { _, _, _ -> },
    /** Key [String] of the provider is put aside until the time (a limit used up, a key refused); the app keeps it and shows it in [KeyOption.restUntil]. */
    val restKey: (Provider, String, Long) -> Unit = { _, _, _ -> },
    /** Makes the provider's next usable key of another account the one in use and says which; null when there is none. The app also lifts what was held against the old key. */
    val rotateKey: (Provider) -> KeyOption? = { null },
    /** What a call said about a key: it answered (true) or failed (false) and the words for it. */
    val keyHealth: (Provider, String, Boolean, String) -> Unit = { _, _, _, _ -> },
    /** Optional typed variant of [keyHealth] that passes the [PingKind] decided where the error arose. */
    val keyHealthTyped: ((Provider, String, Boolean, String, PingKind?) -> Unit)? = null,
    /** The provider's free limit is used up until the time (see [Provider.holdsOnDailyQuota]); the app keeps it and reports it through [providerHeldUntil]. */
    val holdProvider: (Provider, Long) -> Unit = { _, _ -> },
    /** How the fallback waits for a model that is back within seconds; tests move the fake clock instead. */
    val sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    /** The owner's allow list: when not null only these models may be used. */
    val allow: () -> Set<ModelRef>? = { null },
    /** The owner's deny list: these models are never used. */
    val deny: () -> Set<ModelRef> = { emptySet() },
    /** The owner's pins: these models go first, in this order, in every ranked request, when they can serve. */
    val pins: () -> List<ModelRef> = { emptyList() },
    /** What a real call said about a key's credential: refused (true, only [LlmException.keyRejected]) or accepted (false, it answered). Rate limits, quota, timeouts and server errors say nothing. The [String] is the key id, empty when the provider has no key list. */
    val keyAuth: (Provider, String, Boolean) -> Unit = { _, _, _ -> },
)

/** How a candidate scored: grade first, times what is left of its room, times how reliably it answered. */
data class Score(val grade: Grade, val base: Double, val headroom: Double, val headroomFactor: Double, val reliability: Double) {
    val total get() = base * headroomFactor * reliability
}

/** A model on a key with room for the request, and why it ranks where it does. */
data class PickedModel(val model: TierModel, val key: KeyOption, val account: Account, val room: Room, val score: Score, val sticky: Boolean = false) {
    val ref get() = model.ref

    /** : where it goes and why, in one line. */
    fun line(note: String): String =
        "${ref.provider.label} key \"${key.label}\" · ${ref.id} · room ${(room.headroom * 100).toInt()}%" + (room.tokens?.let { " (about $it tokens now)" } ?: "") +
            " · score ${score.total.fmt()} = ${score.grade.name.lowercase()} ${score.base.fmt()} × room ${score.headroomFactor.fmt()} × reliability ${score.reliability.fmt()} · $note"

    private fun Double.fmt(): String { val n = (this * 100).toInt(); return "${n / 100}.${(n % 100).toString().padStart(2, '0')}" }
}

/** A model that cannot serve now, and why in the user's words. [until] is when it may (0: no telling); [waitable]: a short wait is the answer (a rest, a full minute), not another model. */
data class Excluded(val model: TierModel, val why: String, val until: Long = 0L, val waitable: Boolean = false) {
    val line get() = "${model.provider.label} ${model.id}: $why"
}

data class Ranking(val candidates: List<PickedModel>, val excluded: List<Excluded>) {
    /** : one line per model that could not serve. */
    fun why(): List<String> = excluded.map { it.line }
}

/**
 * : each call picks the best graded allowance with room. For a [Duty], every catalogue model of the role ([FreeTiers]) passes hard gates: a key (not resting, not refused by
 * the key test), the provider's free limit not holding it, the model not resting after failures (`ModelStats`), tools when the request has them, a context larger than the
 * estimate, and room in every window of its allowance for the estimate plus the calls already out ([UsageLedger], -3.2). What passes is scored: **grade first** (PASS above
 * UNTESTED above WEAK, then the catalogue's tier), **times headroom** (the worst window's remaining fraction: no demotion above [DEMOTE_BELOW], then falling to [FLOOR] of the score),
 * **times recent reliability**. The key within a model is the one whose account has the most room.
 *
 * A model stays put: the one that served a role last is first again for [STICKY_MODEL_MS] while it has room, and a key stays for [STICKY_KEY_MS] (a skill run's rounds reach
 * Groq's prompt cache). A failure ([failed]) moves it. Background work leaves [RESERVE] of a day's allowance for what the user asks.
 */
class FreeRouter(private val world: FreeLlmConfig, private val ledger: UsageLedger, private val catalogue: List<TierModel>) {
    private val stickyModel = HashMap<Duty, Pair<ModelRef, Long>>()
    private val stickyKey = HashMap<ModelRef, Pair<String, Long>>()
    private var lastServed: Triple<ModelRef, String, Long>? = null
    private var lastFailure: Triple<ModelRef, String, Long>? = null

    // ---- keys

    /** The key of [ref]'s provider to use, or why none can be: keys of one account count once (the one in use, else the first), and the one whose account has the most room wins. */
    private class KeyPick(val key: KeyOption?, val account: Account?, val room: Room?, val why: String?, val until: Long, val waitable: Boolean)

    private fun pickKey(ref: ModelRef, estimate: Int, background: Boolean): KeyPick {
        val t = world.now()
        val keys = world.keys(ref.provider)
        if (keys.isEmpty()) return KeyPick(null, null, null, "no ${ref.provider.label} key", 0, false)
        val usable = keys.filter { it.restUntil <= t }
        if (usable.isEmpty()) {
            val soon = keys.minOf { it.restUntil }
            return KeyPick(null, null, null, "every ${ref.provider.label} key is resting until ${world.describe(soon)}", soon, false)
        }
        val callable = usable.filter { world.unavailable(ref, it.id) == null }
        if (callable.isEmpty()) return KeyPick(null, null, null, "the key test says ${usable.size.let { if (it == 1) "this key's account" else "these keys' accounts" }} cannot call it (${world.unavailable(ref, usable.first().id)})", 0, false)
        val active = world.activeKey(ref.provider)
        val perGroup = callable.groupBy { it.group }.values.map { g -> g.firstOrNull { it.id == active } ?: g.first() }
        val rooms = perGroup.map { k -> Triple(k, Account(ref.provider, k.group), ledger.room(Account(ref.provider, k.group), ref, estimate)) }
        val fitting = rooms.filter { it.third.fits }
        if (fitting.isEmpty()) {
            val next = rooms.minBy { it.third.blockedUntil }
            val r = next.third
            val when_ = if (r.blockedBy == "day full") "day full until ${world.describe(r.blockedUntil)}" else "minute full until ${world.describe(r.blockedUntil)}"
            return KeyPick(null, null, null, when_, r.blockedUntil, r.blockedBy != "day full")
        }
        val reserve = background && catalogue.any { it.ref == ref }
        val reserved = if (reserve) fitting.filter { it.third.dayFraction > RESERVE } else fitting
        if (reserved.isEmpty()) {
            val f = fitting.maxOf { it.third.dayFraction }
            return KeyPick(null, null, null, "kept for what you ask (${(f * 100).toInt()}% of the day left; background work stops at ${(RESERVE * 100).toInt()}%)", 0, false)
        }
        // the key that served this model lately stays while it has room (the prompt cache)
        val stuck = stickyKey[ref]?.takeIf { t - it.second < STICKY_KEY_MS }?.first
        val keep = reserved.firstOrNull { it.first.id == stuck && it.third.headroom >= DEMOTE_BELOW }
        val best = keep ?: reserved.maxWith(compareBy<Triple<KeyOption, Account, Room>> { it.third.headroom }.thenBy { it.third.tokens ?: Int.MAX_VALUE })
        return KeyPick(best.first, best.second, best.third, null, 0, false)
    }

    /** The key and account a call to [ref] goes on, for a model that need not be in the catalogue (a ticked or custom one); null with no usable key (the call then says why itself). */
    fun chooseKey(ref: ModelRef, estimate: Int): Pair<KeyOption, Account>? = pickKey(ref, estimate, false).let { p -> if (p.key != null) p.key to p.account!! else null }

    // ---- ranking

    private fun eligible(tm: TierModel, role: Duty) = role in tm.duties || (role == Duty.HEAVY && world.grade(tm.ref, Duty.HEAVY) == Grade.PASS)

    fun rank(
        role: Duty, estimate: Int = DEFAULT_ESTIMATE, needsTools: Boolean = true, background: Boolean = false, exclude: Set<ModelRef> = emptySet(),
    ): Ranking {
        val t = world.now()
        val ok = ArrayList<PickedModel>()
        val out = ArrayList<Excluded>()
        for (tm in catalogue) {
            if (!eligible(tm, role)) continue
            val ref = tm.ref
            fun no(why: String, until: Long = 0L, waitable: Boolean = false) { out += Excluded(tm, why, until, waitable) }
            when {
                tm.provider !in world.providers -> no("not a free-tier provider of the pool")
                needsTools && !tm.tools -> no("no tools")
                tm.context <= estimate -> no("too large for its context (about $estimate tokens, it takes ${tm.context})")
                ref in exclude -> no("failed for this request")
                world.providerHeldUntil(tm.provider) > t -> world.providerHeldUntil(tm.provider).let { no("${tm.provider.label}'s free limit holds it until ${world.describe(it)}", it) }
                world.modelRestUntil(ref) > t -> world.modelRestUntil(ref).let { no("resting until ${world.describe(it)}", it, waitable = true) }
                else -> {
                    val p = pickKey(ref, estimate, background)
                    if (p.key == null) { no(p.why!!, p.until, p.waitable); continue }
                    val grade = world.grade(ref, role)
                    val base = baseOf(tm, grade)
                    val h = p.room!!.headroom
                    val factor = if (h >= DEMOTE_BELOW) 1.0 else maxOf(FLOOR, h / DEMOTE_BELOW)
                    ok += PickedModel(tm, p.key, p.account!!, p.room, Score(grade, base, h, factor, world.reliability(ref)))
                }
            }
        }
        val sorted = ok.sortedByDescending { it.score.total }.toMutableList()
        // a model stays put while it has room: the one that served this role lately goes first
        stickyModel[role]?.takeIf { t - it.second < STICKY_MODEL_MS }?.first?.let { ref ->
            val i = sorted.indexOfFirst { it.ref == ref }
            if (i > 0 && sorted[i].score.headroomFactor >= 1.0) sorted.add(0, sorted.removeAt(i).copy(sticky = true))
            else if (i == 0) sorted[0] = sorted[0].copy(sticky = true)
        }
        return Ranking(sorted, out)
    }

    fun pick(role: Duty, estimate: Int = DEFAULT_ESTIMATE, needsTools: Boolean = true, background: Boolean = false, exclude: Set<ModelRef> = emptySet()): PickedModel? =
        rank(role, estimate, needsTools, background, exclude).candidates.firstOrNull()

    /** Why [ref] cannot serve now (as a [role] model, else any role it has), or null when it can. */
    fun whyNot(ref: ModelRef, estimate: Int = DEFAULT_ESTIMATE): String? {
        val tm = catalogue.firstOrNull { it.ref == ref } ?: return "not in the free-tier catalogue"
        val roles = tm.duties.ifEmpty { setOf(Duty.HEAVY) }
        val rankings = roles.map { rank(it, estimate, needsTools = tm.tools) }
        if (rankings.any { r -> r.candidates.any { it.ref == ref } }) return null
        return rankings.firstNotNullOfOrNull { r -> r.excluded.firstOrNull { it.model.ref == ref }?.why } ?: "not trusted with this role"
    }

    // ---- what happened (stickiness and the log line)

    /** A call to [ref] on key [keyId] was answered: it stays the pick for its roles, and the key for itself. */
    fun served(ref: ModelRef, keyId: String) {
        val t = world.now()
        for (role in listOf(Duty.HEAVY, Duty.LIGHT)) {
            val tm = catalogue.firstOrNull { it.ref == ref } ?: break
            if (role in tm.duties || world.grade(ref, role) == Grade.PASS) stickyModel[role] = ref to t
        }
        stickyKey[ref] = keyId to t
        lastServed = Triple(ref, keyId, t)
    }

    /** A call to [ref] failed ([why]): it no longer stays, so the next pick moves (once: the failed model is excluded by the caller for that request). */
    fun failed(ref: ModelRef, why: String) {
        stickyModel.entries.removeAll { it.value.first == ref }
        stickyKey.remove(ref)
        lastFailure = Triple(ref, why, world.now())
    }

    /** : "sticky", "moved after …" or "new pick" for a call to [ref] on [keyId] now. */
    fun movement(ref: ModelRef, keyId: String): String {
        val t = world.now()
        lastFailure?.takeIf { t - it.third < MOVED_MS && it.first != ref }?.let { return "moved after ${it.first.id}: ${it.second}" }
        lastServed?.takeIf { it.first == ref && it.second == keyId && t - it.third < STICKY_MODEL_MS }?.let { return "sticky" }
        return "new pick"
    }

    companion object {
        /** A model's score before room and reliability: its grade first, then its tier, then its rank in the catalogue. */
        fun baseOf(tm: TierModel, grade: Grade): Double =
            when (grade) { Grade.PASS -> 3.0; Grade.UNTESTED -> 2.0; Grade.WEAK -> 0.5 } + tm.tier.bonus - tm.rank / 10_000.0

        /** The size assumed for a request not built yet. The run checks the real one (RequestFit) and moves on when it does not fit. */
        const val DEFAULT_ESTIMATE = 3_000
        /** The remaining fraction below which a model is demoted, and the least of its score it keeps. */
        const val DEMOTE_BELOW = 0.20
        const val FLOOR = 0.10
        /** The part of a day's allowance background work leaves for what the user asks. */
        const val RESERVE = 0.30
        const val STICKY_MODEL_MS = 30 * 60_000L
        const val STICKY_KEY_MS = 5 * 60_000L
        private const val MOVED_MS = 120_000L

        /** Answers against failures over the last day (keys' own refusals are not the model's), newer counting more: 1.0 with nothing seen, never below 0.5. */
        fun reliability(stats: ModelStats, now: Long): Double {
            val seen = stats.outcomes.filter { now - it.at <= 86_400_000L && it.kind != PingKind.KEY }
            if (seen.isEmpty()) return 1.0
            var good = 0.0; var all = 0.0
            seen.forEachIndexed { i, o -> val w = 1.0 + i.toDouble() / seen.size; all += w; if (o.ok) good += w }
            return 0.5 + 0.5 * good / all
        }
    }
}
