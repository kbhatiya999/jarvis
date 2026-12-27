package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.memory.local.CatalogueEntry
import dev.freellm.ChatMessage
import dev.freellm.Duty
import dev.freellm.FreeLlm
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import dev.freellm.Provider
import kotlinx.coroutines.CancellationException

/**
 * 131/1.1 In-Tray context assembly and single-item AI summarisation.
 * Extracted from `TrayContextOps.kt` with explicit dependencies (no reference to [Memory]).
 */
internal class TrayContextUseCase(
    private val livingCatalogue: () -> List<CatalogueEntry>,
    private val localDateNow: () -> String,
    private val llm: () -> FreeLlm,
    private val usableProviders: () -> Set<Provider>,
    private val allowPrivate: (Provider) -> Boolean,
) {
    /** 87/6.1 What an In-Tray capture is attached to, from the phone copy (offline). */
    fun trayContext(text: String): TrayContext.Result =
        TrayContext.build(text, livingCatalogue().filter { it.visibility != "vault" })

    /**
     * 87/6.1 The AI button: a short summary of [text] from [trayContext] only. Goes through [dev.freellm.FreeLlm] like every model call.
     * Returns the summary, or a plain reason it could not be made (never throws, never a secret).
     */
    suspend fun summariseTray(text: String): Result<String> =
        ask(TrayContext.prompt(text, trayContext(text), localDateNow()))

    /** 87/6.1 What one opened item is and is connected to, from the phone copy. */
    fun trayDetail(id: String): TrayContext.Detail? =
        TrayContext.detail(id, livingCatalogue().filter { it.visibility != "vault" })

    /** 87/6.1 The AI button on an opened item. */
    suspend fun summariseItem(id: String): Result<String> {
        val d = trayDetail(id) ?: return Result.failure(IllegalStateException("That item is not on this phone."))
        return ask(TrayContext.promptItem(d, localDateNow()))
    }

    /** The persona dropdown's play button (owner, 2026-12-27): one short spoken greeting. Sends the persona's name and style only, nothing of the person's. */
    suspend fun greetAs(name: String, style: String): Result<String> = ask(
        "Say hello as this coach, ready to start: \"$name\". Style: ${style.take(600)}\nOne or two short spoken sentences, under 30 words, no emoji, no quotes, no song lyrics or quotations from anyone.",
        system = "You write the words a voice assistant says aloud. Reply with only those words.",
    )

    private suspend fun ask(ask: String, system: String = "You summarise one item of a personal task system. Plain words, no markdown."): Result<String> {
        return try {
            val answer = llm().chat(
                LlmRequest(
                    messages = listOf(ChatMessage.System(system), ChatMessage.User(ask)),
                    duty = Duty.LIGHT, needsTools = false, background = false, providers = RoutingPolicy.providersForTalk(usableProviders(), allowPrivate),
                ),
            )
            answer.text?.trim()?.takeIf { it.isNotEmpty() }?.let { Result.success(it) } ?: Result.failure(IllegalStateException("The model sent nothing back."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmExhausted) {
            Result.failure(IllegalStateException(e.message ?: "No model is free right now."))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Could not summarise: ${e.message ?: "unknown error"}"))
        }
    }
}

/** Public top-level forwarders kept so `app/` imports (`LivingV2.kt`) stay unchanged. */
fun Memory.trayContext(text: String): TrayContext.Result = trayContextUseCase.trayContext(text)

suspend fun Memory.greetAs(name: String, style: String): Result<String> = trayContextUseCase.greetAs(name, style)

suspend fun Memory.summariseTray(text: String): Result<String> = trayContextUseCase.summariseTray(text)

fun Memory.trayDetail(id: String): TrayContext.Detail? = trayContextUseCase.trayDetail(id)

suspend fun Memory.summariseItem(id: String): Result<String> = trayContextUseCase.summariseItem(id)
