package com.kbhatiya999.jarvis.living

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import com.kbhatiya999.jarvis.AndroidPlatform
import com.kbhatiya999.jarvis.GeminiHandOff
import com.kbhatiya999.jarvis.core.memory.HandOff
import com.kbhatiya999.jarvis.HeavyMomentStore
import com.kbhatiya999.jarvis.KeptWordsBox
import com.kbhatiya999.jarvis.LockScreenNotifications
import com.kbhatiya999.jarvis.TurnBookBox
import com.kbhatiya999.jarvis.domain.Turn
import com.kbhatiya999.jarvis.Ui
import com.kbhatiya999.jarvis.domain.KeptWords
import com.kbhatiya999.jarvis.observe
import dev.freellm.PingKind
import dev.freellm.Provider

private const val SAVED = "Saved"
private const val NO_SPEECH = "This phone has no speech input. Type it instead."
private const val HINT = "Say it your way"
private const val NOT_CAUGHT = "I did not catch that. Type it."

/** 148/2.1 Unsaved typing by thing, so it is still there when a card changes, goes and comes back. In memory only: not yet checked or saved. */
private val drafts = mutableStateMapOf<String, String>()

/** 148/4.2 By thing: the last sentence that needs thought when no model here can give it, and the line shown after the tap. In memory only. */
private val toThink = mutableStateMapOf<String, String>()
private val openedLine = mutableStateMapOf<String, String>()

/** False with no key, or with every key refused or out of quota. */
private fun canThink(context: Context): Boolean = runCatching {
    val settings = AndroidPlatform.jarvis(context).memory.settings
    Provider.entries.any { p ->
        settings.keyEntries(p).any { entry ->
            val health = settings.keyHealth(p, entry.id)
            entry.hasKey && !settings.keyRefused(p, entry.id) && settings.keyRestUntil(p, entry.id) == 0L &&
                !(health != null && !health.ok && health.kind == PingKind.QUOTA)
        }
    }
}.getOrDefault(true)

@Composable
private fun OpenInGemini(thing: String) {
    val context = LocalContext.current
    val look = LocalLook.current
    val words = toThink[thing] ?: return
    LivingButtons {
        LivingButton(HandOff.THINK_LABEL) {
            val host = AndroidPlatform.jarvis(context).memory.handOffHost as? GeminiHandOff
            openedLine[thing] = host?.openWithWords(HandOff.thinkPrompt(words)) ?: "Gemini cannot be opened from here."
        }
    }
    openedLine[thing]?.let { Text(it, style = LivingType.small, color = look.text) }
}

/**
 * 148/2.1 A sentence said or typed on a card or a notice: danger words go to help first, everything else is kept with the thing it was said
 * about. 148/3.1 Then, when the book of turns understands it, it is settled. No key and no network are needed.
 */
internal object CardWords {
    enum class Said { SAVED, NOT_SAVED, HELP }

    fun say(
        context: Context,
        words: String,
        thing: String,
        about: String?,
        fromVoice: Boolean = false,
        launchHelp: Boolean = false,
        /** 148/3.1 Gets the reply to this sentence, when it was settled. */
        onSettled: (String) -> Unit = {},
    ): Said {
        val clean = words.trim()
        if (clean.isEmpty()) return Said.NOT_SAVED
        val app = context.applicationContext
        val help = HeavyMomentStore.triggerIfHeavy(
            context = app,
            rawWords = clean,
            fromVoice = fromVoice,
            launchActivity = launchHelp,
            onContinue = { keep(app, it, thing, about) },
        )
        if (help) return Said.HELP
        if (!keep(app, clean, thing, about)) return Said.NOT_SAVED
        val settled = TurnBookBox.say(app, clean, thing)
        settled?.let { onSettled(it.reply) }
        openedLine.remove(thing)
        if (settled == null && HandOff.needsThought(clean) && !canThink(app)) toThink[thing] = clean else toThink.remove(thing)
        return Said.SAVED
    }

