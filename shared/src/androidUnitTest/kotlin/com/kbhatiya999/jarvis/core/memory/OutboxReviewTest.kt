package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.FakePlatform
import com.kbhatiya999.jarvis.core.Jarvis
import com.kbhatiya999.jarvis.core.Talk
import com.kbhatiya999.jarvis.core.agent.UtcClock
import com.kbhatiya999.jarvis.core.memory.local.Catalogue
import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import com.kbhatiya999.jarvis.core.memory.local.ChangeKind
import com.kbhatiya999.jarvis.core.memory.local.ChangeStatus
import com.kbhatiya999.jarvis.core.memory.local.ChangeTarget
import com.kbhatiya999.jarvis.core.memory.local.Intention
import com.kbhatiya999.jarvis.core.memory.local.Overlay
import com.kbhatiya999.jarvis.core.memory.local.PhoneChange
import com.kbhatiya999.jarvis.core.memory.local.PhoneChangeLog
import com.kbhatiya999.jarvis.core.memory.local.PhoneSyncInfo
import com.kbhatiya999.jarvis.core.memory.local.Transport
import com.kbhatiya999.jarvis.core.memory.local.WorkingSet
import com.kbhatiya999.jarvis.core.memory.local.WriteQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 140/1.1 O3 outbox review tests (written without running gradle in this environment). */
class OutboxReviewTest {
    private val t0 = 1_800_000_000_000L // UTC baseline
    private val day = 86_400_000L
    private val clock = UtcClock { t0 }
    private val fullHandshake = Contract.Handshake(
        Contract.EXPECTED_SKILL_VERSION,
        Contract.SCHEMA_VERSION,
        Contract.FEATURES.toSet(),
        t0,
    )

    private fun row(vararg p: Pair<String, Any?>) = JsonObject(p.associate { (k, v) -> k to json(v) })

    private fun task(
        id: String,
        title: String,
        status: String = "active",
        dueMs: Long? = null,
        dueKind: String? = null,
        updatedMs: Long = t0 - 10_000L,
    ) = CatalogueEntry(
        id = id,
        kinds = listOf("Task"),
        title = title,
        home = "Work",
        status = status,
        dueMs = dueMs,
        dueKind = dueKind,
        updatedMs = updatedMs,
    )

    private fun project(id: String, title: String, updatedMs: Long = t0 - 10_000L) = CatalogueEntry(
        id = id,
        kinds = listOf("Project"),
        title = title,
        home = null,
        status = "active",
        updatedMs = updatedMs,
    )

    private fun routine(id: String, title: String, updatedMs: Long = t0 - 10_000L) = CatalogueEntry(
        id = id,
        kinds = listOf("Routine"),
        title = title,
        home = "Health",
        status = "active",
        updatedMs = updatedMs,
    )

    private fun baseWs(
        intentions: List<Intention> = listOf(
            Intention("t1", "Submit report", t0 + 3_600_000L, "remind", "send it", "m1", "normal", "gemini:26", t0 - 5_000L),
        ),
        sync: PhoneSyncInfo? = PhoneSyncInfo(1L, emptyList(), emptyMap(), capturesWaiting = 0, unsettledChanges = 0),
        handshake: Contract.Handshake? = fullHandshake,
    ) = WorkingSet(
        readAt = t0,
        connection = "api:test",
        tz = "UTC",
        ready = true,
        profile = emptyMap(),
        intentions = intentions,
        sections = JsonObject(
            mapOf(
                "deadlines" to JsonArray(
                    listOf(row("id" to "t1", "title" to "Submit report", "due_ms" to t0 + 7_200_000L, "hard" to true, "upd_ms" to t0 - 10_000L, "vis" to "normal")),
                ),
            ),
        ),
        unsortedRaw = 0,
        unsortedInbox = 0,
        oldestUnsortedMs = null,
        geminiBy = null,
        sync = sync,
        handshake = handshake,
    )

    private fun talk(
        said: String,
        proposals: List<Proposals.Proposal>,
        where: String = "voice",
        forGemini: List<TalkHandOff.Ask> = emptyList(),
    ): Talk = Talk(t0 - 20_000L).also { t ->
        t.where = where
        t.endTurn(t0 - 15_000L, said, "Okay.")
        t.proposals = proposals
        t.forGemini = forGemini
    }

