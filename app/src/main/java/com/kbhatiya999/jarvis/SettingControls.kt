package com.kbhatiya999.jarvis

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import com.kbhatiya999.jarvis.core.ListenMode
import com.kbhatiya999.jarvis.core.SettingsMerged
import com.kbhatiya999.jarvis.core.HourRange
import com.kbhatiya999.jarvis.core.ActiveMode
import com.kbhatiya999.jarvis.core.TalkAudio
import com.kbhatiya999.jarvis.core.memory.Preflight
import com.kbhatiya999.jarvis.living.LivingType
import com.kbhatiya999.jarvis.living.LocalLook
import java.util.Locale

/**
 * A setting that can be shown in more than one place. Most settings live on one page; the few used every day also show under "Every day" at the top of Settings (24/3.1), a list of the person's own choosing.
 * Both places draw the SAME control (this one, from [SettingCatalog]) and write the same stored value, so a setting is never two copies that can disagree. A page that has the setting
 * in its own list calls [SettingRow] with its id instead of drawing it again.
 */
internal class SettingEntry(
    val id: String,
    /** The section it is under in the chooser of "Every day". */
    val group: String,
    val title: String,
    /** Where it is in Settings, said in words, for the chooser of "Every day". */
    val place: String,
    /** The row: inside a [Group]; [last] is true for the row at the bottom, which has no line under it. */
    val content: @Composable (vm: JarvisViewModel, last: Boolean) -> Unit,
)

/** A row with a title, a line under it, and a choice of a few under that: the shape of a setting with several values. */
@Composable
internal fun <T> ChoiceRow(
    title: String,
    hint: String?,
    options: List<Pair<T, String>>,
    selected: T,
    last: Boolean = false,
    below: (@Composable () -> Unit)? = null,
    onSelect: (T) -> Unit,
) {
    val look = LocalLook.current
    Column {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column {
                Text(title, style = LivingType.body.copy(fontWeight = FontWeight.Medium), color = look.text)
                if (hint != null) Text(hint, color = look.muted, style = LivingType.small)
            }
            PrefChoice(options, selected, onSelect = onSelect)
        }
        below?.invoke()
        if (!last) HorizontalDivider(color = look.line, thickness = 0.7.dp)
    }
}

/** Draws the setting called [id] (see [SettingCatalog]). */
@Composable
internal fun SettingRow(id: String, vm: JarvisViewModel, last: Boolean = false) = SettingCatalog.entry(id).content(vm, last)

internal object SettingCatalog {
    // 24/3.3: where each setting lives now, said in the words of the Settings screen.
    private val COACHING = "Coaching, Limits"
    private val TALK = "Coaching, Voice"
    private val PRIVACY = "Phone, Privacy"
    private val GEMINI = "Gemini, Automation"

