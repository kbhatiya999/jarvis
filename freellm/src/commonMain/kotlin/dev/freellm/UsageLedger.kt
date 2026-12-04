package dev.freellm

/** Where the ledger keeps what must survive a restart (a day's counts and the limits learned): a key-value store, nothing more. */
interface LedgerStore {
    fun get(key: String): String?

    /** null removes the key. */
    fun set(key: String, value: String?)
}

/** The account a key belongs to. Keys of one [group] share every allowance of the account ([KeyGroups]). */
data class Account(val provider: Provider, val group: String)

/** : room taken for a call that is out, until it comes back. */
class Lease internal constructor(internal val id: Long, internal val buckets: List<String>, val tokens: Int, val at: Long)

/**
 * : how much an allowance can take now, for a request of an estimated size. [headroom] is the worst window's remaining fraction (1.0 when no limit is known), [dayFraction] the worst
 * daily window's. [tokens] is the most one request may come to now (null: no token limit known). When it does not [fits], [blockedUntil] is when the full windows lift and [blockedBy] says
 * which ("minute full", "day full").
 */
data class Room(
    val headroom: Double, val dayFraction: Double, val tokens: Int?, val fits: Boolean,
    val limiting: Window?, val blockedUntil: Long = 0L, val blockedBy: String? = null,
)

/** What an allowance has used, for the settings screen. */
data class Usage(val minuteRequests: Int, val minuteTokens: Int, val dayRequests: Int, val dayTokens: Int, val leased: Int, val limits: Limits, val poolLimits: Limits?)

/**
 * : usage per allowance (account and model, or the account's pool), kept as a sliding minute (in memory) and a day that starts at the provider's boundary (kept, compact). Fed by
 * every reply's usage, with cached tokens apart (a provider whose cache is free of its limits, Groq, does not count them), and by Groq's headers, which are the truth for Groq and override
 * the local count. Limits are the catalogue's, tightened by what the providers said ([learn]); calls in flight hold their room ([lease]).
 *
 * A limit is only ever lowered, never raised, by learning; one learned more than [STALE_MS] ago is replaced at the next refusal instead of lowered.
 */
class UsageLedger(private val now: () -> Long, private val store: LedgerStore? = null, private val catalogue: ModelCatalogue) {
    private class Event(val at: Long, val tokens: Int, val input: Int)
    private class Truth(val at: Long, val remainingTokens: Int, val resetAt: Long)
    private class Bucket(val key: String) {
        val events = ArrayList<Event>()
        var day = Long.MIN_VALUE
        var dayReq = 0
        var dayTok = 0
        var learned = Limits()
        var learnedAt = 0L
        var truth: Truth? = null
    }

    private val buckets = HashMap<String, Bucket>()
    private val leases = HashMap<Long, Lease>()
    private var nextLease = 1L

    // ---- keys and storage

    private fun modelKey(a: Account, ref: ModelRef) = "${a.provider.name}|${a.group}|${ref.id}"
    private fun poolKey(a: Account) = "${a.provider.name}|${a.group}|*"

    /** The buckets a call to [ref] on [a] counts in: the model's own, and the account's pool for a provider that counts per account or whose catalogue names a pool. */
    private fun keysFor(a: Account, ref: ModelRef): List<String> =
        if (ProviderSpecs.of(a.provider).counting == Counting.PER_ACCOUNT || catalogue.of(ref)?.pool != null) listOf(modelKey(a, ref), poolKey(a)) else listOf(modelKey(a, ref))

    private fun bucket(key: String): Bucket = buckets.getOrPut(key) { Bucket(key).also { load(it) } }

