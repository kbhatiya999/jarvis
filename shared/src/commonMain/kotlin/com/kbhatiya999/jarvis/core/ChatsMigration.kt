package com.kbhatiya999.jarvis.core

import com.kbhatiya999.jarvis.core.memory.Talks
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray

/**
 * 22/2.3: the one-time move from the old single `conversation.json` to threads. Pure (the [Chats] store reads and writes the files), so it is tested directly.
 *
 * - A line to or from a friend goes to that friend's CONTACT thread.
 * - The rest of Jarvis's chat is split with [Talks.group] (a silence over [Talks.GAP_MS] starts another) into TYPED threads with origin `migrated`. The steps (decisions, route
 *   captions, hand-off cards) stay with the group they followed; one that came long after a group ended (a background decision) goes to the ACTIVITY thread.
 * - The `digested` flag of every line is carried over; a thread that ended before `talks_written_until` has `recordedUntil` set (its Talk record was written).
 */
object ChatsMigration {
    class Planned(val thread: ChatThread, val lines: List<Message>)

    /** The old file's lines, as [Conversation] read them: a file from before threads moves a friend's relay lines to that friend's chat by their text. */
    fun parseLegacy(text: String): List<Message>? = try {
        var id = 1L
        parseJson(text)!!.jsonArray.map { e ->
            val o = e as JsonObject
            val role = o.str("role")
            val body = o.str("text")
            val thread = o.str("thread").ifEmpty { threadOfOldLine(role, body) }
            Message(role, body, o.long("time"), id++, o.str("uid").ifEmpty { newUid() }, thread, o.str("digested") == "true")
        }
    } catch (e: Exception) {
        null
    }

    private fun threadOfOldLine(role: String, text: String): String {
        if (role != Message.SENT && role != Message.RECEIVED) return Message.JARVIS_THREAD
        val name = Regex("^(?:To|From) (.+?)'s Jarvis: ").find(text)?.groupValues?.get(1) ?: return Message.JARVIS_THREAD
        return Message.contactThread(name)
    }

    internal fun newUid(): String = kotlin.random.Random.Default.nextBytes(12).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }

    fun plan(legacy: List<Message>, writtenUntil: Long): List<Planned> {
        val out = ArrayList<Planned>()
        val sorted = legacy.filter { it.text.isNotBlank() }
        // Friends.
        for ((threadId, lines) in sorted.filter { !it.inJarvisThread }.groupBy { it.thread }) {
            val name = threadId.removePrefix(ThreadIds.CONTACT_PREFIX)
            out += Planned(
                ChatThread(
                    id = threadId, kind = ThreadKind.CONTACT, title = name, startedAt = lines.first().time, lastAt = lines.maxOf { it.time }, origin = "migrated", contact = name,
                    digestedUntil = lines.filter { it.digested }.maxOfOrNull { it.time } ?: 0,
                ),
                lines.map { it.copy(chat = threadId) },
            )
        }
        // Jarvis's own chat.
        val own = sorted.filter { it.inJarvisThread }
        val talkLines = own.filter { it.role == Message.USER || it.role == Message.JARVIS }
        val groups = Talks.group(talkLines.map { Talks.Line(it.fromUser, it.text, it.time) })
        val ranges = groups.map { it.first().at to it.last().at }
        val buckets = List(groups.size) { ArrayList<Message>() }
        val activity = ArrayList<Message>()
        for (m in own) {
            val i = if (m.role == Message.USER || m.role == Message.JARVIS) ranges.indexOfLast { m.time >= it.first && m.time <= it.second }.let { if (it >= 0) it else ranges.indexOfLast { r -> m.time >= r.first } }
            else {
                // A step follows the group that began before it, if that group ended no more than a gap ago; or the next group if it comes up to a gap before it.
                val before = ranges.indexOfLast { m.time >= it.first }
                when {
                    before >= 0 && m.time - ranges[before].second <= Talks.GAP_MS -> before
                    before + 1 < ranges.size && ranges[before + 1].first - m.time <= Talks.GAP_MS -> before + 1
                    else -> -1
                }
            }
            if (i < 0) activity += m else buckets[i] += m
        }
        for ((i, lines) in buckets.withIndex()) {
            if (lines.isEmpty()) continue
            val first = lines.first().time
            val id = "m-$first" + if (out.any { it.thread.id == "m-$first" }) "-$i" else ""
            val last = lines.maxOf { it.time }
            val firstUser = lines.firstOrNull { it.fromUser }?.text.orEmpty()
            out += Planned(
                ChatThread(
                    id = id, kind = ThreadKind.TYPED, title = Chats.titleOf(firstUser), startedAt = first, lastAt = last, origin = "migrated",
                    recordedUntil = if (writtenUntil > 0 && last <= writtenUntil) last else 0,
                    digestedUntil = lines.filter { it.digested }.maxOfOrNull { it.time } ?: 0,
                ),
                lines.map { it.copy(chat = id) },
            )
        }
        if (activity.isNotEmpty()) {
            out += Planned(
                ChatThread(ThreadIds.ACTIVITY, ThreadKind.ACTIVITY, "Activity", activity.first().time, activity.maxOf { it.time }, "migrated"),
                activity.map { it.copy(chat = ThreadIds.ACTIVITY) },
            )
        }
        return out
    }
}
