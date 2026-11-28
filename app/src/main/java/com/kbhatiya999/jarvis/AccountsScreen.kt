package com.kbhatiya999.jarvis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbhatiya999.jarvis.core.memory.GeminiLinks
import com.kbhatiya999.jarvis.core.memory.Memory
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.MemorySettings.KeyEntry
import com.kbhatiya999.jarvis.core.memory.MemorySettings.WebAccount
import com.kbhatiya999.jarvis.core.memory.PageTweak
import com.kbhatiya999.jarvis.core.memory.Provider
import com.kbhatiya999.jarvis.core.memory.ProviderLinks

private val CardBg = Color(0xFF161C2A)
private val Danger = Color(0xFFE57373)

/**
 * Settings, Accounts and keys: two separate things. **Google accounts** decide which email Gemini's web pages open as (the number after `/u/` in the address; one global
 * choice). **Keys** are what lets this phone call a model: each has a name you choose, a status that says whether it works, a test that asks every model, and, if you ever
 * need it, a small card to change which page its "make a key" button opens. A key does not depend on a Google account number.
 */
@Composable
fun AccountsScreen(vm: JarvisViewModel) = DetailPage(
    vm, "Accounts and keys",
    "Two separate things. A Google account only decides which email Gemini's pages open as. A key is what lets this phone call a model: it has a name, and the app tells you by that name when it fails. Keys stay on this phone, encrypted.",
) {
    GoogleAccounts(vm)
    KeysFor(vm, Provider.GEMINI)
    KeysFor(vm, Provider.GROQ)
    KeysFor(vm, Provider.OPENROUTER)
}

// ---- Google accounts (for Gemini's web pages only)

