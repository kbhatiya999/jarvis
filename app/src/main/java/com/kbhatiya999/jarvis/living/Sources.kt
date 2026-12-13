package com.kbhatiya999.jarvis.living

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.kbhatiya999.jarvis.core.persona.pack.PackAsset
import com.kbhatiya999.jarvis.persona.PersonaPackStore

/**
 * 84/10.1 Where everything shown or played for the persona comes from, so the person can check it themselves. Each picture, clip and sound of
 * the installed pack is listed with its credit, licence and link (opened only on a tap); words the app wrote are said to be the app's.
 */
@Composable
fun SourcesPane(personaId: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val look = LocalLook.current
    val links = LocalUriHandler.current
    val manifest = remember(personaId) { PersonaPackStore(context).manifest(personaId) }
    val assets: List<Pair<String, PackAsset>> = manifest?.let { m ->
        m.stills.map { "Picture" to it } + m.clips.map { "Clip" to it } + m.audio.map { "Sound" to it }
    }.orEmpty()
    Column(
        Modifier.fillMaxSize().background(look.sheet).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        LivingHeader("Sources", "Check anything for yourself")
        LivingButtons { LivingButton("Close") { onClose() } }
        LivingCard {
            Text("Words", style = LivingType.small, color = look.accent)
            Text(
                "Every line on the stage and in Coach is written by Jarvis (the app or its AI). None of it is a quote" +
                    (if (look.stage) " from Michael Jackson." else "."),
                style = LivingType.body, color = look.text,
            )
        }
        LivingCard {
            Text("Background", style = LivingType.small, color = look.accent)
            Text("The animated world and the drawn figure are made by the app's own code.", style = LivingType.body, color = look.text)
        }
        if (assets.isEmpty()) LivingCard { Text("This persona has no pictures, clips or sounds installed.", style = LivingType.body, color = look.muted) }
        assets.forEach { (type, a) ->
            LivingCard {
                Text(type + " · " + a.file.substringAfterLast('/'), style = LivingType.small, color = look.accent)
                Text("Credit: " + a.credit, style = LivingType.body, color = look.text)
                Text("Licence: " + a.license, style = LivingType.small, color = look.muted)
                SelectionContainer { Text(a.sourceUrl, style = LivingType.small, color = look.muted) }
                if (a.sourceUrl.startsWith("https://")) LivingButtons { LivingButton("Open source") { runCatching { links.openUri(a.sourceUrl) } } }
            }
        }
    }
}
