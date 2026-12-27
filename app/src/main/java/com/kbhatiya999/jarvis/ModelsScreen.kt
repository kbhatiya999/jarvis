package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.app.ModelsFacade
import com.kbhatiya999.jarvis.core.memory.FREE_DAILY_REQUESTS
import com.kbhatiya999.jarvis.core.memory.MAX_KEYS
import com.kbhatiya999.jarvis.core.memory.ModelCatalog
import dev.freellm.ModelRef
import com.kbhatiya999.jarvis.core.memory.ModelState
import com.kbhatiya999.jarvis.core.memory.PingResult
import com.kbhatiya999.jarvis.core.memory.ProviderLinks
import dev.freellm.Provider
import com.kbhatiya999.jarvis.core.memory.Ranked
import com.kbhatiya999.jarvis.core.memory.RoutingPolicy
import com.kbhatiya999.jarvis.core.memory.TaskClass
import com.kbhatiya999.jarvis.core.memory.Tier
import kotlinx.coroutines.launch
import dev.freellm.PingKind
import com.kbhatiya999.jarvis.living.LivingLook
import com.kbhatiya999.jarvis.living.LocalLook

private fun seconds(ms: Long) = "${ms / 1000}.${(ms % 1000) / 100} s"

/**
 * Models & keys. Models: every allowed model in the order Jarvis tries it, for quick requests and for deep ones; with automatic ranking (the default) that order follows
 * what the phone has seen of each model: tests and real requests. Keys: one card per provider with its status, the page that makes a key, and a test. Replaces Models,
 * Providers and Accounts and keys.
 */
@Composable
fun ModelsScreen(vm: JarvisViewModel) {
    val settings = vm.jarvis.app.models.live()
    var open by remember { mutableStateOf<ModelRef?>(null) }
    Page("Models", onBack = { vm.closeScreen() }) {
        ModelsTab(vm, onOpen = { open = it })
        Group("Related") {
            PrefRow("Allowed models", "${settings.chosen(TaskClass.LIGHT).size} for quick requests, ${settings.chosen(TaskClass.HEAVY).size} for deep", onClick = { vm.open("models-allowed", "models") })
            PrefRow("Usage", "The prompt of each call to a model and what it weighed", onClick = { vm.open("calls", "models") })
            PrefRow("API keys", "Manage provider API keys", onClick = { vm.open("accounts", "models") }, last = true) { KeysChip(settings) }
        }
    }
    open?.let { ModelSheet(vm, it) { open = null } }
}

@Composable
private fun ModelsTab(vm: JarvisViewModel, onOpen: (ModelRef) -> Unit) {
    val look = LocalLook.current
    val settings = vm.jarvis.app.models.live()
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<String?>(null) }
    val now = System.currentTimeMillis()
    // One tab per provider: "All" is the real order Jarvis tries them in, a provider's tab is just its models (the numbers stay the place in the whole order).
    var pick by rememberSaveable { mutableStateOf("all") }
    val sel = Provider.entries.firstOrNull { it.name == pick }
    Block("Models of") {
        ProviderTabs(sel, all = true, hasKey = { settings.key(it) != null }, greyedOut = { settings.providerGreyedOut(it) }) { pick = it?.name ?: "all" }
        if (sel != null && settings.providerGreyedOut(sel)) Hint(greyedWhy(settings), look.amber)
        if (sel != null && settings.key(sel) == null) Hint(if (sel.optional) "No ${sel.label} key. It is optional: add one in Accounts to use its models." else "No ${sel.label} key. Add one in Accounts.", look.amber)
    }
    if (sel == Provider.OPENROUTER || (sel == null && settings.freeHeldUntil(now) > 0)) FreeAllowanceCard(settings, clock::describe, now)
    if (sel == Provider.NVIDIA) NvidiaNoteCard()
    listOf(TaskClass.LIGHT to "Quick requests", TaskClass.HEAVY to "Deep requests").forEach { (c, title) ->
        val ranked = settings.ranked(c, now)
        val shown = ranked.filter { sel == null || it.ref.provider == sel }
        if (ranked.isEmpty()) {
            Block(title) { Hint("Nothing is allowed for this kind of request: the first suggested model is used. Choose under Allowed models.", look.amber) }
        } else if (shown.isEmpty()) {
            Block(title) { Hint("No ${sel?.label} model is allowed for this kind of request. Choose under Allowed models.") }
        } else {
            Group(title) {
                shown.forEachIndexed { i, r ->
                    val usable = r.state == ModelState.OK || r.state == ModelState.UNTESTED
                    PrefRow(
                        r.option?.label ?: r.ref.id, modelLine(r, clock::describe), onClick = { onOpen(r.ref) }, last = i == shown.lastIndex,
                        leading = { Text(r.position?.toString() ?: "–", color = if (usable) look.go else look.muted, fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp)) },
                    ) { modelChip(r, c, settings.autoRanking) }
                }
            }
        }
    }
    val lastTest = TaskClass.entries.flatMap { settings.ranked(it, now) }.mapNotNull { it.lastTestAt }.maxOrNull()
    Block("Test") {
        Hint(progress ?: (lastTest?.let { "Last test ${clock.describe(it)}. Runs again each night on Wi-Fi while charging." } ?: "Not tested yet. It tests each night on Wi-Fi while charging, or now."))
        AppButton(if (progress == null) "Test now" else "Testing…", enabled = progress == null) {
            progress = "Starting…"
            scope.launch { try { settings.testAllKeys { if (it.isNotEmpty()) progress = it } } finally { progress = null } }
        }
    }
}