@Composable
private fun GoogleAccounts(vm: JarvisViewModel) {
    val settings = vm.jarvis.memory.settings.live()
    val accounts = settings.webAccounts()
    val active = settings.activeWebAccount()
    var editing by remember { mutableStateOf<String?>(null) } // an account id, or "new"
    var confirmRemove by remember { mutableStateOf<WebAccount?>(null) }

    Title("Google accounts for Gemini")
    Note("Used by every button that opens Gemini or AI Studio: connector, skill, chat, hand-off. The number is the one after /u/ in Gemini's address in your browser (0 is the first account signed in, 1 the second). Switching changes every link at once. It has nothing to do with API keys.")
    accounts.forEach { a ->
        Column(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${a.label}  ·  u/${a.number}", fontWeight = if (a.id == active.id) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                if (a.id == active.id) Chip("In use", ChipKind.Ok) else TextButton(onClick = { settings.switchWebAccount(a.id) }) { Text("Use") }
            }
            Row {
                TextButton(onClick = { editing = if (editing == a.id) null else a.id }) { Text(if (editing == a.id) "Close" else "Edit") }
                TextButton(enabled = accounts.size > 1, onClick = { confirmRemove = a }) { Text("Remove", color = if (accounts.size > 1) Danger else Color.Gray) }
            }
            if (editing == a.id) WebAccountForm(settings, a) { editing = null }
        }
    }
    OutlinedButton(onClick = { editing = if (editing == "new") null else "new" }) { Text(if (editing == "new") "Cancel" else "Add a Google account") }
    if (editing == "new") WebAccountForm(settings, null) { editing = null }

    confirmRemove?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${a.label}?") },
            text = { SelectionContainer { Text("Only its name and number are forgotten here. Nothing changes in your Google account, and no key is touched.") } },
            confirmButton = { TextButton(onClick = { confirmRemove = null; settings.removeWebAccount(a.id) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun WebAccountForm(settings: MemorySettings, existing: WebAccount?, done: () -> Unit) {
    var label by remember(existing?.id) { mutableStateOf(existing?.label ?: "") }
    var number by remember(existing?.id) { mutableStateOf(existing?.number ?: (0..GeminiLinks.MAX_ACCOUNT).firstOrNull { n -> settings.webAccounts().none { it.number == n } } ?: 0) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(label, { label = it }, label = { Text("Name (for example Personal)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Number after /u/", modifier = Modifier.weight(1f))
            OutlinedButton(enabled = number > 0, onClick = { number -= 1 }) { Text("−") }
            Text("$number", fontWeight = FontWeight.Bold, modifier = Modifier.width(20.dp))
            OutlinedButton(enabled = number < GeminiLinks.MAX_ACCOUNT, onClick = { number += 1 }) { Text("+") }
        }
        Button(onClick = {
            if (existing == null) settings.addWebAccount(label, number)
            else { if (label.isNotBlank()) settings.renameWebAccount(existing.id, label); settings.setWebAccountNumber(existing.id, number) }
            done()
        }) { Text(if (existing == null) "Add" else "Save") }
    }
}

// ---- keys

@Composable
private fun KeysFor(vm: JarvisViewModel, p: Provider) {
    val memory = vm.jarvis.memory
    val settings = memory.settings.live()
    val keys = settings.keyEntries(p)
    val active = settings.activeKey(p)
    var editing by remember(p) { mutableStateOf<String?>(null) } // a key id, or "new"
    var confirmRemove by remember(p) { mutableStateOf<KeyEntry?>(null) }

    Title("${p.label} keys")
    Note(
        if (p == Provider.GEMINI) "Each key comes from Google AI Studio (free quota is per key, so a second key is a second allowance). The one in use is also the key voice and the local models use."
        else "Each key comes from ${p.label}. Name them so you can tell them apart: the chat names the key when one fails. Switching changes which key requests use.",
    )
    if (keys.isEmpty()) {
        Note("No ${p.label} key yet. Make one on ${p.label}'s page, copy it, then add it here.", Color.Gray)
        KeyPageButton(p, settings)
    }
    keys.forEach { k ->
        KeyCard(p, k, k.id == active?.id, memory, editing == k.id, { editing = if (editing == k.id) null else k.id }, { confirmRemove = k })
    }
    OutlinedButton(onClick = { editing = if (editing == "new") null else "new" }) { Text(if (editing == "new") "Cancel" else "Add a ${p.label} key") }
    if (editing == "new") KeyForm(settings, p, null) { editing = null }

    confirmRemove?.let { k ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${k.label}?") },
            text = { SelectionContainer { Text("Its name and key are deleted from this phone. The key itself still works at ${p.label}; this only forgets it here.") } },
            confirmButton = { TextButton(onClick = { confirmRemove = null; settings.removeKey(p, k.id) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

/** One key: its name and status, the page that opens (a small tweakable card), the per-model test, and edit and remove. */
@Composable
private fun KeyCard(p: Provider, k: KeyEntry, inUse: Boolean, memory: Memory, editing: Boolean, toggleEdit: () -> Unit, remove: () -> Unit) {
    val settings = memory.settings.live()
    val health = settings.keyHealth(p, k.id)
    Column(Modifier.fillMaxWidth().background(CardBg, RoundedCornerShape(12.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(k.label, fontWeight = if (inUse) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
            KeyStatusChip(health)
            if (inUse) Chip("In use", ChipKind.Ok) else TextButton(onClick = { settings.useKey(p, k.id) }) { Text("Use") }
        }
        Text(if (k.hasKey) "key …${settings.keyValue(p, k.id)!!.takeLast(4)}" else "no key saved", fontSize = 12.sp, color = Color.Gray)
        Text(healthLine(health), fontSize = 12.sp, color = if (health?.ok == false) Danger else Color.LightGray)
        if (k.hasKey) TestKeyRow(p, k.id, memory)
        PageTweakCard(p, k.page, settings.geminiAccount) { settings.setPageTweak(p, k.id, it) }
        KeyPageButton(p, settings, k.id, "Open this key's page")
        Row {
            TextButton(onClick = toggleEdit) { Text(if (editing) "Close" else "Edit") }
            TextButton(onClick = remove) { Text("Remove", color = Danger) }
        }
        if (editing) KeyForm(settings, p, k) { toggleEdit() }
    }
}

/** A new key or the edit of one: a name, the key itself (left empty on an edit to keep the saved one), and for a new key the page that opens. */
@Composable
private fun KeyForm(settings: MemorySettings, p: Provider, existing: KeyEntry?, done: () -> Unit) {
    var label by remember(existing?.id) { mutableStateOf(existing?.label ?: "") }
    var key by remember(existing?.id) { mutableStateOf("") }
    var tweak by remember(existing?.id) { mutableStateOf(PageTweak()) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(label, { label = it }, label = { Text("Name (for example Work)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            key, { key = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
            label = { Text(if (existing?.hasKey == true) "New key (leave empty to keep the saved one)" else "${p.label} key") },
            placeholder = { Text("${ProviderLinks.keyStart(p)}…") },
        )
        if (key.isNotBlank() && !ProviderLinks.looksRight(p, key)) {
            Text("This does not look like a ${p.label} key (they start with ${ProviderLinks.keyStart(p)}). It will be saved anyway; check it is the right one.", fontSize = 12.sp, color = Color(0xFFFFC107))
        }
        if (existing == null) {
            PageTweakCard(p, tweak, settings.geminiAccount) { tweak = it }
            Note("Optional: only if the page for making this key should open differently from the default.")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = existing != null || key.isNotBlank(), onClick = {
                if (existing == null) settings.addKey(p, label, key, tweak, activate = true)
                else {
                    if (label.isNotBlank()) settings.renameKey(p, existing.id, label)
                    if (key.isNotBlank()) settings.setKeySecret(p, existing.id, key)
                }
                done()
            }) { Text(if (existing == null) "Add" else "Save") }
            if (existing?.hasKey == true) TextButton(onClick = { settings.setKeySecret(p, existing.id, null); done() }) { Text("Remove the key") }
        }
    }
}