    private fun keep(context: Context, words: String, thing: String, about: String?): Boolean = KeptWordsBox.keep(
        context = context,
        id = KeptWordsBox.newId(),
        text = words,
        // a private thing's name is not stored with the words (148/1.1)
        about = about?.takeUnless { it.isBlank() || LockScreenNotifications.isItemSensitive(context, thing, it) },
        thing = thing,
    ) != null
}

/**
 * 148/3.1 What the last sentence did, with its own buttons: one Undo for everything it changed, or Yes and No while it waits.
 * It stays when the card it was said on has gone, and after a restart, until it is dealt with.
 */
@Composable
internal fun TurnNotice() {
    val context = LocalContext.current
    val look = LocalLook.current
    // a reminder moved elsewhere closes its move question
    val reminders = remember { AndroidPlatform.jarvis(context).agent.timedReminders }.items.observe()
    val turn = remember(TurnBookBox.revision, reminders) { TurnBookBox.open(context) } ?: return
    LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
        Text(turn.reply, style = LivingType.body, color = look.text)
        LivingButtons {
            when {
                turn.state == Turn.State.ASKING -> {
                    LivingButton("Yes", primary = true) { TurnBookBox.answer(context, turn.id, true) }
                    LivingButton("No") { TurnBookBox.answer(context, turn.id, false) }
                }
                turn.state == Turn.State.APPLIED && turn.kind != Turn.Kind.TOLD && TurnBookBox.canUndo(turn) -> {
                    LivingButton("Undo") { TurnBookBox.undo(context, turn.id) }
                    LivingButton("OK") { TurnBookBox.seen(context, turn.id) }
                }
                else -> LivingButton("OK") { TurnBookBox.seen(context, turn.id) }
            }
        }
    }
}

/** 148/2.1 What was said on this card, and the two small ways to say more. */
@Composable
internal fun CardReply(thing: String, about: String? = null) {
    val context = LocalContext.current
    val look = LocalLook.current
    val said = remember(thing, KeptWordsBox.revision) { KeptWordsBox.onThing(context, thing) }
    val draft = drafts[thing].orEmpty()
    var typing by rememberSaveable(thing) { mutableStateOf(draft.isNotEmpty()) }
    var failed by remember(thing) { mutableStateOf(false) }
    // also clears the box when the words were kept from the help screen ("I didn't mean that")
    LaunchedEffect(said.lastOrNull()?.id) {
        if (draft.isNotBlank() && said.lastOrNull()?.text == draft.trim()) {
            drafts.remove(thing)
            typing = false
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (said.isNotEmpty()) {
            if (said.size > 2) Text("${said.size - 2} more in To sort", style = LivingType.small, color = look.muted)
            said.takeLast(2).forEach { Text("You said: ${it.text}", style = LivingType.small, color = look.text) }
            Text(SAVED, style = LivingType.small, color = look.go)
            OpenInGemini(thing)
        }
        if (typing) {
            LivingField(draft, { drafts[thing] = it; failed = false }, HINT)
            LivingButtons {
                LivingButton("Save", primary = true, enabled = draft.isNotBlank()) {
                    when (CardWords.say(context, draft, thing, about)) {
                        CardWords.Said.SAVED -> { drafts.remove(thing); typing = false }
                        CardWords.Said.NOT_SAVED -> failed = true
                        CardWords.Said.HELP -> Unit
                    }
                }
                SmallQuietAction("Close") { typing = false }
            }
            if (failed) Text(KeptWords.NOT_SAVED_LINE, style = LivingType.small, color = look.amber)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                SmallQuietAction("Say it") { context.startActivity(CardSayActivity.intent(context, thing, about, listen = true)) }
                SmallQuietAction("Type") { typing = true }
            }
        }
    }
}

/**
 * 148/2.1 The microphone for every card (it listens at once and closes), and the box a notice opens to say or type an answer. An activity of
 * its own, so what was heard is saved even if the card has gone by then.
 */
class CardSayActivity : ComponentActivity() {
    private var draft by mutableStateOf("")
    private var line by mutableStateOf<String?>(null)
    private var showBox by mutableStateOf(false)

