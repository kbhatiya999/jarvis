package com.kbhatiya999.jarvis.domain

/**
 * T4: One turn recorded on the phone so "why did you do that?" has an answer.
 *
 * Kept strictly on the phone behind [TurnLog] — never sent to any provider or the database.
 * Pure `commonMain` domain type: no Cypher, JSON, or platform types.
 */
data class TurnEntry(
    val id: String,
    val atMs: Long,
    val words: String,
    val stage: String,
    val choice: String,
    val result: String,
    val correction: String? = null,
    val durationMs: Long? = null,
)

/**
 * T4: Hexagonal port for the phone-only, clearable turn log.
 *
 * Implementations must withhold secret-shaped text before storing, never send entries to any
 * provider or database, and allow clearing the stored log.
 */
interface TurnLog {
    fun append(entry: TurnEntry)

    fun recordCorrection(id: String, correction: String)

    fun all(): List<TurnEntry>

    fun clear()
}
