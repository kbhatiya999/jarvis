package com.kbhatiya999.jarvis.living

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.FaintAlarms
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.LeaveAlarms
import com.kbhatiya999.jarvis.Notices
import com.kbhatiya999.jarvis.PhoneFaint
import com.kbhatiya999.jarvis.domain.Faint
import com.kbhatiya999.jarvis.domain.Letter
import com.kbhatiya999.jarvis.observe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * 145/40.50 The single switch for Piece A (docs/design-v2/17-first-piece.md).
 * Off by default so the app behaves identically when turned off.
 */
object FirstPiece {
    private const val PREFS = "jarvis_first_piece"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun on(context: Context): Boolean = prefs(context).getBoolean("on", false)

    fun set(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean("on", on).apply()
}

/**
 * 145/40.50–40.51 Piece A's Note page (A1, A3, A5): rule-written letter, Short / Usual / Long,
 * typing on-phone into faint items (touch a word to fix only that; Yes turns it dark; "Stayed on this phone"),
 * Sunday "N still not confirmed" line, alarm arming warning, and See all N (one line each, type to jump).
 * Loads off the main thread and sends nothing to any model.
 */
@Composable
internal fun NotePage(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val reminders = vm.jarvis.agent.timedReminders.items.observe()
    val faintRev = PhoneFaint.revision.observe()
    val locked = rememberIsScreenLocked()

    var lengthName by rememberSaveable { mutableStateOf(Letter.Length.USUAL.name) }
    val length = remember(lengthName) {
        runCatching { Letter.Length.valueOf(lengthName) }.getOrDefault(Letter.Length.USUAL)
    }
    var seeAll by rememberSaveable { mutableStateOf(false) }
    var jumpQuery by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    var typedFeedback by rememberSaveable { mutableStateOf<String?>(null) }

    // Inline edit state: fix either the words or the date alone without restarting.
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingKind by rememberSaveable { mutableStateOf<String?>(null) } // "words" or "date"
    var editingText by rememberSaveable { mutableStateOf("") }
    var editingError by rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = seeAll) { seeAll = false }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        FaintAlarms.sync(context)
        LeaveAlarms.rearm(context)
    }
    LaunchedEffect(Unit) {
        Notices.ensure(context)
        FaintAlarms.sync(context)
        LeaveAlarms.rearm(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Snapshot main-thread-only state on main before sorting/building on Dispatchers.Default.
    val letGo = remember(reminders, com.kbhatiya999.jarvis.TurnBookBox.revision) {
        val holds = com.kbhatiya999.jarvis.TurnBookBox.holds(context)
        reminders.filter { com.kbhatiya999.jarvis.TurnBookBox.letGo(context, it, holds) }.mapTo(HashSet()) { it.id }
    }
    val raw = remember(stamp, reminders, locked, letGo) { NoteSource.capture(vm.jarvis, host, locked = locked, letGo = letGo) }
    val snapshot by produceState<NoteSource.Snapshot?>(initialValue = null, raw, faintRev) {
        val faint = withContext(Dispatchers.IO) { PhoneFaint.list(context) }
        value = withContext(Dispatchers.Default) { NoteSource.build(raw, faint) }
    }
    val current = snapshot
    if (current == null) {
        Column(modifier.fillMaxSize().padding(top = 12.dp)) {
            LivingCard {
                Text("Reading your note…", style = LivingType.body, color = look.muted)
            }
        }
        return
    }

    val cal = remember(stamp) { Calendar.getInstance() }
    val hour = remember(cal) { cal.get(Calendar.HOUR_OF_DAY) }
    val dayOfWeekIso = remember(cal) {
        val dow = cal.get(Calendar.DAY_OF_WEEK)
        if (dow == Calendar.SUNDAY) 7 else dow - 1
    }
    val armWarning = remember(faintRev, current.faintItems) {
        val faintWarn = if (current.faintItems.any { (it.state == Faint.State.FAINT || it.state == Faint.State.YES) && it.dateMs != null }) {
            FaintAlarms.armWarning(context)
        } else {
            null
        }
        val leaveWarn = LeaveAlarms.armWarning(context)
        listOfNotNull(faintWarn, leaveWarn).distinct().joinToString(" · ").takeIf { it.isNotEmpty() }
    }
    val note = remember(current, hour, length, dayOfWeekIso) {
        Letter.compose(
            hour = hour,
            items = current.entries,
            length = length,
            syncSummary = current.syncSummary,
            readAtLabel = current.readAtLabel,
            unconfirmedCount = current.unconfirmedCount,
            dayOfWeekIso = dayOfWeekIso,
        )
    }

    if (seeAll) {
        val searchHitIds by produceState(initialValue = emptySet<String>(), jumpQuery, stamp, reminders, faintRev, locked) {
            value = if (jumpQuery.trim().isEmpty()) {
                emptySet()
            } else {
                NoteSource.searchIdsAsync(vm.jarvis, jumpQuery, privateAllowed = !locked)
            }
        }
        val filtered = remember(note.entries, jumpQuery, searchHitIds) {
            if (jumpQuery.trim().isEmpty()) {
                note.entries
            } else {
                val direct = Letter.jump(note.entries, jumpQuery)
                if (searchHitIds.isEmpty()) direct
                else (direct + note.entries.filter { it.id in searchHitIds }).distinctBy { it.id }
            }
        }
        Column(modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("See all ${note.totalCount}", style = LivingType.title, color = look.text)
                LivingButton("Back to note") { seeAll = false }
            }
            note.sundayLine?.let { line ->
                Text(line, style = LivingType.small, color = look.amber)
            }
            OutlinedTextField(
                value = jumpQuery,
                onValueChange = { jumpQuery = it },
                singleLine = true,
                placeholder = { Text("Type to jump", style = LivingType.small, color = look.muted) },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(current.readAtLabel, style = LivingType.small, color = look.muted)
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(filtered, key = { it.id }) { entry ->
                    val openable = !locked &&
                        !entry.id.startsWith("rem:") &&
                        !entry.id.startsWith("inbox:") &&
                        !entry.id.startsWith("faint-")
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .let {
                                if (openable) it.clickable(role = Role.Button) { host.open(LivingRoute.Item(entry.id)) }
                                else it
                            }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(entry.section.label, style = LivingType.small, color = look.muted)
                        Text(
                            entry.title,
                            style = LivingType.body.copy(fontStyle = if (entry.faint) FontStyle.Italic else FontStyle.Normal),
                            color = if (entry.faint) look.muted else look.text,
                            modifier = Modifier.weight(1f),
                        )
                        entry.time?.let { Text(it, style = LivingType.small, color = look.muted) }
                    }
                }
            }
            Text(current.leftOut, style = LivingType.small, color = look.muted)
        }
        return
    }

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LivingButtons {
            LivingButton("Back") { host.back() }
            Letter.Length.entries.forEach { len ->
                LivingButton(len.label, primary = length == len) { lengthName = len.name }
            }
        }
        LivingCard {
            Text(note.greeting, style = LivingType.heading, color = look.text)
            note.sundayLine?.let { line ->
                Text(line, style = LivingType.body, color = look.amber, modifier = Modifier.padding(top = 6.dp))
            }
            note.sentences.forEach { sentence ->
                Text(
                    sentence.text,
                    style = LivingType.body,
                    color = look.text,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            note.syncSummary?.let { summary ->
                Text(summary, style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 8.dp))
            }
            armWarning?.let { warn ->
                Text(warn, style = LivingType.small, color = look.amber, modifier = Modifier.padding(top = 8.dp))
            }
            Text(
                note.footer,
                style = LivingType.body.copy(fontWeight = FontWeight.Medium),
                color = look.text,
                modifier = Modifier.padding(top = 12.dp),
            )
            LivingButtons {
                LivingButton(note.seeAllLabel, primary = true, tone = LivingTone.GO) { seeAll = true }
            }
        }

        // A5: Type into the note (on-phone rules only; never sent to a model).
        LivingCard {
            Text("Write into the note", style = LivingType.title, color = look.text)
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                placeholder = { Text("e.g. fees friday", style = LivingType.small, color = look.muted) },
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            )
            LivingButtons {
                LivingButton("Keep on phone", primary = true, tone = LivingTone.GO) {
                    val noteText = typed.trim()
                    if (com.kbhatiya999.jarvis.HeavyMomentStore.triggerIfHeavy(
                            context = context,
                            rawWords = noteText,
                            onContinue = { continued ->
                                val created = PhoneFaint.addTyped(context, continued, source = "typed")
                                if (created != null) {
                                    typed = ""
                                    typedFeedback = if (created.dateLabel != null) {
                                        "Stayed on this phone · read as ${created.dateLabel} (faint until Yes)"
                                    } else {
                                        "Stayed on this phone · no date read, nothing will ring"
                                    }
                                }
                            },
                        )
                    ) {
                        return@LivingButton
                    }
                    val created = PhoneFaint.addTyped(context, typed, source = "typed")
                    if (created != null) {
                        typed = ""
                        typedFeedback = if (created.dateLabel != null) {
                            "Stayed on this phone · read as ${created.dateLabel} (faint until Yes)"
                        } else {
                            "Stayed on this phone · no date read, nothing will ring"
                        }
                    }
                }
            }
            typedFeedback?.let { msg ->
                Text(msg, style = LivingType.small, color = look.muted, modifier = Modifier.padding(top = 6.dp))
            }
        }

        // A4/A5: Faint, confirmed, and kept items on this phone.
        if (current.faintItems.isNotEmpty()) {
            LivingCard {
                Text("On this phone", style = LivingType.title, color = look.text)
                current.faintItems.forEach { item ->
                    val isFaint = item.state == Faint.State.FAINT
                    val isNotDoing = item.state == Faint.State.NOT_DOING
                    val textColor = when (item.state) {
                        Faint.State.FAINT -> look.muted
                        Faint.State.YES -> look.text
                        Faint.State.NOT_DOING -> look.muted
                    }
                    val decoration = if (isNotDoing) TextDecoration.LineThrough else TextDecoration.None
                    Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            item.words,
                            style = LivingType.body.copy(
                                fontStyle = if (isFaint) FontStyle.Italic else FontStyle.Normal,
                                textDecoration = decoration,
                            ),
                            color = textColor,
                            modifier = Modifier.let {
                                if (!locked) it.clickable(role = Role.Button) {
                                    editingId = item.id
                                    editingKind = "words"
                                    editingText = item.words
                                    editingError = null
                                } else it
                            },
                        )
                        val meta = buildList {
                            add("Stayed on this phone")
                            if (item.keepHere) add("Keep here")
                            add(item.source)
                            if (item.dateLabel != null) add(item.dateLabel!!) else add("no date")
                            if (isFaint) add("not confirmed")
                        }.joinToString(" · ")
                        Text(
                            meta,
                            style = LivingType.small,
                            color = look.muted,
                            modifier = Modifier.let {
                                if (!locked) it.clickable(role = Role.Button) {
                                    editingId = item.id
                                    editingKind = "date"
                                    editingText = item.dateLabel.orEmpty()
                                    editingError = null
                                } else it
                            },
                        )
                        item.armError?.let { err ->
                            Text("Alarm warning: $err", style = LivingType.small, color = look.amber)
                        }
                        if (!locked && editingId == item.id) {
                            OutlinedTextField(
                                value = editingText,
                                onValueChange = { editingText = it; editingError = null },
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        if (editingKind == "date") "New date (e.g. Saturday 9am)" else "Fix words",
                                        style = LivingType.small,
                                        color = look.muted,
                                    )
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            editingError?.let { Text(it, style = LivingType.small, color = look.warn) }
                            LivingButtons {
                                LivingButton("Save", primary = true, tone = LivingTone.GO) {
                                    if (editingKind == "date") {
                                        if (PhoneFaint.fixDateFromWords(context, item.id, editingText)) {
                                            editingId = null
                                            editingKind = null
                                            editingError = null
                                        } else {
                                            editingError = "Could not read that date on this phone."
                                        }
                                    } else {
                                        PhoneFaint.fixWords(context, item.id, editingText)
                                        editingId = null
                                        editingKind = null
                                        editingError = null
                                    }
                                }
                                LivingButton("Cancel") { editingId = null; editingKind = null; editingError = null }
                            }
                        } else if (!locked) {
                            LivingButtons {
                                if (isFaint) {
                                    LivingButton("Yes", primary = true, tone = LivingTone.GO) { PhoneFaint.confirm(context, item.id) }
                                }
                                if (isNotDoing) {
                                    LivingButton("Kept. Bring back") { PhoneFaint.bringBack(context, item.id) }
                                } else {
                                    LivingButton("Fix date") {
                                        editingId = item.id
                                        editingKind = "date"
                                        editingText = item.dateLabel.orEmpty()
                                        editingError = null
                                    }
                                    LivingButton("Not doing it") { PhoneFaint.notDoing(context, item.id) }
                                }
                            }
                        }
                    }
                }
            }
        }

        LivingCard {
            Text(current.readAtLabel, style = LivingType.small, color = look.muted)
            Text(
                "Things kept only here are lost if the phone is lost or the app is removed (all app files are excluded from Android backup). " +
                    "Confirmed items are not filed to the database or seen by Gemini in this piece.",
                style = LivingType.small,
                color = look.muted,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                current.leftOut,
                style = LivingType.small,
                color = look.muted,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}