private fun modelLine(r: Ranked, describe: (Long) -> String): String {
    val who = "${r.ref.provider.label} key"
    return when (r.state) {
        ModelState.OK -> listOfNotNull(who, r.typicalMs?.let { seconds(it) }, if (r.outOf > 0) "${r.answered} of ${r.outOf} answered" else null).joinToString(" · ")
        ModelState.UNTESTED -> "$who · not tested yet"
        ModelState.RESTING -> "$who · resting until ${describe(r.restUntil)}"
        ModelState.LIMIT -> "$who · the day's free requests are used up, back ${describe(r.restUntil)}"
        ModelState.FAILED -> "$who · failed its last test"
        ModelState.TOO_SMALL -> "$who · its limit on this plan is below Jarvis's requests"
        ModelState.NO_KEY -> "No ${r.ref.provider.label} key"
    }
}

@Composable
private fun modelChip(r: Ranked, c: TaskClass, auto: Boolean) {
    when {
        r.pinned -> Chip("Pinned", ChipKind.Neutral)
        r.state == ModelState.RESTING -> Chip("Resting", ChipKind.Warn)
        r.state == ModelState.LIMIT -> Chip("Free limit", ChipKind.Warn)
        r.state == ModelState.FAILED -> Chip("Failed", ChipKind.Bad)
        r.state == ModelState.TOO_SMALL -> Chip("Too small", ChipKind.Warn)
        r.state == ModelState.NO_KEY -> Chip("No key", ChipKind.Warn)
        auto && r.position == 1 && r.state == ModelState.OK -> Chip(if (c == TaskClass.LIGHT) "Fastest" else "First", ChipKind.Ok)
    }
    // A model in the curated list says so, unless the row has a problem to say: that matters more.
    val problem = r.state == ModelState.RESTING || r.state == ModelState.LIMIT || r.state == ModelState.FAILED || r.state == ModelState.TOO_SMALL || r.state == ModelState.NO_KEY
    if (r.option?.curated == true && !problem) Chip("Recommended", ChipKind.Ok)
}

/** Why a provider is greyed out: its free limit is small and shared by all its models, so ticking several only spreads the requests over models that stop together. */
private fun greyedWhy(settings: ModelsFacade) =
    "Its free models share one small allowance of ${settings.freeCap} requests a day, so ticking several only spreads requests over models that all stop together; Jarvis leaves it unticked."


