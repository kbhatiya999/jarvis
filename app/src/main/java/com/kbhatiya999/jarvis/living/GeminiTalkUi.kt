package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.AndroidPlatform
import com.kbhatiya999.jarvis.GeminiHandOff
import com.kbhatiya999.jarvis.GeminiTalkController
import com.kbhatiya999.jarvis.GeminiTalkStore
import com.kbhatiya999.jarvis.JarvisViewModel
import com.kbhatiya999.jarvis.QuietMode
import com.kbhatiya999.jarvis.VoiceSnapshot
import com.kbhatiya999.jarvis.domain.GeminiTalk
import com.kbhatiya999.jarvis.live
import com.kbhatiya999.jarvis.observe

/**
 * W30–W33 Home screen section for talking a project over with Gemini:
 * - W30: One clear, content-sized "Talk it over with Gemini" button (never full width), first-use
 *   app vs web picker remembered in preferences, easy way to switch or change, and honest fallback
 *   when the Gemini app is not installed.
 * - W31: Standby/verdict card showing "Saved" (with what arrived and where to see it), "Not saved"
 *   (with one button to try the other way keeping the words already written), or "Cannot check".
 * - W32: One plain non-blocking line naming missing memory sign-in / skill and expected Google account.
 * - W33: Explicit reminder summary with Undo, date picker when undated (never invents a date),
 *   one pre-nudge with next step, and one "Did it happen?" check-in (Yes / Not yet).
 *
 * UI only renders pure rules from [GeminiTalk] (`:domain`). Never shown in Payment mode or on lock screen
 * (gated by `CoachHomePane` and double-checked here).
 */
@Composable
internal fun GeminiTalkHomeSection(vm: JarvisViewModel) {
    val context = LocalContext.current
    val look = LocalLook.current
    val settings = vm.jarvis.app.choices.live()
    if (settings.paymentMode) return

    val rev = GeminiTalkStore.revision.observe()
    val preferred = remember(rev) { GeminiTalkStore.preferredChannel(context) }
    val pending = remember(rev) { GeminiTalkStore.pending(context) }
    val verdict = remember(rev, pending) { GeminiTalkController.verdict(context) }
    val appInstalled = remember(rev) { GeminiHandOff.installed(context) }

    var showPicker by remember { mutableStateOf(false) }
    var launchNotice by remember { mutableStateOf<String?>(null) }

    val expectedEmail = settings.webEmail()
    val memoryConfigured = settings.neo4jConfigured
    val memorySignedIn = !vm.jarvis.memory.isMemorySignedOut()
    val skillAdded = settings.skillAdded
    val setupNotice = remember(memorySignedIn, memoryConfigured, skillAdded, expectedEmail) {
        GeminiTalk.setupNotice(
            memorySignedIn = memorySignedIn,
            memoryConfigured = memoryConfigured,
            skillAdded = skillAdded,
            expectedEmail = expectedEmail,
        )
    }

    fun launchWith(channel: GeminiTalk.Channel, rememberChoice: Boolean) {
        val notice = GeminiTalkController.startTalk(
            context = context,
            rawWords = Redraw.draftWords,
            preferred = channel,
            rememberChoice = rememberChoice,
        )
        launchNotice = notice
        showPicker = false
    }

    // W30: One clear content-sized button, plus a quiet switch/change option when a default is already saved.
    LivingButtons {
        LivingButton("Talk it over with Gemini") {
            if (preferred == null) {
                showPicker = true
            } else {
                launchWith(preferred, rememberChoice = false)
            }
        }
        if (preferred != null) {
            val other = GeminiTalk.otherChannel(preferred)
            LivingButton("Use ${if (other == GeminiTalk.Channel.APP) "app" else "web"}") {
                launchWith(other, rememberChoice = false)
            }
            LivingButton("Change") { showPicker = !showPicker }
        }
    }

    // W30: First-use picker (or when tapping Change).
    if (showPicker) {
        LivingCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Open Gemini where?", style = LivingType.title, color = look.text)
                Text(
                    if (appInstalled) "${GeminiTalk.APP_NOTE} ${GeminiTalk.WEB_NOTE}"
                    else "The Gemini app is not installed on this phone. ${GeminiTalk.WEB_NOTE}",
                    style = LivingType.small,
                    color = look.muted,
                )
                if (setupNotice != null) {
                    Text(setupNotice.line, style = LivingType.small, color = look.muted)
                }
                LivingButtons {
                    LivingButton("Gemini app", primary = appInstalled && preferred == GeminiTalk.Channel.APP) {
                        launchWith(GeminiTalk.Channel.APP, rememberChoice = true)
                    }
                    LivingButton("Gemini web", primary = !appInstalled || preferred == GeminiTalk.Channel.WEB) {
                        launchWith(GeminiTalk.Channel.WEB, rememberChoice = true)
                    }
                    if (setupNotice != null) {
                        LivingButton(setupNotice.buttonLabel) { vm.open(setupNotice.route, vm.screen) }
                    }
                    LivingButton("Cancel") { showPicker = false }
                }
            }
        }
    }

    // W30: Plain notice (e.g., Gemini app not installed -> fell back to web).
    val shownNotice = (launchNotice ?: pending.notice)?.takeIf { it.isNotBlank() }
    if (shownNotice != null && !pending.active) {
        Text(shownNotice, style = LivingType.small, color = look.muted)
    }

    // W31: Standby / Saved / Not saved / Cannot check card.
    if (pending.active && verdict.status != GeminiTalk.SaveStatus.IDLE) {
        val headlineColor = when {
            verdict.status == GeminiTalk.SaveStatus.SAVED && !verdict.unrelatedBumpWarning -> look.go
            verdict.status == GeminiTalk.SaveStatus.NOT_SAVED || verdict.unrelatedBumpWarning -> look.amber
            else -> look.text
        }
        LivingCard {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(verdict.headline, style = LivingType.title, color = headlineColor)
                verdict.detail?.let { Text(it, style = LivingType.body, color = look.text) }
                verdict.where?.let { Text(it, style = LivingType.small, color = look.muted) }
                if (shownNotice != null) {
                    Text(shownNotice, style = LivingType.small, color = look.muted)
                }
                // W32: Single calm line naming what needs sign-in/setup and the expected Google account.
                if (setupNotice != null && verdict.status != GeminiTalk.SaveStatus.SAVED) {
                    Text(setupNotice.line, style = LivingType.small, color = look.muted)
                }
                LivingButtons {
                    val other = verdict.offerOtherChannel
                    if (other != null) {
                        LivingButton("Try ${GeminiTalk.channelLabel(other)}", primary = true) {
                            launchNotice = GeminiTalkController.retryOtherWay(context)
                        }
                    }
                    if (setupNotice != null && verdict.status != GeminiTalk.SaveStatus.SAVED) {
                        LivingButton(setupNotice.buttonLabel) { vm.open(setupNotice.route, vm.screen) }
                    }
                    LivingButton("Dismiss") {
                        launchNotice = null
                        GeminiTalkController.dismissPending(context)
                    }
                }
            }
        }
    }

    // W33: Coaching cards (reminders disclosure + Undo, undated date picker, pre-nudge, post-due check-in).
    GeminiCoachCards(context = context, look = look, rev = rev)
}