    private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val heard = if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        } else {
            null
        }
        if (!heard.isNullOrBlank()) {
            save(heard, fromVoice = true)
        } else {
            line = NOT_CAUGHT
            showBox = true
        }
    }

    private val thing: String get() = intent.getStringExtra(EXTRA_THING).orEmpty()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (thing.isEmpty()) {
            finish()
            return
        }
        val listen = intent.getBooleanExtra(EXTRA_LISTEN, false)
        showBox = !listen || savedInstanceState?.getBoolean(STATE_BOX) == true
        draft = savedInstanceState?.getString(STATE_DRAFT).orEmpty()
        setContent {
            CompositionLocalProvider(LocalLook provides LivingLook.plain()) {
                MaterialTheme(colorScheme = Ui.palette.colorScheme()) {
                    if (showBox) AnswerBox()
                }
            }
        }
        if (listen && savedInstanceState == null) ask()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_BOX, showBox)
        outState.putString(STATE_DRAFT, draft)
    }

    @Composable
    private fun AnswerBox() {
        val look = LocalLook.current
        Box(Modifier.fillMaxSize().imePadding().padding(16.dp), contentAlignment = Alignment.BottomCenter) {
            LivingCard(modifier = Modifier.widthIn(max = 520.dp)) {
                Text(HINT, style = LivingType.body, color = look.text)
                LivingField(draft, { draft = it; line = null }, "Type here")
                line?.let { Text(it, style = LivingType.small, color = look.amber) }
                OpenInGemini(thing)
                LivingButtons {
                    LivingButton("Save", primary = true, enabled = draft.isNotBlank()) { save(draft, fromVoice = false) }
                    LivingButton("Say it") { ask() }
                    LivingButton("Close") { finish() }
                }
            }
        }
    }

    private fun ask() {
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, HINT)
        if (runCatching { speech.launch(request) }.isFailure) {
            line = NO_SPEECH
            showBox = true
        }
    }

    private fun save(words: String, fromVoice: Boolean) {
        val about = intent.getStringExtra(EXTRA_ABOUT) ?: nameOf(thing)
        var reply: String? = null
        val said = CardWords.say(this, words, thing, about, fromVoice = fromVoice, launchHelp = true, onSettled = { reply = it })
        when (said) {
            CardWords.Said.SAVED -> {
                if (thing in toThink) {
                    // 148/4.2 the box stays for the one button; the words are already saved
                    draft = ""
                    line = SAVED
                    showBox = true
                } else {
                    Toast.makeText(applicationContext, reply ?: SAVED, Toast.LENGTH_LONG).show()
                    finish()
                }
            }
            CardWords.Said.HELP -> finish()
            // the words stay in the box so they are not lost
            CardWords.Said.NOT_SAVED -> {
                draft = words
                line = KeptWords.NOT_SAVED_LINE
                showBox = true
            }
        }
    }

    /** A notice carries only the thing's id, never its words. */
    private fun nameOf(thing: String): String? = runCatching {
        val jarvis = AndroidPlatform.jarvis(this)
        if (thing.startsWith("local-rem:")) {
            jarvis.agent.timedReminders.items.value.firstOrNull { it.id == thing.removePrefix("local-rem:") }?.text
        } else {
            jarvis.memory.livingCatalogue().firstOrNull { it.id == thing }?.title
        }
    }.getOrNull()

    companion object {
        private const val EXTRA_THING = "thing"
        private const val EXTRA_ABOUT = "about"
        private const val EXTRA_LISTEN = "listen"
        private const val STATE_BOX = "box"
        private const val STATE_DRAFT = "draft"

        fun intent(context: Context, thing: String, about: String? = null, listen: Boolean = false): Intent =
            Intent(context, CardSayActivity::class.java)
                .putExtra(EXTRA_THING, thing)
                .putExtra(EXTRA_ABOUT, about)
                .putExtra(EXTRA_LISTEN, listen)

        /** The "Say or type" button on a notice. */
        fun action(context: Context, thing: String, notificationId: Int): NotificationCompat.Action {
            val open = PendingIntent.getActivity(
                context,
                notificationId * 4 + 3,
                intent(context, thing).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Action.Builder(0, "Say or type", open).build()
        }
    }
}