/** What a model has done, why it stands where it does, and what you can do about it: pin it, exclude it, test it now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelSheet(vm: JarvisViewModel, ref: ModelRef, onClose: () -> Unit) {
    val settings = vm.jarvis.app.models.live()
    val clock = vm.jarvis.agent.clock
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    val look = LocalLook.current
    val stats = settings.modelStats(ref)
    val label = ModelCatalog.listed(settings.customModels).firstOrNull { it.ref == ref }?.label ?: ref.id
    ModalBottomSheet(onDismissRequest = onClose, containerColor = look.sheet, contentColor = look.text) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Block(label) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Chip("${ref.provider.label} key", ChipKind.Neutral)
                ModelCatalog.listed(settings.customModels).firstOrNull { it.ref == ref }?.let { Chip(if (it.tier == Tier.FREE) "Free" else if (it.tier == Tier.PAID) "Paid" else "Price not checked", if (it.tier == Tier.FREE) ChipKind.Ok else ChipKind.Warn) }
                if (ModelCatalog.defaults.firstOrNull { it.ref == ref }?.curated == true) Chip("Recommended", ChipKind.Ok)
            }
            TaskClass.entries.forEach { c ->
                val r = settings.ranked(c, System.currentTimeMillis()).firstOrNull { it.ref == ref } ?: return@forEach
                Hint((if (c == TaskClass.LIGHT) "Quick requests: " else "Deep requests: ") + why(r, c, settings.pinned(c) == ref, clock::describe))
            }
            }
            val tests = stats.outcomes.filter { it.test }.takeLast(3).reversed()
            val lastPing = settings.activeKey(ref.provider)?.let { k -> settings.pingResults(ref.provider, k.id).firstOrNull { it.model == ref.id } }
            if (tests.isEmpty() && lastPing == null) Block("Tests") { Hint("Not tested yet.") } else Group("Tests") {
                if (lastPing != null && !lastPing.ok) {
                    GroupNote("Last test failed: ${com.kbhatiya999.jarvis.core.memory.KeyPing.plainReason(lastPing)}", look.amber)
                }
                tests.forEachIndexed { i, t ->
                    PrefRow("Tool call and answer", clock.describe(t.at) + (if (t.ms > 0) " · ${seconds(t.ms)}" else ""), last = i == tests.lastIndex) {
                        Chip(if (t.ok) "Passed" else when (t.kind) { dev.freellm.PingKind.QUOTA -> "Limit"; dev.freellm.PingKind.BUSY -> "Busy"; dev.freellm.PingKind.KEY -> "Key"; else -> "Failed" }, if (t.ok) ChipKind.Ok else ChipKind.Warn)
                    }
                }
            }
            Group("Real requests") {
                PrefRow("Answered", if (stats.outOf == 0) "None yet" else "${stats.answered} of the last ${stats.outOf}")
                PrefRow("Typical time", stats.typicalMs?.let { seconds(it) } ?: "Not known yet")
                PrefSwitch("Pin for quick requests", "Tried first when it may run", settings.pinned(TaskClass.LIGHT) == ref) { settings.setPinned(TaskClass.LIGHT, if (it) ref else null) }
                PrefSwitch("Pin for deep requests", "Tried first when it may run", settings.pinned(TaskClass.HEAVY) == ref, last = true) { settings.setPinned(TaskClass.HEAVY, if (it) ref else null) }
            }
            Block {
                AppButton(if (testing) "Testing…" else "Test now", enabled = !testing) { testing = true; scope.launch { try { settings.testModel(ref) } finally { testing = false } } }
                AppButton("Exclude from both lists", ButtonKind.Danger) {
                    settings.setChecked(TaskClass.LIGHT, ref, false); settings.setChecked(TaskClass.HEAVY, ref, false); settings.setPinned(TaskClass.LIGHT, null.takeIf { settings.pinned(TaskClass.LIGHT) == ref }); onClose()
                }
            }
        }
    }
}

private fun why(r: Ranked, c: TaskClass, pinned: Boolean, describe: (Long) -> String): String = when {
    r.state == ModelState.NO_KEY -> "held back: no working ${r.ref.provider.label} key."
    r.state == ModelState.RESTING -> "resting until ${describe(r.restUntil)} after a failure. One answer or a passing test ends the rest."
    r.state == ModelState.LIMIT -> "held back: OpenRouter's free requests for today are used up (the limit is for the whole account, so every free model waits). They are back ${describe(r.restUntil)}; its paid models are not affected."
    r.state == ModelState.FAILED -> "held back: it failed its last test for a reason about the model. A passing test brings it back."
    r.state == ModelState.TOO_SMALL -> "held back: it refused a request as too large for its limit on this plan (Jarvis sends about 6,000 tokens or more each time). It is tried again in a week; a passing test does not lift this, a real answer does."
    pinned -> "you pinned it, so it is tried first."
    r.position == 1 -> if (c == TaskClass.LIGHT) "first: of the models that may run it is the quickest." else "first: of the models that may run it is the most capable."
    r.state == ModelState.UNTESTED -> "not tested yet, so it follows the ones that answered."
    else -> "number ${r.position} of those that may run."
}

// ---- keys

/**
 * Keys, one provider at a time: a tab per provider (a dot says how its key is doing), and under it one panel in a fixed order: a status card with the one thing to do next (add a
 * key, or test it, with the rest under "More"), the website that makes keys as a real button, what the last test found per model, the other keys saved, and the provider's settings.
 */
@Composable
internal fun KeysTab(vm: JarvisViewModel) {
    val look = LocalLook.current
    val settings = vm.jarvis.app.models.live()
    var pick by rememberSaveable { mutableStateOf(Provider.GEMINI.name) }
    val sel = Provider.entries.firstOrNull { it.name == pick } ?: Provider.GEMINI
    val tabs: @Composable () -> Unit = {
        ProviderTabs(sel, all = false, hasKey = { settings.key(it) != null }, dot = { keyDot(settings, it, look) }, greyedOut = { settings.providerGreyedOut(it) }) { pick = (it ?: Provider.GEMINI).name }
    }
    if (sel == Provider.GEMINI) {
        GeminiAccountsKeyPanel(vm, tabs)
    } else {
        KeyPanel(vm, sel, tabs)
    }
}

