package com.kbhatiya999.jarvis

import android.accounts.AccountManager
import android.app.Activity
import android.content.ActivityNotFoundException
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kbhatiya999.jarvis.core.app.ModelsFacade
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.KeyHealth
import com.kbhatiya999.jarvis.core.memory.MAX_KEYS
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.PageTweak
import com.kbhatiya999.jarvis.core.memory.ProviderLinks
import com.kbhatiya999.jarvis.domain.KeyError
import com.kbhatiya999.jarvis.living.LivingTone
import com.kbhatiya999.jarvis.living.LivingType
import com.kbhatiya999.jarvis.living.LocalLook
import dev.freellm.PingKind
import dev.freellm.Provider
import kotlinx.coroutines.delay

/** 145/40.140 One row in the Gemini API keys table (bucket = Google email, or null for an unlabelled stored key). */
private data class GeminiAccountRow(
    val rowKey: String,
    val email: String?,
    val entry: MemorySettings.KeyEntry?,
)

private data class GeminiRowStatus(
    val label: String,
    val chipKind: ChipKind,
    val working: Boolean = false,
    val detail: String? = null,
)

private data class PasteTarget(
    val email: String?,
    val keyId: String?,
    val hasExistingKey: Boolean,
)

private fun buildGeminiRows(
    emails: List<String>,
    entries: List<MemorySettings.KeyEntry>,
): List<GeminiAccountRow> {
    val normalizedEmails = emails
        .map { it.trim().lowercase() }
        .filter { GeminiLinks.isEmail(it) }
        .distinct()
    val byEmail = linkedMapOf<String, MutableList<MemorySettings.KeyEntry>>()
    val unlabelled = mutableListOf<MemorySettings.KeyEntry>()
    for (entry in entries) {
        val rawEmail = entry.page.email
        val clean = rawEmail?.trim()?.lowercase()?.takeIf { GeminiLinks.isEmail(it) }
        if (clean != null) {
            byEmail.getOrPut(clean) { mutableListOf() }.add(entry)
        } else {
            unlabelled.add(entry)
        }
    }
    val allEmails = (normalizedEmails + byEmail.keys).distinct()
    val rows = mutableListOf<GeminiAccountRow>()
    for (email in allEmails) {
        val matched = byEmail[email]
        if (matched.isNullOrEmpty()) {
            rows += GeminiAccountRow(rowKey = "email:$email", email = email, entry = null)
        } else {
            for (entry in matched) {
                rows += GeminiAccountRow(rowKey = "key:${entry.id}", email = email, entry = entry)
            }
        }
    }
    for (entry in unlabelled) {
        rows += GeminiAccountRow(rowKey = "key:${entry.id}", email = null, entry = entry)
    }
    return rows
}

private fun isGeminiKeyLike(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.length < 20 || trimmed.length > 256) return false
    if (trimmed.any { it.isWhitespace() }) return false
    return ProviderLinks.looksRight(Provider.GEMINI, trimmed)
}

private fun geminiFailureReason(health: KeyHealth?): String? {
    if (health == null) return null
    val ok = health.ok
    if (ok) return null
    val kind = health.kind
    val note = health.note
    val lower = note.lowercase()
    val cleanNote = KeyError.stripTech(note).takeIf { it.isNotBlank() }
    return when {
        kind == PingKind.KEY -> "Your Gemini key was not accepted."
        kind == PingKind.QUOTA && "credit" in lower -> "This key is out of credit."
        kind == PingKind.QUOTA -> "Free limit reached."
        cleanNote != null -> cleanNote
        else -> "This key failed."
    }
}

