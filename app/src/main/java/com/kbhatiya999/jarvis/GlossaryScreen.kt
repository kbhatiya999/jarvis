package com.kbhatiya999.jarvis

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kbhatiya999.jarvis.core.CoachingGlossary

/**
 * 53/1.2 Read-only Coaching & PARA Glossary screen under Settings -> Help using strictly [UiKit] primitives.
 */
@Composable
fun GlossaryScreen(vm: JarvisViewModel) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    Page(
        title = "Glossary",
        onBack = { vm.closeScreen() },
        action = {
            if (copied) {
                AppButton("Copied ✓", ButtonKind.Done, compact = true) {
                    copyText(context, CoachingGlossary.asCopyText())
                }
            } else {
                AppButton("Copy all", ButtonKind.Secondary, compact = true) {
                    copyText(context, CoachingGlossary.asCopyText())
                    copied = true
                }
            }
        },
    ) {
        CoachingGlossary.SECTIONS.forEach { section ->
            Block(section.title) {
                section.entries.forEachIndexed { idx, entry ->
                    PrefRow(
                        title = entry.term,
                        subtitle = entry.definition,
                        last = idx == section.entries.lastIndex,
                    )
                }
            }
        }
    }
}
