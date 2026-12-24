package com.kbhatiya999.jarvis

import android.content.Context
import com.kbhatiya999.jarvis.core.JarvisLog
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.DateWords
import com.kbhatiya999.jarvis.core.memory.RoutineSchedule
import com.kbhatiya999.jarvis.domain.Faint
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * 145/40.51 Phone-file storage for Piece A faint items (docs/design-v2/17-first-piece.md, A4).
 * Keeps everything in one new phone file (`faint_items.txt`). Never deletes items, never overwrites
 * after a failed read, preserves unparseable lines, and runs every read-modify-write under one lock.
 */
object PhoneFaint {
    private const val FILE_NAME = "faint_items.txt"
    private val lock = Any()

    /** Incremented on every write so Compose screens observing it reload immediately. */
    val revision = Watchable(0)

    private data class ReadResult(val items: List<Faint.Item>, val unparseable: List<String>)

    private fun fileOf(context: Context): File = File(context.applicationContext.filesDir, FILE_NAME)

    /** Returns null if reading an existing file failed so callers never overwrite it. */
    private fun readLocked(file: File): ReadResult? {
        if (!file.exists()) return ReadResult(emptyList(), emptyList())
        return try {
            val raw = file.readText(Charsets.UTF_8)
            val parsed = ArrayList<Faint.Item>()
            val bad = ArrayList<String>()
            for (line in raw.lineSequence()) {
                if (line.isBlank()) continue
                val decoded = Faint.decode(line)
                if (decoded.isEmpty()) bad.add(line) else parsed.addAll(decoded)
            }
            ReadResult(parsed, bad)
        } catch (e: Exception) {
            JarvisLog.w("PhoneFaint", "read failed; keeping existing file untouched", e)
            null
        }
    }

    private fun writeLocked(file: File, items: List<Faint.Item>, unparseable: List<String>) {
        val body = buildList {
            if (items.isNotEmpty()) add(Faint.encode(items))
            addAll(unparseable)
        }.joinToString("\n")
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(body, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(body, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** Single locked read-modify-write; returns false and writes nothing if read fails or nothing changed. */
    private fun mutate(
        context: Context,
        syncAlarms: Boolean = true,
        transform: (List<Faint.Item>) -> List<Faint.Item>?,
    ): Boolean {
        val app = context.applicationContext
        val file = fileOf(app)
        val wrote = synchronized(lock) {
            val cur = readLocked(file) ?: return@synchronized false
            val next = transform(cur.items) ?: return@synchronized false
            try {
                writeLocked(file, next, cur.unparseable)
                true
            } catch (e: Exception) {
                JarvisLog.w("PhoneFaint", "write failed", e)
                false
            }
        }
        if (wrote) {
            if (syncAlarms) FaintAlarms.sync(app)
            revision.value = revision.value + 1
        }
        return wrote
    }

    fun list(context: Context): List<Faint.Item> = synchronized(lock) {
        readLocked(fileOf(context.applicationContext))?.items.orEmpty()
    }

    fun addTyped(
        context: Context,
        rawWords: String,
        source: String = "typed",
        syncAlarms: Boolean = true,
    ): Faint.Item? {
        val clean = rawWords.trim()
        if (clean.isEmpty()) return null
        val parsed = parseDateWords(clean)
        val item = Faint.create(
            id = "faint-" + UUID.randomUUID().toString().take(8),
            words = clean,
            dateMs = parsed.first,
            dateLabel = parsed.second,
            source = source,
            nowMs = System.currentTimeMillis(),
            unsure = parsed.first == null && looksDated(clean),
        )
        return if (mutate(context, syncAlarms = syncAlarms) { it + item }) item else null
    }

    fun add(context: Context, item: Faint.Item): Boolean = mutate(context) { it + item }

    fun confirm(context: Context, id: String): Boolean = updateOne(context, id) { Faint.confirm(it) }

    fun notDoing(context: Context, id: String): Boolean {
        val ok = updateOne(context, id) { Faint.notDoing(it) }
        if (ok && list(context).firstOrNull { it.id == id }?.source == "gemini") {
            GeminiTalkController.onKeptNotDoing(context, id)
        }
        return ok
    }

    fun bringBack(context: Context, id: String): Boolean {
        val ok = updateOne(context, id) { Faint.bringBack(it) }
        if (ok && list(context).firstOrNull { it.id == id }?.source == "gemini") {
            GeminiTalkController.onKeptBroughtBack(context, id)
        }
        return ok
    }

    fun fixWords(context: Context, id: String, newWords: String): Boolean {
        val clean = newWords.trim()
        if (clean.isEmpty()) return false
        return updateOne(context, id, syncAlarms = false) { Faint.fixWords(it, clean) }
    }

    /** Returns false when input cannot be read as a future date (caller keeps the notice / shows error). */
    fun fixDateFromWords(context: Context, id: String, dateWords: String): Boolean {
        val parsed = parseDateWords(dateWords)
        val ms = parsed.first ?: return false
        if (ms <= System.currentTimeMillis()) return false
        val ok = updateOne(context, id) { Faint.fixDate(it, ms, parsed.second) }
        if (ok && list(context).firstOrNull { it.id == id }?.source == "gemini") {
            GeminiTalkController.setItemDate(context, id, ms)
        }
        return ok
    }

    fun setArmErrors(context: Context, errors: Map<String, String?>) {
        if (errors.isEmpty()) return
        mutate(context, syncAlarms = false) { items ->
            var changed = false
            val next = items.map { item ->
                if (errors.containsKey(item.id)) {
                    val err = errors[item.id]
                    if (item.armError != err) {
                        changed = true
                        item.copy(armError = err)
                    } else item
                } else item
            }
            if (changed) next else null
        }
    }

    private fun updateOne(
        context: Context,
        id: String,
        syncAlarms: Boolean = true,
        transform: (Faint.Item) -> Faint.Item,
    ): Boolean = mutate(context, syncAlarms = syncAlarms) { items ->
        var changed = false
        val next = items.map { item ->
            if (item.id == id) {
                changed = true
                transform(item)
            } else item
        }
        if (changed) next else null
    }

    /**
     * Reuses [DateWords.read] on the phone (no model call). Returns (epochMs?, readableLabel?).
     * If a date for today has no explicit time and the 9 am default already passed, schedules 2 min from now
     * so it still alerts the same day.
     */
    fun parseDateWords(text: String): Pair<Long?, String?> {
        val nowMs = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        val today = RoutineSchedule.Day(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH),
        )
        val said = DateWords.read(text, today) ?: return null to null
        val targetDay = said.day ?: today
        val minute = said.minute ?: (9 * 60)
        val target = Calendar.getInstance().apply {
            set(targetDay.year, targetDay.month - 1, targetDay.day, minute / 60, minute % 60, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (said.day == null && target.timeInMillis <= nowMs) {
            target.add(Calendar.DAY_OF_MONTH, 1)
        } else if (said.minute == null && targetDay == today && target.timeInMillis <= nowMs) {
            target.timeInMillis = nowMs + 2 * 60_000L
        }
        val label = SimpleDateFormat("EEE d MMM, h:mm a", Locale.getDefault()).format(Date(target.timeInMillis))
        return target.timeInMillis to label
    }

    private fun looksDated(text: String): Boolean =
        Regex("""\b\d{1,2}[/-]\d{1,2}\b|\b\d{1,2}\b""").containsMatchIn(text)
}