    private fun proposal(
        action: Proposals.Action,
        what: String,
        target: String? = null,
        whenText: String? = null,
        quote: String? = null,
    ) = Proposals.Proposal(action, what, target, null, whenText, quote, sure = true, why = null)

    @Test fun heldCaptureIsWrittenWithReviewStatusAndSkipsChangesReady() = runBlocking {
        val platform = FakePlatform(now = t0)
        val graph = FakeGraph { s, _, w -> if (w) qr(listOf("id"), listOf("cap-1")) else qr(emptyList()) }
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.settings.inboxWall = true
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"; it.settings.neo4jUser = "neo4j"; it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
            it.settings.clearChangesReady()
        }
        val cat = listOf(task("t1", "Submit report", dueMs = t0 + 7_200_000L, dueKind = "hard"))
        m.catalogue.value = Catalogue.Saved(cat, t0, m.connectionKey())
        m.setBase(baseWs())

        val t = talk(
            said = "I finished submit report",
            proposals = listOf(proposal(Proposals.Action.COMPLETE, "Submit report", target = "t1: Submit report", quote = "finished submit report")),
        ).also { it.captureId = "cap-1" }

        val plan = assertNotNull(
            m.outboxReviewUseCase.planHold("cap-1", t, t0, isTypedThread = false),
        )
        assertEquals(listOf("talk:cap-1:0"), plan.map { it.id })
        assertEquals(ChangeStatus.PROPOSED, plan.single().status)
        assertEquals(ChangeKind.DONE, plan.single().kind)

        m.outboxReviewUseCase.commitHeld(plan)
        assertEquals(CaptureWriter.Added.WRITTEN, m.captures.add(Inbox.of(t, t0)!!, Inbox.REVIEW))

