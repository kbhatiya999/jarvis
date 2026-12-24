package com.kbhatiya999.jarvis

import android.content.Context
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
 * Keeps everything in one new phone file (`faint_items.txt`). Never deletes items.
 * Also re-arms faint-date alarms whenever items or dates change.
 */
object PhoneFaint {
    private const val FILE_NAME = "faint_items.txt"
    private val lock = Any()

    /** Incremented on every write so Compose screens observing it reload immediately. */
    val revision = Watchable(0)

    private fun store(context: Context): Faint.Store = FileStore(File(context.applicationContext.filesDir, FILE_NAME))

    private class FileStore(private val file: File) : Faint.Store {
        override fun all(): List<Faint.Item> = synchronized(lock) {
            if (!file.exists()) return emptyList()
            runCatching { Faint.decode(file.readText(Charsets.UTF_8)) }.getOrDefault(emptyList())
        }

        override fun save(items: List<Faint.Item>) = synchronized(lock) {
            val tmp = File(file.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(Faint.encode(items), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(Faint.encode(items), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    fun list(context: Context): List<Faint.Item> = store(context).all()

    fun addTyped(context: Context, rawWords: String, source: String = "typed"): Faint.Item? {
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
        add(context, item)
        return item
    }

    fun add(context: Context, item: Faint.Item) {
        val s = store(context)
        s.save(s.all() + item)
        notifyChanged(context)
    }

    fun confirm(context: Context, id: String) {
        update(context, id) { Faint.confirm(it) }
    }

    fun notDoing(context: Context, id: String) {
        update(context, id) { Faint.notDoing(it) }
    }

    fun bringBack(context: Context, id: String) {
        update(context, id) { Faint.bringBack(it) }
    }

    fun fixWords(context: Context, id: String, newWords: String) {
        val clean = newWords.trim()
        if (clean.isEmpty()) return
        update(context, id, syncAlarms = false) { Faint.fixWords(it, clean) }
    }

    fun fixDateFromWords(context: Context, id: String, dateWords: String): Boolean {
        val parsed = parseDateWords(dateWords)
        if (parsed.first == null) return false
        update(context, id) { Faint.fixDate(it, parsed.first, parsed.second) }
        return true
    }

    fun setArmErrors(context: Context, errors: Map<String, String?>) {
        val s = store(context)
        val items = s.all()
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
        if (changed) {
            s.save(next)
            revision.value = revision.value + 1
        }
    }

    private fun update(context: Context, id: String, syncAlarms: Boolean = true, transform: (Faint.Item) -> Faint.Item) {
        val s = store(context)
        val items = s.all()
        var changed = false
        val next = items.map { item ->
            if (item.id == id) {
                changed = true
                transform(item)
            } else item
        }
        if (changed) {
            s.save(next)
            if (syncAlarms) notifyChanged(context) else revision.value = revision.value + 1
        }
    }

    private fun notifyChanged(context: Context) {
        FaintAlarms.sync(context.applicationContext)
        revision.value = revision.value + 1
    }

    /** Reuses [DateWords.read] on the phone (no model call). Returns (epochMs?, readableLabel?). */
    fun parseDateWords(text: String): Pair<Long?, String?> {
        val cal = Calendar.getInstance()
        val today = RoutineSchedule.Day(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH),
        )
        val said = DateWords.read(text, today) ?: return null to null
        val targetDay = said.day ?: today
        val minute = said.minute ?: (9 * 60) // default 9:00 AM when only a day is named
        val target = Calendar.getInstance().apply {
            set(targetDay.year, targetDay.month - 1, targetDay.day, minute / 60, minute % 60, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // If only a time was given and it already passed today, move to tomorrow.
        if (said.day == null && target.timeInMillis <= System.currentTimeMillis()) {
            target.add(Calendar.DAY_OF_MONTH, 1)
        }
        val label = SimpleDateFormat("EEE d MMM, h:mm a", Locale.getDefault()).format(Date(target.timeInMillis))
        return target.timeInMillis to label
    }

    private fun looksDated(text: String): Boolean =
        Regex("""\b\d{1,2}[/-]\d{1,2}\b|\b\d{1,2}\b""").containsMatchIn(text)
}