private fun geminiRowStatus(
    settings: ModelsFacade,
    entry: MemorySettings.KeyEntry?,
    secret: String?,
    describeTime: (Long) -> String,
): GeminiRowStatus {
    if (entry == null || secret.isNullOrBlank()) {
        return GeminiRowStatus("No key yet", ChipKind.Warn)
    }
    val health = settings.keyHealth(Provider.GEMINI, entry.id)
    val restUntil = settings.keyRestUntil(Provider.GEMINI, entry.id)
    val healthOk = health?.ok == true
    val healthKind = health?.kind
    val healthNote = health?.note.orEmpty()
    val healthLower = healthNote.lowercase()
    val healthPartial = health?.partial == true
    val cleanNote = KeyError.stripTech(healthNote).takeIf { it.isNotBlank() }
    val failReason = geminiFailureReason(health)

    if (health != null && !healthOk && healthKind == PingKind.KEY) {
        return GeminiRowStatus("Refused", ChipKind.Bad, detail = failReason)
    }
    if (health != null && !healthOk && healthKind == PingKind.QUOTA && "credit" in healthLower) {
        return GeminiRowStatus("Out of credit", ChipKind.Bad, detail = failReason)
    }
    if (restUntil > 0L) {
        return GeminiRowStatus("Resting until ${describeTime(restUntil)}", ChipKind.Warn, detail = failReason)
    }
    if (health != null && !healthOk && healthKind == PingKind.QUOTA) {
        return GeminiRowStatus("Limit reached", ChipKind.Bad, detail = failReason)
    }
    if (health == null) {
        return GeminiRowStatus("Not tested", ChipKind.Neutral)
    }
    if (healthOk) {
        return GeminiRowStatus(
            "Working",
            ChipKind.Ok,
            working = true,
            detail = if (healthPartial) cleanNote else null,
        )
    }
    return GeminiRowStatus("Failed", ChipKind.Bad, detail = failReason)
}

private fun geminiSummaryLine(working: Int, total: Int): String {
    if (total == 0) return "No accounts yet."
    val accountWord = if (total == 1) "account" else "accounts"
    val verb = if (working == 1) "has" else "have"
    return "$working of $total $accountWord $verb a working key"
}

private fun startGeminiKeyTest(
    settings: ModelsFacade,
    keyId: String,
    mainHandler: Handler,
    testingMap: MutableMap<String, String>,
) {
    testingMap[keyId] = "Testing…"
    settings.testKeyAsync(
        Provider.GEMINI,
        keyId,
        everyFree = false,
        progress = { msg ->
            if (msg.isNotEmpty()) {
                mainHandler.post { testingMap[keyId] = msg }
            }
        },
        done = {
            mainHandler.post {
                val health = settings.keyHealth(Provider.GEMINI, keyId)
                if (health != null && health.ok) {
                    settings.wakeKey(Provider.GEMINI, keyId)
                }
                testingMap.remove(keyId)
            }
        },
    )
}

private fun saveAndTestGeminiKey(
    vm: JarvisViewModel,
    settings: ModelsFacade,
    rowEmail: String?,
    existingKeyId: String?,
    rawSecret: String,
    mainHandler: Handler,
    testingMap: MutableMap<String, String>,
): String? {
    val secret = rawSecret.trim()
    if (secret.isEmpty()) return "Paste a key first."
    val existingEntry = existingKeyId?.let { id -> settings.keyEntries(Provider.GEMINI).firstOrNull { it.id == id } }
    val savedId: String
    if (existingEntry != null) {
        settings.setKeySecret(Provider.GEMINI, existingEntry.id, secret)
        savedId = existingEntry.id
    } else {
        if (!settings.canAddKey(Provider.GEMINI)) {
            return "All $MAX_KEYS key slots are full. Remove an unused key first."
        }
        val cleanEmail = rowEmail?.trim()?.lowercase()?.takeIf { GeminiLinks.isEmail(it) }
        val label = cleanEmail ?: "Gemini key"
        val currentActive = settings.activeKey(Provider.GEMINI)
        val shouldActivate = currentActive == null || settings.keyValue(Provider.GEMINI, currentActive.id) == null
        val created = settings.addKey(
            Provider.GEMINI,
            label = label,
            secret = secret,
            page = PageTweak(email = cleanEmail),
            activate = shouldActivate,
        )
        savedId = created.id
    }
    val currentActive = settings.activeKey(Provider.GEMINI)
    if (currentActive != null && currentActive.id != savedId) {
        val activeHealth = settings.keyHealth(Provider.GEMINI, currentActive.id)
        val activeRest = settings.keyRestUntil(Provider.GEMINI, currentActive.id)
        if ((activeHealth != null && !activeHealth.ok) || activeRest > 0L) {
            settings.useKey(Provider.GEMINI, savedId)
        }
    }
    vm.onKeyChanged(Provider.GEMINI)
    startGeminiKeyTest(settings, savedId, mainHandler, testingMap)
    return null
}