        val captureCall = graph.calls.single { it.first == Inbox.STATEMENT }
        assertEquals(Inbox.REVIEW, (captureCall.second["status"] as JsonPrimitive).contentOrNull)
        assertTrue(m.settings.changesReady().isEmpty(), "held talk must skip changesReady")
        assertEquals(ChangeStatus.PROPOSED, m.changes.get("talk:cap-1:0")?.status)
    }

    @Test fun unmappableOrIneligibleTalkGoesToGeminiUnchanged() {
        val cat = listOf(
            task("t1", "Submit report", dueMs = t0 + 7_200_000L, dueKind = "hard"),
            project("p1", "Launch app"),
            routine("r1", "Gym"),
        )
        val intentions = listOf(Intention("t1", "Submit report", t0 + 3_600_000L, "remind", "send it", "m1", "normal", "gemini:26", t0 - 5_000L))

        // 1. edit is unmapped
        val editTalk = talk("change submit report title", listOf(proposal(Proposals.Action.EDIT, "rename report", "t1: Submit report", quote = "change submit report title")))
        assertNull(OutboxReview.planHold("c-edit", editTalk, t0, false, cat, intentions, fullHandshake, emptyList(), clock))

        // 2. drop on a Project (not a Task) is unmapped
        val dropProject = talk("drop launch app", listOf(proposal(Proposals.Action.DROP, "Launch app", "p1: Launch app", quote = "drop launch app")))
        assertNull(OutboxReview.planHold("c-proj", dropProject, t0, false, cat, intentions, fullHandshake, emptyList(), clock))

        // 3. reschedule on a Routine (no planned step, not dated task/appointment) is unmapped
        val reschedRoutine = talk("move gym tomorrow", listOf(proposal(Proposals.Action.RESCHEDULE, "Gym", "r1: Gym", whenText = "tomorrow", quote = "move gym tomorrow")))
        assertNull(OutboxReview.planHold("c-rout", reschedRoutine, t0, false, cat, intentions, fullHandshake, emptyList(), clock))

        // 4. forGemini non-empty is not held
        val askTalk = talk(
            "I finished submit report",
            listOf(proposal(Proposals.Action.COMPLETE, "Submit report", "t1: Submit report", quote = "finished submit report")),
            forGemini = listOf(TalkHandOff.Ask("why is this stuck?", "user asked")),
        )
        assertNull(OutboxReview.planHold("c-ask", askTalk, t0, false, cat, intentions, fullHandshake, emptyList(), clock))

        // 5. typed thread is not held
        val typedTalk = talk(
            "I finished submit report",
            listOf(proposal(Proposals.Action.COMPLETE, "Submit report", "t1: Submit report", quote = "finished submit report")),
            where = OutboxReview.TYPED_WHERE,
        )
        assertNull(OutboxReview.planHold("c-typed", typedTalk, t0, true, cat, intentions, fullHandshake, emptyList(), clock))

        // 6. T23 (145/2.1-2.3): a different direct change during the talk still holds the proposal; the exact same change is dropped.
        val doneTalk = talk("I finished submit report", listOf(proposal(Proposals.Action.COMPLETE, "Submit report", "t1: Submit report", quote = "finished submit report")))
        val duringTalk = PhoneChange("pc-1", t0 - 10_000L, ChangeKind.ACK_STEP, ChangeTarget("t1", "Task", "Submit report"), emptyMap(), "ack", "today")
        val heldWithOther = assertNotNull(OutboxReview.planHold("c-busy", doneTalk, t0, false, cat, intentions, fullHandshake, listOf(duringTalk), clock))
        assertEquals(listOf(ChangeKind.DONE), heldWithOther.map { it.kind })
        val exactSame = heldWithOther.single().copy(id = "pc-same", at = t0 - 10_000L, status = ChangeStatus.UNSENT)
        assertNull(OutboxReview.planHold("c-busy", doneTalk, t0, false, cat, intentions, fullHandshake, listOf(exactSame), clock))

        // 7. missing handshake feature prevents reorg mapping
        val noReorgHandshake = Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, Contract.SCHEMA_VERSION, emptySet(), t0)
        val dropTask = talk("drop submit report", listOf(proposal(Proposals.Action.DROP, "Submit report", "t1: Submit report", quote = "drop submit report")))
        assertNull(OutboxReview.planHold("c-nofeat", dropTask, t0, false, cat, intentions, noReorgHandshake, emptyList(), clock))
    }

    @Test fun backlogCleanupAndPruneKeepProposedAndCountAgesFromApprovedAt() {
        val platform = FakePlatform(now = t0 + 30 * day)
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, FakeGraph(), FakeChat()).also {
            it.settings.inboxWall = true
            it.setBase(baseWs(sync = PhoneSyncInfo(2L, emptyList(), emptyMap(), capturesWaiting = 0, unsettledChanges = 0)))
        }
        val oldProposed = PhoneChange(
            "talk:c1:0", t0, ChangeKind.DONE, ChangeTarget("t1", "Task", "Submit report"),
            mapOf(PhoneChange.OUTCOME to "done", PhoneChange.QUOTE to "finished submit report"),
            "done", "talk", capture = "c1", status = ChangeStatus.PROPOSED,
        )
        m.changes.add(oldProposed)
        m.changes.prune(t0 + 30 * day)
        assertNotNull(m.changes.get("talk:c1:0"), "PROPOSED entries must never be pruned by age")

        m.clearSyncedQueue()
        assertEquals(ChangeStatus.PROPOSED, m.changes.get("talk:c1:0")?.status, "clearSyncedQueue must skip PROPOSED entries")

        // Stale age counts from approved_at, not talk time `at`.
        val approvedRecently = oldProposed.copy(
            id = "talk:c2:0",
            status = ChangeStatus.SENT,
            values = oldProposed.values + (PhoneChange.APPROVED_AT to (t0 + 29 * day).toString()),
        )
        assertFalse(approvedRecently.stale(t0 + 30 * day), "approved 1 day ago is not stale even though talk was 30 days ago")
        assertTrue(approvedRecently.stale(t0 + 33 * day), "approved 4 days ago is stale")
    }

    @Test fun pendingDoneOrDropLeavesAlarmAndDeadlineUntouchedWhileAdditiveApplies() {
        val base = baseWs()
        val cat = listOf(task("t1", "Submit report", dueMs = t0 + 7_200_000L, dueKind = "hard"), project("p1", "Launch app"))
        val pDone = PhoneChange("talk:c1:0", t0, ChangeKind.DONE, ChangeTarget("t1", "Task", "Submit report"), mapOf(PhoneChange.OUTCOME to "done"), "done", "talk", capture = "c1", status = ChangeStatus.PROPOSED)
        val pDrop = PhoneChange("talk:c1:1", t0, ChangeKind.REORG, ChangeTarget("t1", "Task", "Submit report"), mapOf(PhoneChange.OP to "drop"), "drop", "talk", capture = "c1", status = ChangeStatus.PROPOSED)
        val pRemindExisting = PhoneChange("talk:c1:2", t0, ChangeKind.REMIND, ChangeTarget("t1", "Task", "Submit report"), mapOf(PhoneChange.TEXT to "ping", PhoneChange.AT to (t0 + 5_000_000L).toString()), "ping", "talk", capture = "c1", status = ChangeStatus.PROPOSED)
        val pRemindNew = PhoneChange("talk:c1:3", t0, ChangeKind.REMIND, ChangeTarget(null, "reminder", "Buy milk"), mapOf(PhoneChange.TEXT to "Buy milk", PhoneChange.AT to (t0 + 6_000_000L).toString()), "Buy milk", "talk", capture = "c1", status = ChangeStatus.PROPOSED)
        val pAddTask = PhoneChange("talk:c1:4", t0, ChangeKind.REORG, ChangeTarget("p1", "Project", "Launch app"), mapOf(PhoneChange.OP to "add_task", PhoneChange.TEXT to "Draft copy", PhoneChange.TO to "Draft copy"), "Draft copy", "talk", capture = "c1", status = ChangeStatus.PROPOSED)

        val res = Overlay.apply(base, listOf(pDone, pDrop, pRemindExisting, pRemindNew, pAddTask), t0, cat)
        assertEquals(1, res.view.deadlines.count { it.id == "t1" }, "pending DONE/DROP leaves deadline untouched")
        assertEquals(t0 + 3_600_000L, res.view.intentions.single { it.aboutId == "t1" }.dueMs, "pending DONE/DROP/REMIND(existing) leaves existing alarm untouched")
        assertTrue("t1" in res.view.changedOnPhone)
        assertTrue("t1" in res.view.proposedOnPhone)
        assertTrue(res.view.intentions.any { it.aboutId == "${ChangeTarget.PHONE_PREFIX}${pRemindNew.id}" }, "additive new REMIND applies")
        assertTrue(res.view.deadlines.any { it.id == ChangeTarget.taskIdFor(pAddTask.id) }, "additive add_task applies with task:<changeId>")

        val projected = Overlay.projectCatalogue(cat, listOf(pDone, pDrop, pRemindExisting, pRemindNew, pAddTask), t0)
        assertEquals("active", projected.first { it.id == "t1" }.status, "projectCatalogue leaves non-additive PROPOSED target active")
        assertTrue(projected.any { it.id == "${ChangeTarget.PHONE_PREFIX}${pRemindNew.id}" })
        assertTrue(projected.any { it.id == ChangeTarget.taskIdFor(pAddTask.id) })
    }

    @Test fun approvingTwiceSendsOnceAndCleanCopyReleasesCaptureBeforeDeleting() = runBlocking {
        val platform = FakePlatform(now = t0)
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("ok")) else qr(emptyList()) }
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.settings.inboxWall = true
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"; it.settings.neo4jUser = "neo4j"; it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
        }
        val cat = listOf(task("t1", "Submit report", dueMs = t0 + 7_200_000L, dueKind = "hard", updatedMs = t0 - 10_000L))
        m.catalogue.value = Catalogue.Saved(cat, t0, m.connectionKey())
        m.setBase(baseWs())

        val proposed = PhoneChange(
            "talk:c1:0", t0 - 5_000L, ChangeKind.DONE, ChangeTarget("t1", "Task", "Submit report"),
            mapOf(
                PhoneChange.OUTCOME to "done",
                PhoneChange.QUOTE to "finished submit report",
                PhoneChange.OLD_VALUE to "active",
                PhoneChange.BASE_UPDATED to (t0 - 10_000L).toString(),
                PhoneChange.BASE_STATUS to "active",
            ),
            "Submit report", "talk", capture = "c1", status = ChangeStatus.PROPOSED,
        )
        m.changes.add(proposed)

        assertNull(m.approveReviewChange("talk:c1:0"))
        assertNull(m.approveReviewChange("talk:c1:0")) // second approve is a no-op
        val approved = m.changes.get("talk:c1:0")!!
        assertEquals(ChangeStatus.UNSENT, approved.status)
        assertEquals(t0 - 5_000L, approved.at, "at keeps the talk time")
        assertNotNull(approved.long(PhoneChange.APPROVED_AT))
        assertEquals(1, m.changes.all().count { it.id == "talk:c1:0" })
        val statusUpdates = graph.calls.filter { it.first == Inbox.SET_STATUS_STATEMENT }
        assertEquals(1, statusUpdates.size, "Capture transitions to filed once")
        assertEquals(Inbox.FILED, (statusUpdates.single().second["status"] as JsonPrimitive).contentOrNull)

        // cleanPhoneCopy releases unapproved held talk as 'new' before deleting proposals.
        val unapproved = proposed.copy(id = "talk:c2:0", capture = "c2")
        m.changes.add(unapproved)
        val beforeCalls = graph.calls.size
        m.cleanPhoneCopy()
        val after = graph.calls.drop(beforeCalls)
        val released = after.firstOrNull { it.first == Inbox.SET_STATUS_STATEMENT && (it.second["id"] as JsonPrimitive).contentOrNull == "c2" }
        assertNotNull(released, "cleanPhoneCopy must release held Capture c2 as 'new'")
        assertEquals(Inbox.NEW, (released.second["status"] as JsonPrimitive).contentOrNull)
        assertNull(m.changes.get("talk:c2:0"))

        // withdrawChange on PROPOSED rejects locally and never writes WITHDRAW.
        val toWithdraw = proposed.copy(id = "talk:c3:0", capture = "c3")
        m.changes.add(toWithdraw)
        val beforeWithdraw = graph.calls.size
        m.withdrawChange("talk:c3:0")
        assertNull(m.changes.get("talk:c3:0"))
        assertTrue(m.changes.all().none { it.kind == ChangeKind.WITHDRAW }, "withdrawing a PROPOSED entry must never emit WITHDRAW")
        val discarded = graph.calls.drop(beforeWithdraw).firstOrNull { it.first == Inbox.SET_STATUS_STATEMENT && (it.second["id"] as JsonPrimitive).contentOrNull == "c3" }
        assertNotNull(discarded)
        assertEquals(Inbox.DISCARDED, (discarded.second["status"] as JsonPrimitive).contentOrNull)
    }

    @Test fun queueViewShowsReviewGroupAndHidesGiveToGeminiAfterFirstApproval() {
        val p0 = PhoneChange(
            "talk:c1:0", t0 - 2_000L, ChangeKind.DONE, ChangeTarget("t1", "Task", "Submit report"),
            mapOf(PhoneChange.OUTCOME to "done", PhoneChange.OLD_VALUE to "active", PhoneChange.QUOTE to "finished submit report"),
            "Submit report", "talk", capture = "c1", status = ChangeStatus.PROPOSED,
        )
        val vBefore = QueueView.of(emptyList(), listOf(p0), emptyList(), nowMs = t0)
        assertEquals(1, vBefore.reviewCount)
        assertEquals(0, vBefore.count)
        assertTrue(vBefore.reviewTalks.single().canGiveToGemini)
        assertEquals("active", vBefore.reviewTalks.single().entries.single().oldValue)
        assertEquals("done", vBefore.reviewTalks.single().entries.single().newValue)
        assertEquals("finished submit report", vBefore.reviewTalks.single().entries.single().quote)
        assertEquals("For your review: 1", vBefore.title())

        val approvedSibling = p0.copy(
            id = "talk:c1:1",
            status = ChangeStatus.UNSENT,
            values = p0.values + (PhoneChange.APPROVED_AT to t0.toString()),
        )
        val vAfter = QueueView.of(emptyList(), listOf(p0, approvedSibling), emptyList(), nowMs = t0)
        assertFalse(vAfter.reviewTalks.single().canGiveToGemini, "Give to Gemini hides after first approval")
    }

    @Test fun firstApprovalMovesCaptureToFiledKeepsSettledSiblingAndCleanCopyFilesPartialTalk() = runBlocking {
        val platform = FakePlatform(now = t0)
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("ok")) else qr(emptyList()) }
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.settings.inboxWall = true
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"
            it.settings.neo4jUser = "neo4j"
            it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
        }
        val cat = listOf(
            task("t1", "Submit report", updatedMs = t0 - 10_000L),
            task("t2", "Send invoice", updatedMs = t0 - 10_000L),
        )
        m.catalogue.value = Catalogue.Saved(cat, t0, m.connectionKey())
        m.setBase(baseWs())

        val p0 = PhoneChange(
            "talk:c-multi:0", t0 - 5_000L, ChangeKind.DONE, ChangeTarget("t1", "Task", "Submit report"),
            mapOf(PhoneChange.OUTCOME to "done", PhoneChange.BASE_UPDATED to (t0 - 10_000L).toString(), PhoneChange.BASE_STATUS to "active"),
            "Submit report", "talk", capture = "c-multi", status = ChangeStatus.PROPOSED,
        )
        val p1 = p0.copy(id = "talk:c-multi:1", target = ChangeTarget("t2", "Task", "Send invoice"), why = "Send invoice")
        m.changes.add(p0)
        m.changes.add(p1)

        // First approval immediately writes FILED even though p1 is still PROPOSED.
        assertNull(m.approveReviewChange("talk:c-multi:0"))
        val afterFirst = graph.calls.filter { it.first == Inbox.SET_STATUS_STATEMENT }
        assertEquals(1, afterFirst.size)
        assertEquals(Inbox.FILED, (afterFirst.single().second["status"] as JsonPrimitive).contentOrNull)

        // Settle p0 and bury it past PhoneChangeLog.HISTORY (50): prune must keep it while p1 is PROPOSED.
        m.changes.markSent(listOf("talk:c-multi:0"))
        m.changes.settle("talk:c-multi:0", ChangeStatus.APPLIED, null)
        for (i in 0 until PhoneChangeLog.HISTORY + 5) {
            m.changes.add(
                PhoneChange(
                    "hist-$i", t0 + 1_000L + i, ChangeKind.DONE, ChangeTarget("t1", "Task", "Other $i"),
                    status = ChangeStatus.APPLIED,
                ),
            )
        }
        m.changes.prune(t0 + 10_000L)
        assertNotNull(m.changes.get("talk:c-multi:0"), "settled sibling must not be pruned while PROPOSED sibling remains")
        assertFalse(m.giveReviewTalkToGemini("c-multi"), "Give to Gemini must stay refused after approval + prune")

        // Second approval skips redundant status write.
        assertNull(m.approveReviewChange("talk:c-multi:1"))
        assertEquals(1, graph.calls.count { it.first == Inbox.SET_STATUS_STATEMENT })

        // cleanPhoneCopy on a partially approved held talk moves it to FILED (never NEW, never left in review).
        val part0 = p0.copy(id = "talk:c-part:0", capture = "c-part", status = ChangeStatus.UNSENT, values = p0.values + (PhoneChange.APPROVED_AT to t0.toString()))
        val part1 = p1.copy(id = "talk:c-part:1", capture = "c-part", status = ChangeStatus.PROPOSED)
        m.changes.add(part0)
        m.changes.add(part1)
        val beforeClean = graph.calls.size
        m.cleanPhoneCopy()
        val partStatus = graph.calls.drop(beforeClean).firstOrNull {
            it.first == Inbox.SET_STATUS_STATEMENT && (it.second["id"] as JsonPrimitive).contentOrNull == "c-part"
        }
        assertNotNull(partStatus, "cleanPhoneCopy must transition partially approved held talk out of review")
        assertEquals(Inbox.FILED, (partStatus.second["status"] as JsonPrimitive).contentOrNull)
        assertTrue("c.status = 'review' OR c.status = \$status" in Inbox.SET_STATUS_STATEMENT)
    }

    @Test fun captureTalkCommitsProposedEntriesBeforeWritingReviewCapture() = runBlocking {
        val platform = FakePlatform(now = t0)
        lateinit var m: Memory
        var proposedPresentDuringCaptureWrite = false
        val graph = FakeGraph { stmt, params, w ->
            if (stmt == Inbox.STATEMENT && (params["status"] as? JsonPrimitive)?.contentOrNull == Inbox.REVIEW) {
                proposedPresentDuringCaptureWrite = m.changes.get("talk:cap-order:0")?.status == ChangeStatus.PROPOSED
            }
            if (w) qr(listOf("id"), listOf("cap-order")) else qr(emptyList())
        }
        val jarvis = Jarvis.fresh(platform)
        m = Memory(jarvis, graph, FakeChat()).also {
            it.settings.inboxWall = true
            it.settings.connectionMode = ConnectionMode.PASSWORD
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"
            it.settings.neo4jUser = "neo4j"
            it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
            it.scope = CoroutineScope(Dispatchers.Unconfined)
        }
        val cat = listOf(task("t1", "Submit report", dueMs = t0 + 7_200_000L, dueKind = "hard"))
        m.catalogue.value = Catalogue.Saved(cat, t0, m.connectionKey())
        m.setBase(baseWs())

        val t = talk(
            said = "I finished submit report",
            proposals = listOf(proposal(Proposals.Action.COMPLETE, "Submit report", target = "t1: Submit report", quote = "finished submit report")),
        ).also { it.captureId = "cap-order" }

        assertTrue(m.captureTalk(t))
        assertTrue(proposedPresentDuringCaptureWrite, "PROPOSED entries must be committed before Capture is written as 'review'")
    }

    @Test fun planHoldRefusesTalkWithCaptureTransportChange() {
        val cat = listOf(task("t1", "Submit report", dueMs = t0 + 7_200_000L, dueKind = "hard"))
        val t = talk(
            said = "I finished submit report",
            proposals = listOf(proposal(Proposals.Action.COMPLETE, "Submit report", "t1: Submit report", quote = "finished submit report")),
        ).also { it.captureId = "cap-journal" }
        val journalEntry = PhoneChange(
            "capture:cap-journal", t0 - 1_000L, ChangeKind.JOURNAL, ChangeTarget(null, "journal", "Journal"),
            mapOf(PhoneChange.TEXT to "my journal"), "", "journal", capture = "cap-journal", transport = Transport.CAPTURE,
        )
        assertNull(OutboxReview.planHold("cap-journal", t, t0, false, cat, emptyList(), fullHandshake, listOf(journalEntry), clock))
    }

    @Test fun approveRechecksHandshakeSupportAndAddTaskProjectAndUnchangedChecks() = runBlocking {
        val platform = FakePlatform(now = t0)
        val graph = FakeGraph { _, _, w -> if (w) qr(listOf("id"), listOf("ok")) else qr(emptyList()) }
        val jarvis = Jarvis.fresh(platform)
        val m = Memory(jarvis, graph, FakeChat()).also {
            it.settings.inboxWall = true
            it.settings.neo4jUrl = "neo4j+s://test.databases.neo4j.io"
            it.settings.neo4jUser = "neo4j"
            it.settings.neo4jPassword = "pw"
            it.settings.graphReady = true
        }
        val addTaskProposal = PhoneChange(
            "talk:c-add:0", t0 - 5_000L, ChangeKind.REORG, ChangeTarget("p1", "Project", "Launch app"),
            mapOf(
                PhoneChange.OP to "add_task",
                PhoneChange.TEXT to "Write notes",
                PhoneChange.TO to "Write notes",
                PhoneChange.BASE_UPDATED to (t0 - 10_000L).toString(),
                PhoneChange.BASE_STATUS to "active",
            ),
            "Write notes", "talk", capture = "c-add", status = ChangeStatus.PROPOSED,
        )
        m.changes.add(addTaskProposal)

        // Missing handshake feature must refuse approve.
        m.catalogue.value = Catalogue.Saved(listOf(project("p1", "Launch app", updatedMs = t0 - 10_000L)), t0, m.connectionKey())
        m.setBase(baseWs(handshake = Contract.Handshake(Contract.EXPECTED_SKILL_VERSION, Contract.SCHEMA_VERSION, emptySet(), t0)))
        assertNotNull(m.approveReviewChange(addTaskProposal.id), "approve must refuse when required handshake feature is missing")
        assertEquals(ChangeStatus.PROPOSED, m.changes.get(addTaskProposal.id)?.status)

        // Restore handshake; target converted to Task must refuse add_task.
        m.setBase(baseWs(handshake = fullHandshake))
        m.catalogue.value = Catalogue.Saved(listOf(task("p1", "Launch app", updatedMs = t0 - 10_000L)), t0, m.connectionKey())
        assertNotNull(m.approveReviewChange(addTaskProposal.id), "add_task must refuse when target is no longer a Project")

        // Project updated since the talk must refuse add_task.
        m.catalogue.value = Catalogue.Saved(listOf(project("p1", "Launch app", updatedMs = t0 - 1_000L)), t0, m.connectionKey())
        assertNotNull(m.approveReviewChange(addTaskProposal.id), "add_task must refuse when project changed since the talk")

        // Project status changed since the talk must refuse add_task.
        m.catalogue.value = Catalogue.Saved(listOf(project("p1", "Launch app", updatedMs = t0 - 10_000L).copy(status = "waiting")), t0, m.connectionKey())
        assertNotNull(m.approveReviewChange(addTaskProposal.id), "add_task must refuse when project status changed since the talk")

        // Unchanged active Project with feature support approves cleanly.
        m.catalogue.value = Catalogue.Saved(listOf(project("p1", "Launch app", updatedMs = t0 - 10_000L)), t0, m.connectionKey())
        assertNull(m.approveReviewChange(addTaskProposal.id))
        assertEquals(ChangeStatus.UNSENT, m.changes.get(addTaskProposal.id)?.status)
    }

    @Test fun directChangeOnOneItemStillHoldsOtherProposalsForReview() {
        val cat = listOf(
            task("t1", "Submit report", dueMs = t0 + 7_200_000L, dueKind = "hard"),
            task("t2", "Send invoice", dueMs = t0 + 8_200_000L, dueKind = "hard"),
            task("t3", "Call plumber", dueMs = t0 + 9_200_000L, dueKind = "soft"),
        )
        val directOnT1 = PhoneChange(
            "pc-direct-t1", t0 - 10_000L, ChangeKind.ACK_STEP,
            ChangeTarget("t1", "Task", "Submit report"), emptyMap(), "ack", "today",
        )
        val directNoTarget = PhoneChange(
            "pc-direct-new", t0 - 8_000L, ChangeKind.REMIND,
            ChangeTarget(null, "reminder", "Drink water"),
            mapOf(PhoneChange.TEXT to "Drink water", PhoneChange.AT to (t0 + 3_600_000L).toString()),
            "Drink water", "today",
        )
        val mixedTalk = talk(
            "acked submit report, finished send invoice and drop call plumber",
            listOf(
                proposal(Proposals.Action.COMPLETE, "Send invoice", "t2: Send invoice", quote = "finished send invoice"),
                proposal(Proposals.Action.DROP, "Call plumber", "t3: Call plumber", quote = "drop call plumber"),
            ),
        )

        val held = assertNotNull(
            OutboxReview.planHold(
                "c-mixed", mixedTalk, t0, false, cat, emptyList(), fullHandshake,
                listOf(directOnT1, directNoTarget), clock,
            ),
        )
        assertEquals(listOf("talk:c-mixed:0", "talk:c-mixed:1"), held.map { it.id })
        assertEquals(listOf("t2", "t3"), held.map { it.target.id })
        assertTrue(held.all { it.status == ChangeStatus.PROPOSED })
    }
}
