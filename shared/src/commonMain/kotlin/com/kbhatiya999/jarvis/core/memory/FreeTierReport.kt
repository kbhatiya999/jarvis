package com.kbhatiya999.jarvis.core.memory

import dev.freellm.Account
import dev.freellm.Grade
import dev.freellm.PingKind
import dev.freellm.Provider
import dev.freellm.TierModel

/** 20/6.2: one allowance (an account and a model) as the "Free tiers" screen shows it. */
data class AllowanceRow(
    val provider: Provider,
    val model: TierModel,
    /** The labels of the keys of this account: more than one means they share this allowance. */
    val keys: List<String>,
    val account: Account,
    val roomPercent: Int,
    /** "6,400 of 8,000 tokens a minute left", or "no limit known". */
    val minute: String,
    /** "980 of 1,000 requests a day left", or null when no daily limit is known. */
    val day: String?,
    val restingUntil: String?,
    val grade: Grade,
    val lastRefusal: String?,
)

/** What the screen says: the rows, the line on where another key would help, and a line per group of keys that share an account. */
data class FreeTierReport(val rows: List<AllowanceRow>, val helpLine: String?, val sharedLines: List<String>)

/** 20/6.2 + 25/6.5: builds the report from what the library reports ([dev.freellm.FreeLlm.status]: usage, limits, rests, keys) and the call log (for the last refusal's words, which survive a restart). */
object FreeTierReports {
    fun build(kit: FreeTierKit, settings: MemorySettings, calls: List<CallRecord>, now: Long, describe: (Long) -> String): FreeTierReport {
        val status = kit.llm.status()
        val rows = status.allowances.map { a ->
            val minute = a.left.filter { !it.window.daily }
            val day = a.left.filter { it.window.daily }
            AllowanceRow(
                a.provider, a.model, a.keys, a.account, a.roomPercent,
                minute.joinToString(" · ") { "${num(it.remaining)} of ${num(it.limit)} ${it.window.label} left" }.ifEmpty { "no limit known yet (learned from the provider's refusals)" },
                day.joinToString(" · ") { "${num(it.remaining)} of ${num(it.limit)} ${it.window.label} left" }.ifEmpty { null },
                a.restingUntil?.let { describe(it) },
                a.grade,
                calls.lastOrNull { !it.ok && it.model == a.model.ref && it.error != null }?.error?.take(160) ?: a.lastRefusal?.take(160),
            )
        }
        // the allowance that ran out most this week, where another account's key would add room
        val week = now - 7 * 86_400_000L
        val worst = rows.map { it.model.ref }.distinct()
            .map { ref -> ref to settings.modelStats(ref).outcomes.count { it.kind == PingKind.QUOTA && it.at >= week } }
            .filter { it.second >= 2 }.maxByOrNull { it.second }
        val help = worst?.let { (ref, n) ->
            "${ref.provider.label} ${ref.id} ran out $n times this week. A key from another ${ref.provider.label} account (not another key of the same account) would add room for it."
        }
        return FreeTierReport(rows, help, status.sharedAccounts)
    }

    private fun num(n: Int): String = n.toString().reversed().chunked(3).joinToString(",").reversed()
}