/** 145/40.140 Content-sized pill button that wraps cleanly when an email address is long. */
@Composable
private fun ContentActionButton(
    label: String,
    primary: Boolean = false,
    tone: LivingTone = LivingTone.NEUTRAL,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val look = LocalLook.current
    val colour = when (tone) {
        LivingTone.GO -> look.go
        LivingTone.MOVE -> look.move
        LivingTone.DESTRUCTIVE -> look.warn
        LivingTone.NEUTRAL -> if (primary) look.go else look.text
    }
    val shape = RoundedCornerShape(12.dp)
    val bg = when {
        !enabled -> look.muted.copy(alpha = 0.14f)
        primary -> colour
        else -> look.card
    }
    val borderColor = when {
        !enabled -> look.line
        primary -> colour
        tone == LivingTone.NEUTRAL -> look.line
        else -> colour.copy(alpha = 0.55f)
    }
    val fg = when {
        !enabled -> look.muted
        primary -> when (tone) {
            LivingTone.MOVE -> look.onMove
            LivingTone.DESTRUCTIVE -> look.onWarn
            LivingTone.NEUTRAL, LivingTone.GO -> look.onGo
        }
        tone == LivingTone.NEUTRAL -> look.text
        else -> colour
    }
    Row(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .let { if (enabled) it.clickable(role = Role.Button, onClickLabel = label, onClick = onClick) else it }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = LivingType.body.copy(fontSize = 14.sp, fontWeight = if (primary && enabled) FontWeight.Medium else FontWeight.Normal),
            color = fg,
        )
    }
}