    private fun load(b: Bucket) {
        val text = store?.get("ledger_${b.key}") ?: return
        try {
            for (part in text.split(';')) {
                val k = part.substringBefore('=')
                val v = part.substringAfter('=', "").split(',')
                when (k) {
                    "d" -> { b.day = v[0].toLong(); b.dayReq = v[1].toInt(); b.dayTok = v[2].toInt() }
                    "l" -> b.learned = Limits(v[0].toIntOrNull(), v[1].toIntOrNull(), v[2].toIntOrNull(), v[3].toIntOrNull(), v[4].toIntOrNull())
                    "a" -> b.learnedAt = v[0].toLong()
                }
            }
        } catch (e: Exception) { /* damaged: start again */ }
    }

    private fun save(b: Bucket) {
        val l = b.learned
        store?.set("ledger_${b.key}", "d=${b.day},${b.dayReq},${b.dayTok};l=${l.rpm ?: ""},${l.rpd ?: ""},${l.tpm ?: ""},${l.itpm ?: ""},${l.tpd ?: ""};a=${b.learnedAt}")
    }

    private fun dayOf(ref: ModelRef, provider: Provider): DayBoundary = catalogue.of(ref)?.day ?: ProviderSpecs.of(provider).day

    private fun rollDay(b: Bucket, boundary: DayBoundary) {
        val d = boundary.dayOf(now())
        if (b.day != d) { b.day = d; b.dayReq = 0; b.dayTok = 0 }
    }

    private fun prune(b: Bucket) { val cut = now() - MINUTE_MS; b.events.removeAll { it.at <= cut } }

    // ---- limits

    /** The model's own limits on [a]: the catalogue's, tightened by what was learned. */
    fun limits(a: Account, ref: ModelRef): Limits = (catalogue.of(ref)?.limits ?: Limits()).let { base ->
        if (ProviderSpecs.of(a.provider).counting == Counting.PER_ACCOUNT) base else base.tightenedBy(bucket(modelKey(a, ref)).learned)
    }

    /** The account-wide limits [ref] shares with the provider's other models, or null when it has none. */
    fun poolLimits(a: Account, ref: ModelRef): Limits? {
        val named = catalogue.of(ref)?.pool ?: catalogue.of(a.provider).firstNotNullOfOrNull { it.pool }
        val learned = bucket(poolKey(a)).learned
        val per = ProviderSpecs.of(a.provider).counting == Counting.PER_ACCOUNT
        if (named == null && !per) return null
        return (named ?: Limits()).tightenedBy(learned).takeIf { !it.isEmpty }
    }

    // ---- room

    private class W(val window: Window, val limit: Int, val remaining: Int, val need: Int, val reset: Long) {
        val fraction get() = (remaining.toDouble() / limit).coerceIn(0.0, 1.0)
        val ok get() = remaining >= need
    }

    private fun leased(key: String, at: Long): Pair<Int, Int> {
        var req = 0; var tok = 0
        for (l in leases.values) if (key in l.buckets && at - l.at < LEASE_MAX_MS) { req++; tok += l.tokens }
        return req to tok
    }

    private fun windows(b: Bucket, limits: Limits, boundary: DayBoundary, estimate: Int): List<W> {
        val t = now()
        prune(b); rollDay(b, boundary)
        val (leaseReq, leaseTok) = leased(b.key, t)
        val minuteTok = b.events.sumOf { it.tokens }
        val minuteIn = b.events.sumOf { it.input }
        val input = (estimate - TokenBudget.ANSWER_TOKENS).coerceAtLeast(0)
        val nextDay = boundary.nextStart(t)
        val out = ArrayList<W>()
        fun lifts(need: Int, limit: Int, value: (Event) -> Int): Long {
            // the moment enough of the minute's events have aged out to leave room for [need]
            var used = b.events.sumOf(value) + leaseTok
            for (e in b.events) { if (used + need <= limit) break; used -= value(e); if (used + need <= limit) return e.at + MINUTE_MS }
            return b.events.firstOrNull()?.let { it.at + MINUTE_MS } ?: (t + MINUTE_MS)
        }
        limits.rpm?.let { out += W(Window.RPM, it, it - b.events.size - leaseReq, 1, b.events.firstOrNull()?.let { e -> e.at + MINUTE_MS } ?: t) }
        limits.rpd?.let { out += W(Window.RPD, it, it - b.dayReq - leaseReq, 1, nextDay) }
        limits.tpm?.let { lim ->
            val truth = b.truth?.takeIf { t < it.resetAt }
            val used = if (truth != null) lim - (truth.remainingTokens - b.events.filter { it.at > truth.at }.sumOf { it.tokens }) else minuteTok
            out += W(Window.TPM, lim, lim - used - leaseTok, estimate, truth?.resetAt ?: lifts(estimate, lim) { it.tokens })
        }
        limits.itpm?.let { out += W(Window.ITPM, it, it - minuteIn - leaseTok, input, lifts(input, it) { e -> e.input }) }
        limits.tpd?.let { out += W(Window.TPD, it, it - b.dayTok - leaseTok, estimate, nextDay) }
        return out
    }

