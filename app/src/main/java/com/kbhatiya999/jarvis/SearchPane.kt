package com.kbhatiya999.jarvis

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.kbhatiya999.jarvis.core.ChatThread
import com.kbhatiya999.jarvis.core.Chats
import com.kbhatiya999.jarvis.core.Message
import com.kbhatiya999.jarvis.core.ThreadIds
import com.kbhatiya999.jarvis.core.ThreadKind
import com.kbhatiya999.jarvis.core.Watchable
import com.kbhatiya999.jarvis.core.memory.MemorySettings
import com.kbhatiya999.jarvis.core.memory.MemoryState
import com.kbhatiya999.jarvis.core.memory.SetupGuide
import com.kbhatiya999.jarvis.core.memory.SetupStepId
import com.kbhatiya999.jarvis.core.memory.local.Hit
import com.kbhatiya999.jarvis.core.memory.searchHereAsync
import com.kbhatiya999.jarvis.core.memory.searchIsSlow
import dev.freellm.Provider

/**
 * The phone's own word search, over memory's titles, what Jarvis knows now, the chats and words still waiting to be sent: instant, offline,
 * forgiving of typos and half words. The model uses the same search (search_here).
 */
@Composable
internal fun SearchPane(vm: JarvisViewModel, query: String, onQuery: (String) -> Unit, openThread: (String) -> Unit) {
    val memory = vm.jarvis.memory
    val catalogue = memory.catalogue.observe()
    memory.workingSet.observe()
    val threads = vm.jarvis.chats.threads.observe()
    LaunchedEffect(Unit) { memory.refreshCatalogueIfStale() }
    // 83/1.1 searched off the UI thread; the last answer stays up until the next one is ready.
    var found by remember { mutableStateOf<Pair<String, List<Hit>>?>(null) }
    var slow by remember { mutableStateOf(memory.searchIsSlow()) }
    val mode = memory.settings.searchMode
    LaunchedEffect(query, catalogue, threads, mode) {
        if (query.isBlank()) found = null
        else {
            found = query to memory.searchHereAsync(query, limit = 25)
            slow = memory.searchIsSlow()
        }
    }
    // 37/2.1 the search box and what it covers are one block, the hits another
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Block("Search") {
                OutlinedTextField(
                    value = query, onValueChange = onQuery, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search memory and chats on this phone") },
                )
                Text(
                    if (catalogue.items.isEmpty()) "Memory's titles are not on this phone yet: they are read with what Jarvis knows (needs the memory connection)."
                    else "${catalogue.items.size} items of memory, read ${vm.jarvis.agent.clock.describe(catalogue.readAt)}, plus your chats.",
                    fontSize = 12.sp, color = Ui.Muted,
                )
                if (slow) Text("Searches are usually slow on this phone right now. Battery Saver can slow the phone.", fontSize = 12.sp, color = Ui.Muted)
            }
        }
        val answer = found
        val hits = answer?.second.orEmpty()
        val stealth = memory.settings.stealthMode // 76/8.1
        // "Nothing matches" is said only for the words now in the box.
        if (query.isNotBlank() && (hits.isNotEmpty() || answer?.first == query)) item {
            if (hits.isEmpty()) Block("Results") { Text("Nothing here matches. Ask Jarvis: it can search the whole memory.", color = Ui.Muted) }
            else Group("Results") {
                hits.forEachIndexed { i, h ->
                    // 22/5.5: a line of a chat opens the chat it is in.
                    val thread = if (h.doc.kind == "chat") vm.jarvis.chats.threadOfHit(h.doc.id) else null
                    val rowText = if (stealth) {
                        val time = if (h.doc.time > 0) " (${vm.jarvis.agent.clock.describe(h.doc.time)})" else ""
                        "${h.doc.kind}$time: ${com.kbhatiya999.jarvis.core.memory.StealthMask.TITLE}"
                    } else {
                        com.kbhatiya999.jarvis.core.memory.local.LocalSearch.line(h.doc, vm.jarvis.agent.clock::describe)
                    }
                    PrefRow(
                        rowText,
                        onClick = if (thread != null) ({ openThread(thread) }) else null, last = i == hits.lastIndex,
                    )
                }
            }
        }
    }
}