    val all: List<SettingEntry> = listOf(
        // ---- Jarvis
        SettingEntry("active-mode", "Proactive", "Listening", "the icon in the chat bar") { vm, last ->
            val context = LocalContext.current
            val look = LocalLook.current
            val sw = rememberActiveSwitch(vm)
            val gate = rememberPreflightGate(vm)
            val abilities = rememberPhoneAbilities(vm)
            // 145/40.136: Never tick Active / Always listening when the phone cannot actually hear yet.
            val shownSelected = if (abilities.hearName.works) sw.mode else ListenMode.OFF
            val statusLine = abilities.voiceModeStatusText()
            val modeHelp = "Active: listens for its name once set up and wakes by voice. Always listening: listens for \"Jarvis\" all the time, even locked (uses more battery)."
            ChoiceRow(
                "Listening",
                "$statusLine $modeHelp",
                listOf(ListenMode.OFF to "Off", ListenMode.ACTIVE to "Active", ListenMode.HYPER to "Always listening"),
                shownSelected,
                last,
                below = {
                    val hear = abilities.hearName
                    if (abilities.showHomeHearBanner) {
                        androidx.compose.foundation.layout.Row(
                            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                hear.why,
                                color = if (hear.state == com.kbhatiya999.jarvis.domain.PhoneAbilities.AbilityState.BROKE) look.red else look.amber,
                                style = LivingType.small,
                                modifier = Modifier.weight(1f),
                            )
                            val label = hear.fixLabel
                            if (label != null) {
                                AppButton(label, ButtonKind.Done, compact = true) {
                                    when (hear.fix) {
                                        com.kbhatiya999.jarvis.domain.PhoneAbilities.FixKind.DOWNLOAD_MODEL,
                                        com.kbhatiya999.jarvis.domain.PhoneAbilities.FixKind.RETRY_MODEL -> PhoneAbilitiesController.startDownload(context, manual = true)
                                        com.kbhatiya999.jarvis.domain.PhoneAbilities.FixKind.START_LISTENING -> {
                                            if (!granted(context, android.Manifest.permission.RECORD_AUDIO)) {
                                                gate.inspect(if (vm.settings.hyper) Preflight.Target.HYPER_MODE else Preflight.Target.ACTIVE_MODE)
                                            } else {
                                                ActiveModeService.start(context)
                                                PhoneAbilitiesController.onModeEnabled(context)
                                            }
                                        }
                                        com.kbhatiya999.jarvis.domain.PhoneAbilities.FixKind.ALLOW_MIC ->
                                            gate.inspect(if (vm.settings.hyper) Preflight.Target.HYPER_MODE else Preflight.Target.ACTIVE_MODE)
                                        com.kbhatiya999.jarvis.domain.PhoneAbilities.FixKind.TURN_OFF_PAYMENT ->
                                            PaymentSwitch.exit(context, restore = true)
                                        com.kbhatiya999.jarvis.domain.PhoneAbilities.FixKind.RAISE_VOLUME ->
                                            PhoneAbilitiesController.raiseMediaVolume(context)
                                        else -> gate.inspect(if (vm.settings.hyper) Preflight.Target.HYPER_MODE else Preflight.Target.ACTIVE_MODE)
                                    }
                                }
                            }
                        }
                    } else if (sw.enabled || vm.settings.activeEnabled) {
                        PreflightInlineWarning(if (sw.hyper || vm.settings.hyper) Preflight.Target.HYPER_MODE else Preflight.Target.ACTIVE_MODE, gate)
                    }
                },
            ) { sw.choose(it) }
        },
        // 110/1.2 The merged settings: one plain choice in place of several numbers and switches (SettingsMerged).
        SettingEntry("pace", "Proactive", "How much may Jarvis start", "Quiet & voice") { vm, last ->
            val active = vm.jarvis.active
            var now by remember { mutableStateOf(active.pace) }
            ChoiceRow(
                "How much may Jarvis start", now.caption,
                SettingsMerged.Pace.entries.map { it to it.label }, now, last,
            ) { now = it; active.pace = it; vm.jarvis.app.shell.planNextWake() }
        },
        SettingEntry("speak-aloud", "Proactive", "Speak aloud", "Quiet & voice") { vm, last ->
            val active = vm.jarvis.active
            var now by remember { mutableStateOf(active.speakAloud) }
            ChoiceRow(
                "Speak aloud", now.caption + " A call always waits until it ends.",
                SettingsMerged.SpeakAloud.entries.map { it to it.label }, now, last,
            ) { now = it; active.speakAloud = it }
        },
        // 111/1.8, 111/1.31 Martin James voice: our own small Piper/VITS voice (default) or slower voice converter.
        SettingEntry("martin-voice", "Proactive", "Martin James voice", "Quiet & voice") { vm, last ->
            val context = LocalContext.current
            var on by remember { mutableStateOf(MartinVoice.enabled(context)) }
            var mode by remember { mutableStateOf(Speaker.mode(context)) }
            val smallStatus = remember { DirectVoice.status(context) }
            val converterReady = remember { RvcEngine.available(context) }
            val look = LocalLook.current
            val modelSizeText = "%.1f MB".format(Locale.US, smallStatus.modelBytes / 1_000_000.0)
            PrefSwitch(
                "Martin James voice",
                "Speak with our local synthetic voice (AI). Small voice is fast and default; Converted is slower and needs the big model files.",
                on,
                last,
                below = {
                    var heard by remember { mutableStateOf("") }
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ChoiceRow(
                            "Voice engine",
                            null,
                            listOf(
                                Speaker.MODE_DIRECT to "Small voice (fast, default)",
                                Speaker.MODE_CONVERTED to "Converted (slower, needs the big model files)",
                            ),
                            mode,
                            last = false,
                        ) {
                            mode = it
                            Speaker.setMode(context, it)
                        }
                        Text(
                            if (mode == Speaker.MODE_DIRECT) {
                                if (smallStatus.available) {
                                    "Small voice files found (model.onnx $modelSizeText)." +
                                        (smallStatus.label?.let { " $it" } ?: "")
                                } else {
                                    "Small voice files not found on this phone (voice-direct/martin); falls back to the normal voice."
                                }
                            } else {
                                if (converterReady) {
                                    "Voice converter files found on this phone (voice-rvc)."
                                } else {
                                    "Voice converter files not found on this phone (voice-rvc); falls back to the normal voice."
                                }
                            },
                            color = look.muted,
                            style = LivingType.small,
                        )
                        AppButton("Hear it now", ButtonKind.Secondary, compact = true) {
                            val backendWasDirect = Speaker.selectedBackend(context) === DirectVoice
                            heard = if (on && mode == Speaker.MODE_CONVERTED && converterReady) {
                                "Working… the voice converter loads about 490 MB the first time and can take a while."
                            } else {
                                "Working…"
                            }
                            // 111/1.39 a `test_text.txt` next to the voice files (pushed by the studio, never shipped) is spoken instead, so the phone can say the Audition reference text
                            val testText = runCatching { DirectVoice.voiceDir(context)?.resolve("test_text.txt")?.takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
                            Speaker.say(context, testText?.takeIf { it.isNotEmpty() } ?: "Good morning. Let us pick one clear thing to do next.") { ok, note ->
                                val firstAudio = if (backendWasDirect) DirectVoice.lastFirstAudioMs else null
                                val timing = if (firstAudio != null) " (first_audio_ms=$firstAudio)" else ""
                                heard = (if (ok) "Played. " else "Did not play cleanly: ") + note + timing
                            }
                        }
                        if (heard.isNotBlank()) Text(heard, color = look.muted, style = LivingType.small)
                    }
                },
            ) {
                on = it
                MartinVoice.setEnabled(context, it)
            }
        },
        SettingEntry("my-day", "Proactive", "My day", "Quiet & voice") { vm, last ->
            val active = vm.jarvis.active
            val settings = vm.jarvis.app.choices.live()
            var quietOn by remember { mutableStateOf(active.quietHours) }
            var ranges by remember { mutableStateOf(active.quietRanges.ifEmpty { listOf(HourRange.NIGHT) }) }
            val range = ranges.first()
            fun h(x: Int) = "%02d:00".format(x)
            fun updateFirstRange(next: HourRange) {
                ranges = listOf(next) + ranges.drop(1)
                active.quietRanges = ranges
                vm.jarvis.app.shell.planNextWake()
            }
            PrefSwitch("Quiet hours", if (quietOn) "Jarvis stays silent: ${HourRange.describe(ranges)}" else "Off: it may speak at any hour", quietOn, last = false) {
                quietOn = it; active.quietHours = it; vm.jarvis.app.shell.planNextWake()
            }
            if (quietOn) {
                ChoiceRow("Quiet from", null, listOf(21, 22, 23, 0).map { it to h(it) }, range.from.takeIf { it in listOf(21, 22, 23, 0) } ?: -1) {
                    updateFirstRange(HourRange(it, range.to))
                }
                ChoiceRow("Until", null, listOf(5, 6, 7, 8, 9).map { it to h(it) }, range.to.takeIf { it in 5..9 } ?: -1) {
                    updateFirstRange(HourRange(range.from, it))
                }
            }
            ChoiceRow(
                "Usually free from", "Jarvis asks only when you are awake and free, and wraps up the evening three hours before quiet hours start.",
                listOf(0 to "Not set", 17 to "17:00", 18 to "18:00", 19 to "19:00", 20 to "20:00"), settings.freeFromHour.takeIf { it in listOf(0, 17, 18, 19, 20) } ?: -1, last,
            ) { settings.freeFromHour = it }
        },
        SettingEntry("keep-recordings", "Privacy", "Keep talk recordings", PRIVACY) { vm, last ->
            val settings = vm.jarvis.app.choices.live()
            PrefSwitch(
                "Keep talk recordings",
                if (settings.keepTalkRecordings) "On: each talk's microphone audio stays on this phone (never in Neo4j, never in a backup) for 30 days, so a better recogniser can check the words again" else "Off: new talks are not recorded. Recordings already kept stay until you delete them",
                settings.keepTalkRecordings, last,
            ) { settings.keepTalkRecordings = it }
        },
        SettingEntry("delete-recordings", "Privacy", "Delete recordings now", PRIVACY) { vm, last ->
            val store = vm.jarvis.talkAudio
            var bytes by remember { mutableStateOf(store?.let { TalkAudio.totalBytes(it) } ?: 0L) }
            var confirm by remember { mutableStateOf(false) }
            PrefRow(
                "Delete recordings now",
                "Kept on this phone: ${TalkAudio.sizeText(bytes)}",
                onClick = if (store != null && bytes > 0) ({ confirm = true }) else null,
                last = last,
            )
            if (confirm && store != null) {
                val look = LocalLook.current
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { confirm = false },
                    containerColor = look.sheet,
                    titleContentColor = look.text,
                    textContentColor = look.text,
                    title = { Text("Delete the recordings?") },
                    text = { Text("Every kept talk recording (${TalkAudio.sizeText(bytes)}) is deleted from this phone. What was written to your memory is not touched. This can't be undone.") },
                    confirmButton = { AppButton("Delete", ButtonKind.Danger) { confirm = false; TalkAudio.deleteAll(store); bytes = 0L } },
                    dismissButton = { AppButton("Cancel", ButtonKind.Text) { confirm = false } },
                )
            }
        },
        SettingEntry("accounts", "Accounts", "API keys", "Accounts, API keys") { vm, last ->
            val models = vm.jarvis.app.models.live()
            PrefRow("API keys", keysSummary(models), onClick = { vm.open("accounts", vm.screen) }, last = last) { KeysChip(models) }
        },
        // 11/2.5: the email is typed right here: no screen to open for the common case. Several emails: pick one; the default is what Gemini web opens as.
        SettingEntry("gemini-account", "Accounts", "Google accounts", "Accounts, Google accounts") { vm, last ->
            val settings = vm.jarvis.app.choices.live()
            var email by remember { mutableStateOf("") }
            val valid = email.isBlank() || com.kbhatiya999.jarvis.core.memory.GeminiLinks.isEmail(email)
            val emails = settings.googleEmails()
            val look = LocalLook.current
            PrefRow("Gemini account", settings.webEmail() ?: "Not set: type the email you use with Gemini")
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.OutlinedTextField(
                    value = email, onValueChange = { email = it }, singleLine = true, isError = !valid, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Email") }, placeholder = { Text(settings.webEmail() ?: "you@gmail.com") },
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Email),
                    colors = monolithFieldColors(),
                    shape = RoundedCornerShape(8.dp),
                )
                if (!valid) Hint("That does not look like an email address.", look.red)
                AppButton("Save", ButtonKind.Done, enabled = email.isNotBlank() && valid) {
                    if (settings.addGoogleEmail(email)) { settings.googleEmail = email; email = "" }
                }
                if (emails.size > 1) ChoiceRow("Use another saved email", null, emails.map { it to it }, settings.webEmail().orEmpty(), last = true) { settings.googleEmail = it }
            }
        },
    )

    private val byId = all.associateBy { it.id }

    fun find(id: String): SettingEntry? = byId[id]
    fun entry(id: String): SettingEntry = byId[id] ?: error("no setting called $id")
}
