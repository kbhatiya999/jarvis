package com.kbhatiya999.jarvis.core.memory

/** 10/6.1: words the model read as a journal entry, waiting for the person's answer. */
data class JournalAsk(val text: String, val mood: List<String>, val source: String, val at: Long)

/** 10/6.2: what the person answers to "journal entry?". */
enum class JournalChoice { PRIVATE, NORMAL, NOT_A_JOURNAL }

/** 47/3.2 Active child next action listed under a Project in [ItemDetail]. */
data class ItemChildTask(
    val id: String,
    val title: String,
    val code: String?,
    val status: String?,
    val horizon: String?,
    val fit: String?,
    val dueMs: Long?,
    val dueKind: String?,
    val pendingSync: Boolean,
)

/** 47/3.2 Consolidated read-model for [com.kbhatiya999.jarvis.ItemDetailScreen]. */
data class ItemDetail(
    val id: String,
    val title: String,
    val kind: String,
    val code: String?,
    val altCodes: List<String>,
    val pendingSync: Boolean,
    val status: String?,
    val paused: Boolean,
    val archived: Boolean,
    val visibility: String,
    val homeId: String?,
    val homeTitle: String?,
    val servesId: String?,
    val paraAnchor: String?,
    val horizon: String?,
    val band: String?,
    val fit: String?,
    val dueMs: Long?,
    val dueKind: String?,
    val startsMs: Long?,
    val endsMs: Long?,
    val nudgeMs: Long?,
    val winStart: Long?,
    val winEnd: Long?,
    val prepLeadMin: Int? = null,
    val waitingOn: String?,
    val wakeAtMs: Long?,
    val heavy: Boolean,
    val outcome: String?,
    val openTasks: Int?,
    val doneTasks: Int?,
    val childTasks: List<ItemChildTask>,
    val hurdles: List<String>,
    val protocols: List<String>,
    val dependsOn: List<String>,
    val auditMark: String? = null,
    val auditReason: String? = null,
    val body: String? = null,
)