@Composable
private fun GeminiCoachCards(
    context: android.content.Context,
    look: LivingLook,
    rev: Int,
) {
    val now = System.currentTimeMillis()
    val ctx = remember(rev, now / 60_000L) {
        GeminiTalk.CoachContext(
            nowMs = now,
            paymentMode = AndroidPlatform.paymentOn(context),
            silenced = QuietMode.on(context),
            quietHours = VoiceSnapshot.isQuietHourAt(context, now),
        )
    }
    val items = remember(rev) { GeminiTalkStore.coachItems(context) }
    var pickingForId by remember { mutableStateOf<String?>(null) }

    // 1. Explicit reminders-set disclosure with Undo (never set silently).
    val announced = items.firstOrNull { it.remindersAnnounced && !it.remindersUndone && it.dueMs != null && it.answer == null }
    if (announced != null) {
        val summary = remember(announced) { GeminiTalkController.formatRemindersSummary(announced) }
        if (summary != null) {
            LivingCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(summary, style = LivingType.body, color = look.text)
                    LivingButtons {
                        LivingButton("Got it") { GeminiTalkController.dismissReminderNotice(context, announced.id) }
                        LivingButton("Undo reminders") { GeminiTalkController.undoReminders(context, announced.id) }
                    }
                }
            }
        }
    }

    // 2. Active coaching decision cards (at most 2 visible so Home stays calm).
    var shownCount = 0
    for (item in items) {
        if (shownCount >= 2) break
        val contained = GeminiTalkController.isContainedNow(context, item)
        val decision = GeminiTalk.decideCoach(item.copy(contained = contained), ctx)
        when (decision) {
            GeminiTalk.CoachDecision.Silent -> Unit
            GeminiTalk.CoachDecision.OfferDatePick -> {
                shownCount++
                LivingCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("No date found: ${item.title}", style = LivingType.body, color = look.text)
                        Text("Add a date if you want a heads-up before and a check-in after.", style = LivingType.small, color = look.muted)
                        LivingButtons {
                            LivingButton("Pick a date") {
                                pickingForId = if (pickingForId == item.id) null else item.id
                            }
                            LivingButton("Skip") { GeminiTalkController.answerItem(context, item.id, happened = false) }
                        }
                        if (pickingForId == item.id) {
                            DateWordsField(now, 9 * 60) { ms ->
                                GeminiTalkController.setItemDate(context, item.id, ms)
                                pickingForId = null
                            }
                        }
                    }
                }
            }
            is GeminiTalk.CoachDecision.ShowPreNudge -> {
                shownCount++
                LivingCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Coming up: ${decision.title}", style = LivingType.title, color = look.text)
                        Text("Next step: ${decision.nextStep}", style = LivingType.body, color = look.muted)
                        LivingButtons {
                            LivingButton("Got it", primary = true) { GeminiTalkController.dismissPreNudge(context, decision.itemId) }
                            if (!item.remindersUndone) {
                                LivingButton("Undo reminders") { GeminiTalkController.undoReminders(context, decision.itemId) }
                            }
                        }
                    }
                }
            }
            is GeminiTalk.CoachDecision.ShowPostAsk -> {
                shownCount++
                LivingCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(decision.title, style = LivingType.title, color = look.text)
                        Text(decision.question, style = LivingType.body, color = look.text)
                        LivingButtons {
                            LivingButton("Yes", primary = true) { GeminiTalkController.answerItem(context, decision.itemId, happened = true) }
                            LivingButton("Not yet") { GeminiTalkController.answerItem(context, decision.itemId, happened = false) }
                        }
                    }
                }
            }
        }
    }
}