/** 145/40.140 Everything else that used to sit on the Gemini tab, shown below the accounts table once expanded. */
@Composable
internal fun GeminiOtherDetails(vm: JarvisViewModel) {
    val look = LocalLook.current
    val settings = vm.jarvis.app.models.live()
    val choices = vm.jarvis.app.choices.live()
    val p = Provider.GEMINI
    val active = settings.activeKey(p)
    val entries = settings.keyEntries(p)
    val health = active?.let { settings.keyHealth(p, it.id) }
    val activeSecret = settings.key(p)
    val hasKey = active != null && activeSecret != null
    val activeEmail = active?.page?.email
    val activeWho = activeEmail ?: "Email not set"
    val newKeyLabel = if (activeEmail != null) "New key for $activeEmail" else "New key (email not set)"
    var editing by remember(p) { mutableStateOf<String?>(null) }
    var testing by remember(p) { mutableStateOf<String?>(null) }
    var menu by remember(p) { mutableStateOf(false) }
    var confirmRemove by remember(p) { mutableStateOf(false) }

    Block("Active key details") {
        if (hasKey && active != null) {
            val activeLabel = active.label
            val last4 = activeSecret?.takeLast(4).orEmpty()
            Text("“$activeLabel” · …$last4", color = look.muted, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            val healthOk = health?.ok == true
            Text(healthLine(p, health), color = if (health == null) look.muted else if (healthOk) look.go else look.red, fontSize = 14.sp)
            testing?.let { Text(it, color = look.muted, fontSize = 13.sp) }
            val pings = settings.pingResults(p, active.id)
            if (pings.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    pings.forEach { r ->
                        val ok = r.ok
                        val model = r.model
                        val line = if (ok) "✓ $model: answered" else "✗ $model: ${com.kbhatiya999.jarvis.core.memory.KeyPing.plainReason(r)}"
                        Text(line, color = if (ok) look.go else look.amber, fontSize = 13.sp)
                    }
                }
            }
            vm.voiceUnavailableReason?.let { Text("Voice: $it", color = look.amber, fontSize = 13.sp) }
            GoogleUserPicker(vm, choices, settings, active.id)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton(if (testing == null) "Test key" else "Testing…", ButtonKind.Primary, enabled = testing == null) {
                    testing = "Starting…"; settings.testKeyAsync(p, active.id, false, { if (it.isNotEmpty()) testing = it }) { testing = null }
                }
                Box {
                    AppButton("More ▾", ButtonKind.Secondary) { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text(newKeyLabel) }, onClick = { menu = false; editing = "replace" })
                        DropdownMenuItem(text = { Text(if (settings.canAddKey(p)) "Add a key from another account" else "Add another key (all $MAX_KEYS are used)") }, enabled = settings.canAddKey(p), onClick = { menu = false; editing = "add" })
                        if (entries.size > 1) {
                            entries.filter { it.id != active.id }.forEach { o -> DropdownMenuItem(text = { Text("Same account as “${o.label}”") }, onClick = { menu = false; settings.setKeySameAs(p, active.id, o.id) }) }
                            if (settings.keySameAs(p, active.id) != null) DropdownMenuItem(text = { Text("Not the same account as another key") }, onClick = { menu = false; settings.setKeySameAs(p, active.id, null) })
                        }
                        if (entries.size > 1 || p.optional) DropdownMenuItem(text = { Text("Remove key for $activeWho", color = look.red) }, onClick = { menu = false; confirmRemove = true })
                    }
                }
            }
        } else {
            Text("Jarvis needs a Gemini key.", color = look.muted, fontSize = 14.sp)
        }
        if (hasKey && entries.size < MAX_KEYS) Hint("Up to $MAX_KEYS keys, one per account: Jarvis uses the one with most room. Two keys from the same account share its limits and add nothing (More ▾ says so).")
        if (editing == null) KeyPageButton(p, settings, label = if (hasKey) "Manage your Gemini API keys" else "Create an API key")
        StudioProjectsButton(settings)
    }
    if (editing != null) KeyForm(vm, p, adding = editing == "add", hasKey = hasKey, count = entries.size, replaceTitle = newKeyLabel) { editing = null }

    if (entries.size > 1) {
        Group("Keys saved (${entries.size} of $MAX_KEYS)") {
            entries.forEachIndexed { i, k ->
                val inUse = k.id == active?.id
                val rest = settings.keyRestUntil(p, k.id)
                val last4 = settings.keyValue(p, k.id)?.let { "…${it.takeLast(4)}" } ?: "No key"
                val same = entries.firstOrNull { it.id != k.id && settings.keyGroup(p, it.id) == settings.keyGroup(p, k.id) }?.let { " · same account as “${it.label}”: one allowance" } ?: ""
                val display = k.page.email ?: "Email not set"
                PrefRow(
                    display, (if (rest > 0) "$last4 · out of limit until ${vm.jarvis.agent.clock.describe(rest)}" else last4) + same,
                    onClick = if (inUse) null else ({ settings.wakeKey(p, k.id); settings.useKey(p, k.id); vm.onKeyChanged(p) }), last = i == entries.lastIndex,
                ) {
                    if (inUse) Chip("In use", ChipKind.Ok) else if (rest > 0) Chip("Resting", ChipKind.Warn) else Text("Use", color = look.go, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (confirmRemove && active != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmRemove = false },
        containerColor = look.sheet,
        titleContentColor = look.text,
        textContentColor = look.text,
        title = { Text("Remove key for $activeWho?") },
        text = { Text("The key is deleted from this phone. The provider keeps it until you delete it there.") },
        confirmButton = { AppButton("Remove", ButtonKind.Danger) { settings.removeKey(p, active.id); vm.onKeyChanged(p); confirmRemove = false } },
        dismissButton = { AppButton("Cancel", ButtonKind.Text) { confirmRemove = false } },
    )
}

/** The colour of the dot on a provider's tab: how its key is doing as far as is known, or none when there is no key or it was never tested. */
private fun keyDot(settings: ModelsFacade, p: Provider, look: LivingLook): androidx.compose.ui.graphics.Color? {
    val key = settings.activeKey(p) ?: return null
    val h = settings.keyHealth(p, key.id) ?: return null
    return if (!h.ok) look.red else if (h.partial) look.amber else look.go
}

@Composable
private fun KeyPanel(vm: JarvisViewModel, p: Provider, tabs: @Composable () -> Unit) {
    val look = LocalLook.current
    val settings = vm.jarvis.app.models.live()
    val choices = vm.jarvis.app.choices.live()
    val active = settings.activeKey(p)
    val entries = settings.keyEntries(p)
    val health = active?.let { settings.keyHealth(p, it.id) }
    val hasKey = active != null && settings.key(p) != null
    var editing by remember(p) { mutableStateOf<String?>(null) } // "replace" or "add"
    var testing by remember(p) { mutableStateOf<String?>(null) }
    var menu by remember(p) { mutableStateOf(false) }
    var confirmRemove by remember(p) { mutableStateOf(false) }

    // 1. Where this key stands, and the one thing to do next (37/2.7: the provider tabs, the status, the page that makes keys and the notes are one block; adding a key is the playbook under it).
    Block("Model keys") {
        tabs()
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(p.label, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = look.text)
            if (p.optional) Chip("Optional", ChipKind.Neutral)
            Spacer(Modifier.weight(1f))
            if (hasKey) KeyStatusChip(health) else Chip("No key", ChipKind.Warn)
        }
        if (hasKey && active != null) {
            Text("“${active.label}” · …${settings.key(p)!!.takeLast(4)}", color = look.muted, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            Text(healthLine(p, health), color = if (health == null) look.muted else if (health.ok) look.go else look.red, fontSize = 14.sp)
            testing?.let { Text(it, color = look.muted, fontSize = 13.sp) }
            // W19: show what the last key test found for each model, with plain failure reasons.
            val pings = settings.pingResults(p, active.id)
            if (pings.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    pings.forEach { r ->
                        val line = if (r.ok) "✓ ${r.model}: answered" else "✗ ${r.model}: ${com.kbhatiya999.jarvis.core.memory.KeyPing.plainReason(r)}"
                        Text(line, color = if (r.ok) look.go else look.amber, fontSize = 13.sp)
                    }
                }
            }
            // W21: say plainly when voice cannot run on this Gemini key (already formatted from typed error).
            if (p == Provider.GEMINI) {
                vm.voiceUnavailableReason?.let { Text("Voice: $it", color = look.amber, fontSize = 13.sp) }
            }
            // Gemini keys belong to a Google account: its user, from the emails given, is who the website button below opens as.
            if (p == Provider.GEMINI) GoogleUserPicker(vm, choices, settings, active.id)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                AppButton(if (testing == null) "Test key" else "Testing…", ButtonKind.Primary, enabled = testing == null) {
                    testing = "Starting…"; settings.testKeyAsync(p, active.id, false, { if (it.isNotEmpty()) testing = it }) { testing = null }
                }
                Box {
                    AppButton("More ▾", ButtonKind.Secondary) { menu = true }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Replace this key") }, onClick = { menu = false; editing = "replace" })
                        DropdownMenuItem(text = { Text(if (settings.canAddKey(p)) "Add a key from another account" else "Add another key (all $MAX_KEYS are used)") }, enabled = settings.canAddKey(p), onClick = { menu = false; editing = "add" })
                        // 20/3.4 keys of one account (one Google project, one Groq organisation) share one allowance and so add nothing: the owner's word groups them
                        if (entries.size > 1) {
                            entries.filter { it.id != active.id }.forEach { o -> DropdownMenuItem(text = { Text("Same account as “${o.label}”") }, onClick = { menu = false; settings.setKeySameAs(p, active.id, o.id) }) }
                            if (settings.keySameAs(p, active.id) != null) DropdownMenuItem(text = { Text("Not the same account as another key") }, onClick = { menu = false; settings.setKeySameAs(p, active.id, null) })
                        }
                        if (entries.size > 1 || p.optional) DropdownMenuItem(text = { Text("Remove this key", color = look.red) }, onClick = { menu = false; confirmRemove = true })
                    }
                }
            }
        } else {
            Text(if (p.optional) "Not added. Jarvis works without it." else "Jarvis needs a ${p.label} key.", color = look.muted, fontSize = 14.sp)
            if (editing == null) AppButton("Add a key", ButtonKind.Primary, compact = true) { editing = "replace" }
        }

        if (hasKey && entries.size < MAX_KEYS) Hint("Up to $MAX_KEYS keys, one per account: Jarvis uses the one with most room. Two keys from the same account share its limits and add nothing (More ▾ says so).")

        // 2. Adding or replacing, where the tap happened (the steps are the playbook under this block); else the website that makes keys.
        if (editing == null) KeyPageButton(p, settings, label = if (hasKey) "Manage your ${p.label} API keys" else "Create an API key")
        // 4. Gemini: the AI Studio projects page, with the key it belongs to.
        if (p == Provider.GEMINI) StudioProjectsButton(settings)
    }
    if (editing != null) KeyForm(vm, p, adding = editing == "add", hasKey = hasKey, count = entries.size) { editing = null }

    // 3. Other keys of this provider: which one is in use.
    if (entries.size > 1) {
        Group("Keys saved (${entries.size} of $MAX_KEYS)") {
            entries.forEachIndexed { i, k ->
                val inUse = k.id == active?.id
                val rest = settings.keyRestUntil(p, k.id)
                val last4 = settings.keyValue(p, k.id)?.let { "…${it.takeLast(4)}" } ?: "No key"
                val same = entries.firstOrNull { it.id != k.id && settings.keyGroup(p, it.id) == settings.keyGroup(p, k.id) }?.let { " · same account as “${it.label}”: one allowance" } ?: ""
                PrefRow(
                    k.label, (if (rest > 0) "$last4 · out of limit until ${vm.jarvis.agent.clock.describe(rest)}" else last4) + same,
                    onClick = if (inUse) null else ({ settings.wakeKey(p, k.id); settings.useKey(p, k.id); vm.onKeyChanged(p) }), last = i == entries.lastIndex,
                ) {
                    if (inUse) Chip("In use", ChipKind.Ok) else if (rest > 0) Chip("Resting", ChipKind.Warn) else Text("Use", color = look.go, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    // 4. This provider's account settings (no models here: the models, their tests and limits are on the Models page).
    if (p != Provider.GEMINI && hasKey) {
        Group("Privacy") {
            PrefSwitch(
                com.kbhatiya999.jarvis.domain.PrivacyPolicy.allowPrivateTitle(p.label),
                if (settings.allowPrivate(p)) com.kbhatiya999.jarvis.domain.PrivacyPolicy.ALLOW_PRIVATE_ON_SUMMARY
                else com.kbhatiya999.jarvis.domain.PrivacyPolicy.ALLOW_PRIVATE_OFF_SUMMARY,
                settings.allowPrivate(p),
                last = true,
            ) { settings.setAllowPrivate(p, it) }
        }
    }

    if (confirmRemove && active != null) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmRemove = false },
        containerColor = look.sheet,
        titleContentColor = look.text,
        textContentColor = look.text,
        title = { Text("Remove ${active.label}?") },
        text = { Text("The key is deleted from this phone. The provider keeps it until you delete it there.") },
        confirmButton = { AppButton("Remove", ButtonKind.Danger) { settings.removeKey(p, active.id); vm.onKeyChanged(p); confirmRemove = false } },
        dismissButton = { AppButton("Cancel", ButtonKind.Text) { confirmRemove = false } },
    )
}

/** Add, replace or add another key: the steps on the provider's site (numbered), the button that opens it, then the key to paste, and Save. */
@Composable
private fun KeyForm(vm: JarvisViewModel, p: Provider, adding: Boolean, hasKey: Boolean, count: Int, replaceTitle: String? = null, onDone: () -> Unit) {
    val settings = vm.jarvis.app.models.live()
    val context = androidx.compose.ui.platform.LocalContext.current
    var typed by remember(p) { mutableStateOf("") }
    var name by remember(p) { mutableStateOf("") }
    var show by remember(p) { mutableStateOf(false) }
    run {
        KeyPlaybook(
            p, key = "key-form-${p.name}-$adding", saveLabel = "Save key", canSave = typed.isNotBlank(),
            title = if (adding) "Add another ${p.label} key" else if (hasKey) (replaceTitle ?: "Replace the ${p.label} key") else "Add a ${p.label} key", onCancel = onDone,
            onSave = {
                val active = settings.activeKey(p)
                if (adding) settings.addKey(p, name.ifBlank { "${p.label} key ${count + 1}" }, typed.trim()) else if (active != null) settings.setKeySecret(p, active.id, typed.trim()) else settings.addKey(p, "${p.label} key", typed.trim())
                settings.keySaved(p); vm.onKeyChanged(p); onDone()
            },
            first = { KeyPageButton(p, settings, label = "Create an API key") },
            paste = {
                val look = LocalLook.current
                if (adding) OutlinedTextField(name, { name = it }, label = { Text("Name for this key") }, singleLine = true, colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    typed, { typed = it.trim() }, label = { Text("Paste the ${p.label} key here") }, placeholder = { Text(ProviderLinks.keyStart(p) + "...") }, singleLine = true,
                    visualTransformation = if (show) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth(),
                    colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp),
                    // One button that changes with the field: Paste while it is empty, then Show or Hide.
                    trailingIcon = { AppButton(if (typed.isEmpty()) "Paste" else if (show) "Hide" else "Show", ButtonKind.Text, compact = true) { if (typed.isEmpty()) clipboardText(context)?.let { typed = it } else show = !show } },
                )
                if (typed.isNotBlank() && !ProviderLinks.looksRight(p, typed)) Hint("A ${p.label} key starts with ${ProviderLinks.keyStartHint(p)} — check you copied the right one.", look.amber)
                Hint("Stored only on this phone, encrypted.")
            },
        )
    }
}


internal fun clipboardText(context: android.content.Context): String? =
    context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }

/** What one model did in the key test, as the chip on its row. */

/** What NVIDIA's free API is: a per-minute limit and no daily cap, for testing and evaluation (from reports of NVIDIA's limits, not read from NVIDIA's own pages). */
@Composable
private fun NvidiaNoteCard() {
    val look = LocalLook.current
    Block("NVIDIA free API") {
        Chip("About 40 a minute", ChipKind.Neutral)
        Text(
            "The limit is per minute for the whole account, with no published daily cap, so it suits Jarvis better than a daily allowance. NVIDIA's terms call the free API testing and evaluation. " +
                "Jarvis asks several times for each question, so a burst can be refused for a moment: it moves on to the next model.",
            color = look.muted, fontSize = 13.sp,
        )
    }
}

/**
 * OpenRouter's free models are one small allowance a day for the whole account (50 without credit, 1000 with $10 of credit), counted from midnight UTC. This says how much of it this
 * phone has spent, that looking around on its own and tests stop at half so the person's own requests keep the rest, and, once OpenRouter has refused, when it is back.
 */
@Composable
private fun FreeAllowanceCard(settings: ModelsFacade, describe: (Long) -> String, now: Long) {
    val look = LocalLook.current
    settings.live()
    if (settings.key(Provider.OPENROUTER) == null) return
    val held = settings.freeHeldUntil(now)
    val cap = settings.freeCap
    val used = settings.freeUsed(now)
    val left = settings.freeRemaining(now)
    Block("OpenRouter free requests today") {
        if (held > 0) Chip("Used up", ChipKind.Bad) else Chip("$left of $cap left", if (left < settings.freeReserve) ChipKind.Warn else ChipKind.Ok)
        LinearProgressIndicator(
            progress = { if (held > 0) 1f else (used.toFloat() / cap).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
            color = if (held > 0) look.red else if (left < settings.freeReserve) look.amber else look.go,
            trackColor = look.line,
        )
        Text(
            if (held > 0) "OpenRouter says the day's free requests are used up. The free models are back ${describe(held)}. Gemini, Groq and OpenRouter's paid models keep working."
            else "This phone has spent $used of $cap today (the day starts at midnight UTC). Looking around on its own and tests stop using them when ${settings.freeReserve} are left, so your own requests keep them.",
            color = look.muted, fontSize = 13.sp,
        )
        if (cap <= FREE_DAILY_REQUESTS) ProviderLinks.creditsPage(Provider.OPENROUTER)?.let { WebButton(WebSite.OPENROUTER, "Credits page: the limit is 1000 a day once the account has \$10 of credit", it) }
    }
}

// ---- which models may be used

/** Every model, newest first within a provider, with a Quick and a Deep box each, and the names you added. Under automatic ranking these are the models it may choose from. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AllowedModelsScreen(vm: JarvisViewModel) {
    val look = LocalLook.current
    val settings = vm.jarvis.app.models.live()
    val listed = ModelCatalog.listed(settings.customModels)
    val decision = RoutingPolicy.providers(settings.routingSnapshot())
    var pick by rememberSaveable { mutableStateOf(Provider.GEMINI.name) }
    val p = Provider.entries.firstOrNull { it.name == pick } ?: Provider.GEMINI
    Page("Allowed models", onBack = { vm.closeScreen() }) {
        val options = listed.filter { it.provider == p }
        val blockedReason = decision.reasonFor(p)
        Block("Allowed models") {
            Text("Tick the models that may answer quick requests and deep ones. With automatic ranking Jarvis picks the best of the ticked ones; nothing unticked is ever used.", color = look.muted)
            ProviderTabs(p, all = false, hasKey = { settings.key(it) != null }, greyedOut = { settings.providerGreyedOut(it) }) { pick = (it ?: Provider.GEMINI).name }
            if (settings.providerGreyedOut(p)) Hint(greyedWhy(settings), look.amber)
            Hint(
                when {
                    settings.key(p) == null -> "No ${p.label} key${if (p.optional) " (optional)" else ""}: what is ticked here is not used until there is one."
                    blockedReason != null -> "Not used right now: $blockedReason."
                    else -> "${options.count { settings.isChecked(TaskClass.LIGHT, it.ref) }} ticked for quick requests, ${options.count { settings.isChecked(TaskClass.HEAVY, it.ref) }} for deep."
                },
            )
        }
        if (options.isNotEmpty()) Group(p.label) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                Text("Quick", fontSize = 13.sp, color = look.muted, modifier = Modifier.width(56.dp))
                Text("Deep", fontSize = 13.sp, color = look.muted, modifier = Modifier.width(56.dp))
            }
            if (p == Provider.NVIDIA) GroupNote("NVIDIA's list is its public model list. Whether each model calls tools on NVIDIA's endpoint is not checked here: the key test says which of these work.", look.amber)
            if (p == Provider.GROQ) GroupNote("Groq's own pages could not be read when this list was made: it is from reports of its free plan. The key test says which of these your key can really use.", look.amber)
            run {
                options.forEachIndexed { i, o ->
                    val test = settings.activeKey(o.provider)?.let { k -> settings.pingResults(o.provider, k.id).firstOrNull { it.model == o.id } }
                    PrefRow(
                        o.label, listOfNotNull(if (o.curated) "recommended" else null, if (o.preview) "preview" else null, when (o.tier) { Tier.FREE -> "free"; Tier.PAID -> "paid, never ticked unless you tick it"; Tier.UNKNOWN -> "price not checked" }, test?.let { if (it.ok) "✓ tested" else "✗ ${com.kbhatiya999.jarvis.core.memory.KeyPing.plainReason(it)}" }).joinToString(" · "),
                        last = i == options.lastIndex,
                    ) {
                        Checkbox(settings.isChecked(TaskClass.LIGHT, o.ref), { settings.setChecked(TaskClass.LIGHT, o.ref, it) }, Modifier.width(56.dp), colors = monolithCheckboxColors())
                        Checkbox(settings.isChecked(TaskClass.HEAVY, o.ref), { settings.setChecked(TaskClass.HEAVY, o.ref, it) }, Modifier.width(56.dp), colors = monolithCheckboxColors())
                    }
                }
            }
        }
        Block("Suggested lists") {
            TaskClass.entries.forEach { c -> if (settings.chosen(c).isEmpty()) Hint("Nothing is ticked for ${if (c == TaskClass.LIGHT) "quick" else "deep"} requests: the first suggested model is used.", look.amber) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppButton("Suggested quick", ButtonKind.Secondary, enabled = settings.hasOwnChoice(TaskClass.LIGHT)) { settings.resetChosen(TaskClass.LIGHT) }
                AppButton("Suggested deep", ButtonKind.Secondary, enabled = settings.hasOwnChoice(TaskClass.HEAVY)) { settings.resetChosen(TaskClass.HEAVY) }
            }
        }
        Block("Add my own ${p.label} model name") {
            Hint("For a model that is not in the list. The name is sent to the provider unchanged; if it is refused, Jarvis says so and uses the next model.")
            var typed by remember(p) { mutableStateOf("") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(typed, { typed = it }, label = { Text("${p.label} model id") }, singleLine = true, colors = monolithFieldColors(), shape = RoundedCornerShape(8.dp), modifier = Modifier.weight(1f))
                AppButton("Add", ButtonKind.Done, enabled = typed.isNotBlank()) { settings.addCustom(p, typed); typed = "" }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                settings.custom(p).forEach { id -> ChoiceChip("$id  ✕") { settings.removeCustom(p, id) } }
            }
        }
    }
}
