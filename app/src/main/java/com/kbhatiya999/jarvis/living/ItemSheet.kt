package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.domain.RemarkControl
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class ItemSheetMode { ACTIONS, SNOOZE, PICK_DATE, DROP, ERASE_REMARK }

private val MOVE_HORIZONS = listOf(
    "today" to "Today",
    "week" to "Week",
    "month" to "Month",
    "future" to "Maybe later",
)

private val SNOOZE_PRESETS = listOf(
    30 to "30 min",
    120 to "2 hours",
    24 * 60 to "Tomorrow",
)

/**
 * 84/4.1 (lane 3) Per-row quick actions bottom sheet in the living look: Done, Move (Today/Week/Month/Someday),
 * Waiting, Snooze (local reminder), Pick date, and Drop (honestly queued for Gemini).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ItemSheet(
    row: ListRow,
    host: LivingHost,
    onDone: () -> Unit = {},
    onUpdated: () -> Unit = {},
    onClose: () -> Unit,
) {
    val look = LocalLook.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var mode by remember(row.id) { mutableStateOf(ItemSheetMode.ACTIONS) }
    var dateText by remember(row.id) { mutableStateOf(defaultDateString(1)) }
    var dateError by remember(row.id) { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = look.sheet,
        contentColor = look.text,
        dragHandle = null,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.width(36.dp).height(4.dp).clip(RoundedCornerShape(99.dp)).background(look.line))
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LayerTag(Layer.ACTION)
                Text(row.title, style = LivingType.title, color = look.text)
                val subtitle = listOfNotNull(row.detail, row.trailing).joinToString(" · ")
                if (subtitle.isNotBlank()) Text(subtitle, style = LivingType.small, color = look.muted)
            }

            if (row.isRemark) {
                row.body?.let { Text(it, style = LivingType.body, color = look.text) }
                if (row.superseded) {
                    Text(
                        "Replaced by a newer statement. Kept marked and searchable, never quoted as fact.",
                        style = LivingType.small,
                        color = look.amber,
                    )
                }
                if (mode == ItemSheetMode.ERASE_REMARK) {
                    LivingCard {
                        Text("Erase permanently?", style = LivingType.small, color = look.amber)
                        Text(
                            "Only its ID is kept so restored copies cannot bring it back. ${RemarkControl.TALK_STILL_HOLDS} ${RemarkControl.LIMIT_NOTICE}",
                            style = LivingType.small,
                            color = look.muted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        LivingButtons {
                            LivingButton("Confirm erase", primary = true) {
                                host.note(host.actions.eraseRemark(row.id))
                                onUpdated()
                                onClose()
                            }
                            LivingButton("Cancel") { mode = ItemSheetMode.ACTIONS }
                        }
                    }
                } else {
                    Text(RemarkControl.LIMIT_NOTICE, style = LivingType.small, color = look.muted)
                    LivingButtons {
                        LivingButton("Forget") {
                            host.note(host.actions.forgetRemark(row.id))
                            onUpdated()
                            onClose()
                        }
                        LivingButton("Erase…") { mode = ItemSheetMode.ERASE_REMARK }
                        LivingButton("Close") { onClose() }
                    }
                }
            } else if (!row.actionable) {
                row.body?.let { Text(it, style = LivingType.body, color = look.text) }
                LivingButtons { LivingButton("Close") { onClose() } }
            } else when (mode) {
                ItemSheetMode.ACTIONS -> {
                    LivingCard {
                        Text("Quick actions", style = LivingType.small, color = look.accent)
                        FlowRow(
                            Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            LivingButton("Done", primary = true) {
                                host.done(TaskRow(id = row.id, title = row.title, detail = row.detail))
                                onDone()
                                onUpdated()
                                onClose()
                            }
                            LivingButton("Waiting") {
                                host.note(host.actions.waiting(row.id))
                                onUpdated()
                                onClose()
                            }
                            LivingButton("Not now") { mode = ItemSheetMode.SNOOZE }
                            LivingButton("Pick date") {
                                dateError = null
                                mode = ItemSheetMode.PICK_DATE
                            }
                            LivingButton("Drop") { mode = ItemSheetMode.DROP }
                            LivingButton("Details") { onClose(); host.open(LivingRoute.Item(row.id)) }
                        }
                    }
                    LivingCard {
                        Text("Move to", style = LivingType.small, color = look.muted)
                        FlowRow(
                            Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MOVE_HORIZONS.forEach { (horizon, label) ->
                                LivingButton(label) {
                                    host.note(host.actions.move(row.id, horizon))
                                    onUpdated()
                                    onClose()
                                }
                            }
                        }
                    }
                    LivingButtons {
                        LivingButton("Close") { onClose() }
                    }
                }

                // handled above: only remark rows reach the erase step
                ItemSheetMode.ERASE_REMARK -> mode = ItemSheetMode.ACTIONS

                ItemSheetMode.SNOOZE -> {
                    LivingCard {
                        Text("Ask again later", style = LivingType.small, color = look.accent)
                        Text(
                            "Sets a local reminder on this phone without changing your graph.",
                            style = LivingType.small,
                            color = look.muted,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                        FlowRow(
                            Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SNOOZE_PRESETS.forEach { (minutes, label) ->
                                LivingButton(label) {
                                    host.note(host.actions.snooze(row.id, minutes))
                                    onUpdated()
                                    onClose()
                                }
                            }
                        }
                        LivingButtons { LivingButton("Back") { mode = ItemSheetMode.ACTIONS } }
                    }
                }

                ItemSheetMode.PICK_DATE -> {
                    LivingCard {
                        Text("Pick a date", style = LivingType.small, color = look.accent)
                        FlowRow(
                            Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(0 to "Today", 1 to "Tomorrow", 3 to "In 3 days", 7 to "Next week").forEach { (days, label) ->
                                LivingButton(label) {
                                    host.note(host.actions.pickDate(row.id, dayAtHourMs(days, if (days == 0) 18 else 9)))
                                    onUpdated()
                                    onClose()
                                }
                            }
                        }
                    }
                    LivingCard {
                        DateWordsField(dayAtHourMs(1, 9), 9 * 60) { ms ->
                            host.note(host.actions.pickDate(row.id, ms))
                            onUpdated()
                            onClose()
                        }
                        LivingButtons { LivingButton("Back") { mode = ItemSheetMode.ACTIONS } }
                    }
                }

                ItemSheetMode.DROP -> {
                    LivingCard {
                        Text("Drop it?", style = LivingType.title, color = look.text)
                        Text(
                            "Dropping is queued for Gemini. This item stays on your list until Gemini runs your queue.",
                            style = LivingType.body,
                            color = look.muted,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        LivingButtons {
                            LivingButton("Yes, drop it", primary = true, tone = LivingTone.DESTRUCTIVE) {
                                host.note(host.actions.drop(row.id))
                                onUpdated()
                                onClose()
                            }
                            LivingButton("Keep it") { mode = ItemSheetMode.ACTIONS }
                        }
                    }
                }
            }
        }
    }
}

private fun defaultDateString(offsetDays: Int): String {
    val c = Calendar.getInstance()
    c.add(Calendar.DAY_OF_YEAR, offsetDays)
    return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(c.timeInMillis))
}

private fun dayAtHourMs(offsetDays: Int, hour: Int): Long = Calendar.getInstance().apply {
    add(Calendar.DAY_OF_YEAR, offsetDays)
    set(Calendar.HOUR_OF_DAY, hour)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun parseDayMs(input: String): Long? {
    val trimmed = input.trim()
    if (trimmed.length != 10) return null
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }
    val parsed = runCatching { fmt.parse(trimmed) }.getOrNull() ?: return null
    return Calendar.getInstance().apply {
        time = parsed
        set(Calendar.HOUR_OF_DAY, 9)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}
