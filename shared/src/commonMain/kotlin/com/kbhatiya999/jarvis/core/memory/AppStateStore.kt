package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.KeyValueStore

/**
 * 120/1.1 (G2) Pure internal state and marks separated out of [MemorySettings].
 * Uses the exact same [KeyValueStore] (`jarvis_memory`) and storage keys so no phone data is lost
 * (including the Payment-pause snapshot and all already-reminded / delivered marks).
 */
class AppStateStore(
    private val store: KeyValueStore,
    private val bump: () -> Unit,
) {
    // ---- Gemini test & skill verification state
    var geminiTestToken: String?
        get() = store.get("gemini_test_token")
        set(v) { store.set("gemini_test_token", v); bump() }

    var geminiTestAt: Long
        get() = store.get("gemini_test_at")?.toLongOrNull() ?: 0L
        set(v) { store.set("gemini_test_at", v.toString()) }

    var skillPendingVerify: Boolean
        get() = store.get("skill_pending_verify") == "true"
        set(v) { store.set("skill_pending_verify", if (v) "true" else null); bump() }

    // ---- Backup & conversion state
    var snapshotAttested: Boolean
        get() = store.get("snapshot_attested") == "true"
        set(v) { store.set("snapshot_attested", v.toString()); bump() }

    var backupNodes: Long
        get() = store.get("backup_nodes")?.toLongOrNull() ?: 0L
        private set(v) { store.set("backup_nodes", v.toString()) }

    var backupRelationships: Long
        get() = store.get("backup_rels")?.toLongOrNull() ?: 0L
        private set(v) { store.set("backup_rels", v.toString()) }

    var backupComplete: Boolean
        get() = store.get("backup_complete") == "true"
        private set(v) { store.set("backup_complete", v.toString()) }

    var backupFile: String?
        get() = store.get("backup_file")
        private set(v) { store.set("backup_file", v) }

    fun recordBackup(nodes: Long, relationships: Long, complete: Boolean, file: String?) {
        backupNodes = nodes; backupRelationships = relationships; backupComplete = complete; backupFile = file
        bump()
    }

    var convertDone: Boolean
        get() = store.get("convert_done") == "true"
        set(v) { store.set("convert_done", v.toString()); bump() }

    var convertStage: String?
        get() = store.get("convert_stage")
        set(v) { store.set("convert_stage", v); bump() }

    // ---- Talk, handover & quota marks
    var talksWrittenUntil: Long
        get() = store.get("talks_written_until")?.toLongOrNull() ?: 0L
        set(v) { store.set("talks_written_until", v.toString()); bump() }

    var basicsRequestedAt: Long
        get() = store.get("basics_requested_at")?.toLongOrNull() ?: 0L
        set(v) { store.set("basics_requested_at", v.toString()); bump() }

    var handOffStartedAt: Long
        get() = store.get("hand_off_started_at")?.toLongOrNull() ?: 0L
        set(v) { store.set("hand_off_started_at", v.toString()) }

    var geminiQuotaUntil: Long
        get() = store.get("gemini_quota_until")?.toLongOrNull() ?: 0L
        set(v) { store.set("gemini_quota_until", v.toString()) }

    var vocabularyRefusedBy: String
        get() = store.get("vocabulary_refused_by").orEmpty()
        set(v) { store.set("vocabulary_refused_by", v.ifEmpty { null }); bump() }

    var lastSplitNotice: String?
        get() = store.get("last_split_notice")?.takeIf { it.isNotEmpty() }
        set(v) { store.set("last_split_notice", v?.takeIf { it.isNotEmpty() }); bump() }

    var lastQueueVoiceNudgeMs: Long
        get() = store.get("last_queue_voice_nudge_ms")?.toLongOrNull() ?: 0L
        set(v) { store.set("last_queue_voice_nudge_ms", if (v <= 0L) null else v.toString()); bump() }

    var lastHeartbeatMs: Long
        get() = store.get("last_heartbeat_ms")?.toLongOrNull() ?: 0L
        set(v) { store.set("last_heartbeat_ms", v.toString()) }

    // ---- Already-reminded / delivered marks (must survive upgrades)
    var neglectStart: Long
        get() = store.get("neglect_start")?.toLongOrNull() ?: 0L
        set(v) { store.set("neglect_start", v.toString()); bump() }

    var neglectSent: String
        get() = store.get("neglect_sent").orEmpty()
        set(v) { store.set("neglect_sent", v); bump() }

    var neglectSentAt: Long
        get() = store.get("neglect_sent_at")?.toLongOrNull() ?: 0L
        set(v) { store.set("neglect_sent_at", v.toString()); bump() }

    var morningDay: String
        get() = store.get("morning_day").orEmpty()
        set(v) { store.set("morning_day", v); bump() }

    var morningPendingUntil: Long
        get() = store.get("morning_pending_until")?.toLongOrNull() ?: 0L
        set(v) { store.set("morning_pending_until", if (v > 0L) v.toString() else null); bump() }

    var waitingRaised: Set<String>
        get() = store.get("waiting_raised").orEmpty().split('\n').filter { it.isNotEmpty() }.toSet()
        set(v) { store.set("waiting_raised", v.joinToString("\n").ifEmpty { null }); bump() }

    var bandEndKey: String
        get() = store.get("band_end_key").orEmpty()
        set(v) { store.set("band_end_key", v.ifEmpty { null }); bump() }

    var dailyNoticeDay: String
        get() = store.get("daily_notice_day").orEmpty()
        set(v) { store.set("daily_notice_day", v); bump() }

    // ---- Payment-pause snapshot (must survive upgrades)
    var paymentUntilMs: Long
        get() = store.get("payment_until")?.toLongOrNull() ?: 0L
        set(v) { store.set("payment_until", v.takeIf { it > 0 }?.toString()); bump() }

    var paymentSavedListen: String
        get() = store.get("payment_saved_listen")?.takeIf { it == "active" || it == "hyper" } ?: "off"
        set(v) { store.set("payment_saved_listen", v.takeIf { it == "active" || it == "hyper" }); bump() }

    var paymentOverPending: Boolean
        get() = store.get("payment_over_pending") == "true"
        set(v) { store.set("payment_over_pending", if (v) "true" else null); bump() }
}

/**
 * 120/1.1 (G2) Pure internal state separated out of [com.kbhatiya999.jarvis.core.ActiveMode].
 * Uses the exact same `jarvis_active` store and keys so no phone data is lost.
 */
class ActiveStateStore(private val store: KeyValueStore) {
    var lastPromptAt: Long
        get() = store.get("last_prompt_at")?.toLongOrNull() ?: 0L
        set(v) { store.set("last_prompt_at", v.toString()) }
}