/**
 * 145/40.140 One table-like block at the top of the Gemini tab on API keys: one row per account (bucket = email),
 * full readable email, plain-word status, last 4 characters of the key, content-sized actions, clipboard offer
 * after returning from AI Studio (never pasted without a tap), and unlabelled stored keys shown as "Email not set".
 * Everything else on the Gemini tab sits below, collapsed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun GeminiAccountsKeyPanel(vm: JarvisViewModel, tabs: @Composable () -> Unit) {
    val look = LocalLook.current
    val context = LocalContext.current
    val settings = vm.jarvis.app.models.live()
    val choices = vm.jarvis.app.choices.live()
    val clock = vm.jarvis.agent.clock
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val emails = choices.googleEmails()
    val entries = settings.keyEntries(Provider.GEMINI)
    val rows = buildGeminiRows(emails, entries)
    val statuses = rows.associate { row ->
        val entry = row.entry
        val secret = entry?.let { settings.keyValue(Provider.GEMINI, it.id) }
        row.rowKey to geminiRowStatus(settings, entry, secret, clock::describe)
    }
    val workingCount = statuses.values.count { it.working }
    val failedAccountLines = rows.mapNotNull { row ->
        if (row.entry == null) return@mapNotNull null
        val status = statuses[row.rowKey] ?: return@mapNotNull null
        if (status.working || status.label == "No key yet" || status.label == "Not tested") return@mapNotNull null
        if (status.chipKind != ChipKind.Bad && status.detail.isNullOrBlank()) return@mapNotNull null
        val who = row.email ?: "Email not set"
        val why = status.detail ?: status.label
        "$who: $why"
    }

    val testingMap = remember { mutableStateMapOf<String, String>() }
    var actionError by remember { mutableStateOf<String?>(null) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var assignKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerTargetKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var pickerError by remember { mutableStateOf<String?>(null) }
    var pasteTarget by remember { mutableStateOf<PasteTarget?>(null) }
    var removeTarget by remember { mutableStateOf<GeminiAccountRow?>(null) }
    var showMoreDetails by rememberSaveable { mutableStateOf(false) }

    // Returning from AI Studio: offer the clipboard key for that email; never paste without a tap.
    var pendingStudioEmail by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingStudioKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingStudioLeftAt by rememberSaveable { mutableStateOf(0L) }
    var pendingClipboardKey by remember { mutableStateOf<String?>(null) }
    var resumeTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(resumeTick, pendingStudioLeftAt) {
        if (resumeTick == 0 || pendingStudioLeftAt == 0L) return@LaunchedEffect
        if (AndroidPlatform.paymentOn(context)) {
            pendingClipboardKey = null
            return@LaunchedEffect
        }
        var found: String? = null
        for (waitMs in longArrayOf(200L, 500L)) {
            delay(waitMs)
            val clip = clipboardText(context)
            if (clip != null && isGeminiKeyLike(clip)) {
                found = clip
                break
            }
        }
        val candidate = found
        if (candidate != null) {
            val targetKeyId = pendingStudioKeyId
            val targetEmail = pendingStudioEmail
            val matchedEntry = if (targetKeyId != null) {
                settings.keyEntries(Provider.GEMINI).firstOrNull { it.id == targetKeyId }
            } else if (targetEmail != null) {
                settings.keyEntries(Provider.GEMINI).firstOrNull {
                    it.page.email?.trim()?.lowercase() == targetEmail.trim().lowercase()
                }
            } else {
                null
            }
            val currentSecret = matchedEntry?.let { settings.keyValue(Provider.GEMINI, it.id) }
            pendingClipboardKey = if (candidate == currentSecret) null else candidate
        }
    }

    val accountPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val targetKeyId = pickerTargetKeyId
        pickerTargetKeyId = null
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val picked = result.data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)?.trim()?.lowercase()
        if (picked.isNullOrBlank() || !GeminiLinks.isEmail(picked)) {
            pickerError = "No Google email was returned. Type it instead."
            return@rememberLauncherForActivityResult
        }
        pickerError = null
        choices.addGoogleEmail(picked)
        if (targetKeyId != null) {
            val existing = settings.keyEntries(Provider.GEMINI).firstOrNull { it.id == targetKeyId }
            if (existing != null) {
                val existingUrl = existing.page.url
                settings.setPageTweak(Provider.GEMINI, existing.id, PageTweak(email = picked, url = existingUrl))
            }
            assignKeyId = null
        } else {
            showAddDialog = false
        }
    }

    fun launchAccountChooser(forKeyId: String?) {
        pickerTargetKeyId = forKeyId
        pickerError = null
        val intent = AccountManager.newChooseAccountIntent(
            null,
            null,
            arrayOf("com.google"),
            null,
            null,
            null,
            null,
        )
        try {
            accountPicker.launch(intent)
        } catch (_: ActivityNotFoundException) {
            pickerTargetKeyId = null
            pickerError = "Could not open the Google account picker. Type the email instead."
        } catch (_: Exception) {
            pickerTargetKeyId = null
            pickerError = "Could not open the Google account picker. Type the email instead."
        }
    }

    Block("Model keys") {
        tabs()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Gemini", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = look.text)
                Text(
                    geminiSummaryLine(workingCount, rows.size),
                    fontSize = 14.sp,
                    color = if (workingCount > 0) look.go else look.muted,
                )
            }
            ContentActionButton("Add an account", primary = true, tone = LivingTone.GO) {
                pickerError = null
                showAddDialog = true
            }
        }

        pickerError?.let { Hint(it, look.amber) }
        actionError?.let { Hint(it, look.red) }
        if (failedAccountLines.isNotEmpty()) {
            Hint(failedAccountLines.joinToString("\n"), look.red)
        }

        val clipKey = pendingClipboardKey
        if (clipKey != null) {
            val offerEmail = pendingStudioEmail
            val offerWho = offerEmail ?: "Email not set"
            BlockDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(look.go.copy(alpha = 0.08f))
                    .border(1.dp, look.go.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    "Paste this key for $offerWho? (…${clipKey.takeLast(4)})",
                    color = look.text,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ContentActionButton("Paste key", primary = true, tone = LivingTone.GO) {
                        val targetKeyId = pendingStudioKeyId ?: offerEmail?.let { em ->
                            settings.keyEntries(Provider.GEMINI).firstOrNull {
                                it.page.email?.trim()?.lowercase() == em.trim().lowercase()
                            }?.id
                        }
                        val err = saveAndTestGeminiKey(
                            vm = vm,
                            settings = settings,
                            rowEmail = offerEmail,
                            existingKeyId = targetKeyId,
                            rawSecret = clipKey,
                            mainHandler = mainHandler,
                            testingMap = testingMap,
                        )
                        actionError = err
                        if (err == null) {
                            pendingClipboardKey = null
                            pendingStudioLeftAt = 0L
                            pendingStudioEmail = null
                            pendingStudioKeyId = null
                        }
                    }
                    ContentActionButton("Not now") {
                        pendingClipboardKey = null
                        pendingStudioLeftAt = 0L
                        pendingStudioEmail = null
                        pendingStudioKeyId = null
                    }
                }
            }
        }

        if (rows.isEmpty()) {
            BlockDivider()
            Hint("No accounts yet. Tap Add an account to choose a Google account or type an email.")
        } else {
            rows.forEach { row ->
                BlockDivider()
                val entry = row.entry
                val email = row.email
                val who = email ?: "Email not set"
                val secret = entry?.let { settings.keyValue(Provider.GEMINI, it.id) }
                val hasKey = entry != null && !secret.isNullOrBlank()
                val status = statuses[row.rowKey] ?: GeminiRowStatus("No key yet", ChipKind.Warn)
                val testingText = entry?.let { testingMap[it.id] }
                val detailText = testingText ?: status.detail

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                who,
                                color = if (email != null) look.text else look.amber,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                            if (hasKey && secret != null) {
                                Text(
                                    "Key …${secret.takeLast(4)}",
                                    color = look.muted,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                        Chip(status.label, status.chipKind)
                    }
                    if (!detailText.isNullOrBlank()) {
                        Hint(detailText, if (testingText != null) look.muted else look.amber)
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ContentActionButton("Get key", tone = LivingTone.MOVE) {
                            val tweak = entry?.page ?: PageTweak(email = email)
                            val url = ProviderLinks.keysPage(Provider.GEMINI, tweak, email)
                            pendingStudioEmail = email
                            pendingStudioKeyId = entry?.id
                            pendingStudioLeftAt = System.currentTimeMillis()
                            pendingClipboardKey = null
                            GeminiHandOff.openInBrowser(context, url)
                        }
                        if (!hasKey) {
                            ContentActionButton("Paste key", primary = false, tone = LivingTone.GO) {
                                actionError = null
                                pasteTarget = PasteTarget(email = email, keyId = entry?.id, hasExistingKey = false)
                            }
                        } else if (entry != null) {
                            val newKeyLabel = if (email != null) "New key for $email" else "New key (email not set)"
                            ContentActionButton(newKeyLabel, tone = LivingTone.NEUTRAL) {
                                actionError = null
                                pasteTarget = PasteTarget(email = email, keyId = entry.id, hasExistingKey = true)
                            }
                            ContentActionButton(
                                if (testingText == null) "Test" else "Testing…",
                                enabled = testingText == null,
                            ) {
                                actionError = null
                                startGeminiKeyTest(settings, entry.id, mainHandler, testingMap)
                            }
                            ContentActionButton("Remove", tone = LivingTone.DESTRUCTIVE) {
                                removeTarget = row
                            }
                        }
                        if (email == null && entry != null) {
                            ContentActionButton("Set email", tone = LivingTone.GO) {
                                pickerError = null
                                assignKeyId = entry.id
                            }
                        }
                    }
                }
            }
        }

        if (!settings.canAddKey(Provider.GEMINI)) {
            BlockDivider()
            Hint("Up to $MAX_KEYS Gemini keys can be stored at once. Remove an unused key to add another.")
        }
    }

    // Everything else on the Gemini tab lives below, collapsed by default.
    Group {
        PrefRow(
            "Other Gemini details",
            if (showMoreDetails) "Hide extra details, model tests and billing link" else "Model test details, voice note and billing tier",
            onClick = { showMoreDetails = !showMoreDetails },
            last = true,
        ) {
            Text(if (showMoreDetails) "Hide ▴" else "Show ▾", color = look.muted, fontSize = 13.sp)
        }
    }
    if (showMoreDetails) {
        GeminiOtherDetails(vm)
    }

    if (showAddDialog) {
        AddGeminiAccountDialog(
            pickerError = pickerError,
            onChooseFromPhone = { launchAccountChooser(forKeyId = null) },
            onAddTyped = { typed ->
                if (choices.addGoogleEmail(typed)) {
                    pickerError = null
                    showAddDialog = false
                } else {
                    pickerError = "That does not look like an email address."
                }
            },
            onDismiss = {
                pickerError = null
                showAddDialog = false
            },
        )
    }

    val currentAssignId = assignKeyId
    if (currentAssignId != null) {
        AssignGeminiEmailDialog(
            knownEmails = emails,
            pickerError = pickerError,
            onChooseFromPhone = { launchAccountChooser(forKeyId = currentAssignId) },
            onAssign = { picked ->
                val clean = picked.trim().lowercase()
                if (!GeminiLinks.isEmail(clean)) {
                    pickerError = "That does not look like an email address."
                } else {
                    val existing = settings.keyEntries(Provider.GEMINI).firstOrNull { it.id == currentAssignId }
                    if (existing != null) {
                        val existingUrl = existing.page.url
                        choices.addGoogleEmail(clean)
                        settings.setPageTweak(Provider.GEMINI, existing.id, PageTweak(email = clean, url = existingUrl))
                    }
                    pickerError = null
                    assignKeyId = null
                }
            },
            onDismiss = {
                pickerError = null
                assignKeyId = null
            },
        )
    }

    val currentPasteTarget = pasteTarget
    if (currentPasteTarget != null) {
        PasteGeminiKeyDialog(
            target = currentPasteTarget,
            onSaveAndTest = { secret ->
                val err = saveAndTestGeminiKey(
                    vm = vm,
                    settings = settings,
                    rowEmail = currentPasteTarget.email,
                    existingKeyId = currentPasteTarget.keyId,
                    rawSecret = secret,
                    mainHandler = mainHandler,
                    testingMap = testingMap,
                )
                actionError = err
                if (err == null) {
                    if (currentPasteTarget.email == pendingStudioEmail) {
                        pendingClipboardKey = null
                        pendingStudioLeftAt = 0L
                        pendingStudioEmail = null
                        pendingStudioKeyId = null
                    }
                    pasteTarget = null
                }
                err
            },
            onDismiss = { pasteTarget = null },
        )
    }

    val currentRemove = removeTarget
    val currentRemoveEntry = currentRemove?.entry
    if (currentRemove != null && currentRemoveEntry != null) {
        val who = currentRemove.email ?: "Email not set"
        val last4 = settings.keyValue(Provider.GEMINI, currentRemoveEntry.id)?.takeLast(4)
        AlertDialog(
            onDismissRequest = { removeTarget = null },
            containerColor = look.sheet,
            titleContentColor = look.text,
            textContentColor = look.text,
            title = { Text("Remove key for $who?") },
            text = {
                Text(
                    buildString {
                        append("The key")
                        if (!last4.isNullOrBlank()) append(" (…$last4)")
                        append(" is deleted from this phone. Google keeps it until you delete it there.")
                        if (currentRemove.email != null) append(" Your account email stays in the list.")
                    },
                )
            },
            confirmButton = {
                AppButton("Remove", ButtonKind.Danger) {
                    testingMap.remove(currentRemoveEntry.id)
                    if (pendingStudioKeyId == currentRemoveEntry.id) {
                        pendingStudioKeyId = null
                        pendingClipboardKey = null
                    }
                    settings.removeKey(Provider.GEMINI, currentRemoveEntry.id)
                    vm.onKeyChanged(Provider.GEMINI)
                    removeTarget = null
                }
            },
            dismissButton = { AppButton("Cancel", ButtonKind.Text) { removeTarget = null } },
        )
    }
}

@Composable
private fun AddGeminiAccountDialog(
    pickerError: String?,
    onChooseFromPhone: () -> Unit,
    onAddTyped: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLook.current
    var typed by remember { mutableStateOf("") }
    val valid = typed.isBlank() || GeminiLinks.isEmail(typed)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = look.sheet,
        titleContentColor = look.text,
        textContentColor = look.text,
        title = { Text("Add an account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Choose a Google account on this phone, or type the email address.", color = look.muted, fontSize = 14.sp)
                ContentActionButton("Choose Google account", primary = true, tone = LivingTone.GO) {
                    onChooseFromPhone()
                }
                BlockDivider()
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = { Text("Or type the email") },
                    placeholder = { Text("you@gmail.com") },
                    singleLine = true,
                    isError = !valid,
                    colors = monolithFieldColors(),
                    shape = RoundedCornerShape(8.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) Hint("That does not look like an email address.", look.red)
                pickerError?.let { Hint(it, look.amber) }
            }
        },
        confirmButton = {
            AppButton("Add", ButtonKind.Done, enabled = typed.isNotBlank() && valid) {
                onAddTyped(typed.trim().lowercase())
            }
        },
        dismissButton = { AppButton("Cancel", ButtonKind.Text) { onDismiss() } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssignGeminiEmailDialog(
    knownEmails: List<String>,
    pickerError: String?,
    onChooseFromPhone: () -> Unit,
    onAssign: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLook.current
    var typed by remember { mutableStateOf("") }
    val valid = typed.isBlank() || GeminiLinks.isEmail(typed)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = look.sheet,
        titleContentColor = look.text,
        textContentColor = look.text,
        title = { Text("Set email for this key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ContentActionButton("Choose Google account", primary = true, tone = LivingTone.GO) {
                    onChooseFromPhone()
                }
                if (knownEmails.isNotEmpty()) {
                    Text("Or pick a saved email:", color = look.muted, fontSize = 13.sp)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        knownEmails.forEach { email ->
                            ContentActionButton(email) { onAssign(email) }
                        }
                    }
                }
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it },
                    label = { Text("Or type the email") },
                    placeholder = { Text("you@gmail.com") },
                    singleLine = true,
                    isError = !valid,
                    colors = monolithFieldColors(),
                    shape = RoundedCornerShape(8.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) Hint("That does not look like an email address.", look.red)
                pickerError?.let { Hint(it, look.amber) }
            }
        },
        confirmButton = {
            AppButton("Save", ButtonKind.Done, enabled = typed.isNotBlank() && valid) {
                onAssign(typed.trim().lowercase())
            }
        },
        dismissButton = { AppButton("Cancel", ButtonKind.Text) { onDismiss() } },
    )
}

@Composable
private fun PasteGeminiKeyDialog(
    target: PasteTarget,
    onSaveAndTest: (String) -> String?,
    onDismiss: () -> Unit,
) {
    val look = LocalLook.current
    val context = LocalContext.current
    val initial = remember(target) {
        clipboardText(context)?.takeIf { isGeminiKeyLike(it) }.orEmpty()
    }
    var typed by remember(target) { mutableStateOf(initial) }
    var show by remember(target) { mutableStateOf(false) }
    var error by remember(target) { mutableStateOf<String?>(null) }
    val who = target.email ?: "Email not set"
    val title = if (target.hasExistingKey) {
        if (target.email != null) "New key for ${target.email}" else "New key (email not set)"
    } else {
        "Paste key for $who"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = look.sheet,
        titleContentColor = look.text,
        textContentColor = look.text,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = it.trim(); error = null },
                    label = { Text("Paste the Gemini key here") },
                    placeholder = { Text(ProviderLinks.keyStart(Provider.GEMINI) + "...") },
                    singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    colors = monolithFieldColors(),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        AppButton(
                            if (typed.isEmpty()) "Paste" else if (show) "Hide" else "Show",
                            ButtonKind.Text,
                            compact = true,
                        ) {
                            if (typed.isEmpty()) clipboardText(context)?.let { typed = it; error = null }
                            else show = !show
                        }
                    },
                )
                if (typed.isNotBlank() && !ProviderLinks.looksRight(Provider.GEMINI, typed)) {
                    Hint("A Gemini key starts with ${ProviderLinks.keyStartHint(Provider.GEMINI)} — check you copied the right one.", look.amber)
                }
                error?.let { Hint(it, look.red) }
                Hint("Stored only on this phone, encrypted. Tested right after saving.")
            }
        },
        confirmButton = {
            AppButton("Save and test", ButtonKind.Done, enabled = typed.isNotBlank()) {
                error = onSaveAndTest(typed)
            }
        },
        dismissButton = { AppButton("Cancel", ButtonKind.Text) { onDismiss() } },
    )
}
