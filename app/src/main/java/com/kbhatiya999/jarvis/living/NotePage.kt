package com.kbhatiya999.jarvis.living

import android.content.Context
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.JarvisViewModel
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
 * 145/40.50 Piece A's Note page (A1 + A3): rule-written letter, Short / Usual / Long,
 * and See all N (one line each, type to jump). Loads off the main thread and sends nothing to any model.
 */
@Composable
internal fun NotePage(vm: JarvisViewModel, host: LivingHost, modifier: Modifier = Modifier) {
    val look = LocalLook.current
    val stamp = LocalDataStamp.current
    val reminders = vm.jarvis.agent.timedReminders.items.observe()
    val locked = rememberIsScreenLocked()

    var lengthName by rememberSaveable { mutableStateOf(Letter.Length.USUAL.name) }
    val length = remember(lengthName) {
        runCatching { Letter.Length.valueOf(lengthName) }.getOrDefault(Letter.Length.USUAL)
    }
    var seeAll by rememberSaveable { mutableStateOf(false) }
    var jumpQuery by rememberSaveable { mutableStateOf("") }

    BackHandler(enabled = seeAll) { seeAll = false }

    val snapshot by produceState<NoteSource.Snapshot?>(initialValue = null, stamp, reminders, locked) {
        value = withContext(Dispatchers.Default) { NoteSource.load(vm.jarvis, host, locked = locked) }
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

    val hour = remember(stamp) { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val note = remember(current, hour, length) {
        Letter.compose(
            hour = hour,
            items = current.entries,
            length = length,
            syncSummary = current.syncSummary,
            readAtLabel = current.readAtLabel,
        )
    }

    if (seeAll) {
        val searchHitIds by produceState(initialValue = emptySet<String>(), jumpQuery, stamp, reminders, locked) {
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
                    val openable = !locked && !entry.id.startsWith("rem:") && !entry.id.startsWith("inbox:")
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
                            style = LivingType.body,
                            color = look.text,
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