    private fun allWindows(a: Account, ref: ModelRef, estimate: Int): List<W> {
        val boundary = dayOf(ref, a.provider)
        val own = windows(bucket(modelKey(a, ref)), limits(a, ref), boundary, estimate)
        val pooled = poolLimits(a, ref)?.let { windows(bucket(poolKey(a)), it, boundary, estimate) } ?: emptyList()
        return own + pooled
    }

    /** What [a] can take now for a request of [estimate] tokens (leases of calls in flight counted). */
    fun room(a: Account, ref: ModelRef, estimate: Int): Room {
        val ws = allWindows(a, ref, estimate)
        if (ws.isEmpty()) return Room(1.0, 1.0, null, true, null)
        val tightest = ws.minBy { it.fraction }
        val bad = ws.filter { !it.ok }
        val tokenRoom = ws.filter { it.window == Window.TPM || it.window == Window.ITPM || it.window == Window.TPD }
            .minOfOrNull { w -> if (w.window == Window.ITPM) w.remaining + TokenBudget.ANSWER_TOKENS else w.remaining }?.coerceAtLeast(0)
        return Room(
            headroom = tightest.fraction,
            dayFraction = ws.filter { it.window.daily }.minOfOrNull { it.fraction } ?: 1.0,
            tokens = tokenRoom,
            fits = bad.isEmpty(),
            limiting = tightest.window,
            blockedUntil = bad.maxOfOrNull { it.reset } ?: 0L,
            blockedBy = if (bad.isEmpty()) null else if (bad.any { it.window.daily }) "day full" else "minute full",
        )
    }

    /** One window of an allowance as the settings screen shows it: what is left of [limit] now, and when it lifts if it is full. */
    data class WindowLeft(val window: Window, val limit: Int, val remaining: Int, val resetAt: Long)

    /** Every window with a known limit on [a] for [ref] (the model's own and the account's pool), what is left of each now (calls out counted). */
    fun left(a: Account, ref: ModelRef): List<WindowLeft> = allWindows(a, ref, 0).map { WindowLeft(it.window, it.limit, it.remaining.coerceAtLeast(0), it.reset) }

    /** The most tokens one request may come to on [a] now (the smallest of the token windows' room), or null when no token limit is known. Never below zero. */
    fun tokenRoom(a: Account, ref: ModelRef): Int? = room(a, ref, TokenBudget.ANSWER_TOKENS).tokens

    fun usage(a: Account, ref: ModelRef): Usage {
        val b = bucket(modelKey(a, ref)); prune(b); rollDay(b, dayOf(ref, a.provider))
        val pool = if (ProviderSpecs.of(a.provider).counting == Counting.PER_ACCOUNT) bucket(poolKey(a)).also { prune(it); rollDay(it, dayOf(ref, a.provider)) } else null
        val src = pool ?: b
        return Usage(b.events.size, b.events.sumOf { it.tokens }, src.dayReq, src.dayTok, leased(b.key, now()).first, limits(a, ref), poolLimits(a, ref))
    }

    // ---- leases

