package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import com.kbhatiya999.jarvis.core.memory.AllowanceRow
import com.kbhatiya999.jarvis.core.memory.FreeTierReports
import dev.freellm.Grade
import dev.freellm.Provider

/**
 * 20/6.2 Free tiers: one row per allowance (an account and a free model) with what is left now and today, when it rests until, its grade and the last refusal's words; a line on where another
 * account's key would help, and a line for keys that are one account and so share one allowance. It reads the usage ledger ([FreeTierReports]); nothing here calls a model.
 */
@Composable
fun FreeTiersScreen(vm: JarvisViewModel) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val clock = vm.jarvis.agent.clock
    val now = vm.jarvis.platform.nowMillis()
    val report = FreeTierReports.build(memory.freeTiers, settings, memory.callLog.calls.observe(), now) { clock.describe(it) }
    Page("Free tiers", onBack = { vm.closeScreen() }) {
        Block("Free tiers") {
            Hint("Each row is one free model on one account: what its allowance has left this minute and today, counted from what this phone sent and what the provider said. Another phone or app on the same key is not counted until the provider refuses.")
            if (report.rows.isEmpty()) Hint("No key is saved yet. Add one under Accounts and the free models it can use show here.")
            Hint("Free limits are the providers' to change. Whether several accounts at one provider suit its terms is yours to check.")
        }
        if (report.rows.isEmpty()) return@Page
        for (p in Provider.entries) {
            val rows = report.rows.filter { it.provider == p }
            if (rows.isEmpty()) continue
            Group(p.label) {
                rows.forEachIndexed { i, r ->
                    PrefRow(
                        r.model.label + if (rows.map { it.account }.distinct().size > 1) " · ${r.keys.joinToString(", ")}" else "",
                        subtitle(r), last = i == rows.lastIndex,
                    ) { Chip(if (r.restingUntil != null) "Resting" else "${r.roomPercent}% left", chipKind(r)) }
                }
            }
        }
        report.helpLine?.let { Block("Where another key would help") { Hint(it) } }
        if (report.sharedLines.isNotEmpty()) Block("Keys that share an allowance") { report.sharedLines.forEach { Hint(it) } }
    }
}

private fun chipKind(r: AllowanceRow) = when {
    r.restingUntil != null || r.roomPercent < 10 -> ChipKind.Bad
    r.roomPercent < 30 -> ChipKind.Warn
    else -> ChipKind.Ok
}

private fun subtitle(r: AllowanceRow): String = listOfNotNull(
    r.minute, r.day, r.restingUntil?.let { "resting until $it" },
    when (r.grade) { Grade.PASS -> "passed the eval"; Grade.WEAK -> "weak in the eval"; Grade.UNTESTED -> "not graded" },
    r.lastRefusal?.let { "last refusal: $it" },
).joinToString("\n")