    /** Takes room for a call about to go out; give it back with [release] when the call ends, however it ends. */
    fun lease(a: Account, ref: ModelRef, tokens: Int): Lease {
        val l = Lease(nextLease++, keysFor(a, ref), tokens, now())
        leases[l.id] = l
        leases.values.removeAll { now() - it.at >= LEASE_MAX_MS }
        return l
    }

    fun release(l: Lease) { leases.remove(l.id) }

    // ---- what came back

    /**
     * Adds a call to [a]'s usage from its reply's [use]. Tokens served from the provider's cache are kept apart: a provider whose cache is free of its limits (Groq) does not have them
     * counted. A refused call is not counted (null [use]), except that it was a request when [asRequest].
     */
    fun record(a: Account, ref: ModelRef, use: TokenUse?, asRequest: Boolean = true) {
        val free = ProviderSpecs.of(a.provider).cachedFree
        val prompt = use?.prompt ?: 0
        val cached = use?.cached ?: 0
        val input = if (free) prompt - cached else prompt
        val tokens = input + (use?.completion ?: 0)
        val t = now()
        for (key in keysFor(a, ref)) {
            val b = bucket(key)
            rollDay(b, dayOf(ref, a.provider)); prune(b)
            if (asRequest) { b.events += Event(t, tokens, input); b.dayReq++; b.dayTok += tokens; save(b) }
        }
    }

    /** What the provider says is left, after a call: the truth for it, overriding the local count until it lifts (Groq: [RateHeaders]). Limits it states are learned (tighter only). */
    fun headers(a: Account, ref: ModelRef, rate: RateHeaders) {
        val t = now()
        val b = bucket(modelKey(a, ref))
        rollDay(b, dayOf(ref, a.provider))
        if (rate.remainingTokens != null) b.truth = Truth(t, rate.remainingTokens, t + (rate.resetTokensMs ?: MINUTE_MS))
        if (rate.limitRequests != null && rate.remainingRequests != null) { b.dayReq = (rate.limitRequests - rate.remainingRequests).coerceAtLeast(0); save(b) }
        learn(a, ref, listOfNotNull(rate.limitRequests?.let { LearnedLimit(Window.RPD, it) }, rate.limitTokens?.let { LearnedLimit(Window.TPM, it) }))
    }

    // ---- learned limits

    /** Lowers (or fills) the limits [found] for [a]: never raises. The counts of a window the provider says is full are set to its limit. */
    fun learn(a: Account, ref: ModelRef, found: List<LearnedLimit>) {
        if (found.isEmpty()) return
        val key = if (ProviderSpecs.of(a.provider).counting == Counting.PER_ACCOUNT) poolKey(a) else modelKey(a, ref)
        val b = bucket(key)
        val t = now()
        if (b.learnedAt != 0L && t - b.learnedAt > STALE_MS) b.learned = Limits() // seen long ago: look again instead of holding the old number
        var learned = b.learned
        for (f in found) if (f.limit > 0) learned = learned.tightenedBy(Limits().with(f.window, f.limit))
        b.learned = learned; b.learnedAt = t
        save(b)
    }

    /** What was learned for [a], for the settings screen and tests. */
    fun learned(a: Account, ref: ModelRef): Limits = bucket(if (ProviderSpecs.of(a.provider).counting == Counting.PER_ACCOUNT) poolKey(a) else modelKey(a, ref)).learned

    /** Forgets the minute and the day's count of [a] on [ref] (a key replaced, a test from scratch): limits stay. */
    fun clearUsage(a: Account, ref: ModelRef) { for (k in keysFor(a, ref)) bucket(k).let { it.events.clear(); it.dayReq = 0; it.dayTok = 0; it.truth = null; save(it) } }

    companion object {
        const val MINUTE_MS = 60_000L
        /** A call out for longer than this has surely ended (the longest timeout is two minutes): its lease stops counting. */
        const val LEASE_MAX_MS = 150_000L
        /** A learned limit older than this is replaced, not lowered, by the next one learned. */
        const val STALE_MS = 30 * 86_400_000L
    }
}
