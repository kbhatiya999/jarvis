package com.kbhatiya999.jarvis.core.memory

import dev.freellm.ChatMessage
import dev.freellm.Duty
import dev.freellm.LlmExhausted
import dev.freellm.LlmRequest
import kotlinx.coroutines.CancellationException

/** 87/6.1 What an In-Tray capture is attached to, from the phone copy (offline). */
fun Memory.trayContext(text: String): TrayContext.Result =
    TrayContext.build(text, livingCatalogue().filter { it.visibility != "vault" })

/**
 * 87/6.1 The AI button: a short summary of [text] from [trayContext] only. Goes through [dev.freellm.FreeLlm] like every model call.
 * Returns the summary, or a plain reason it could not be made (never throws, never a secret).
 */
suspend fun Memory.summariseTray(text: String): Result<String> {
    val ctx = trayContext(text)
    val ask = TrayContext.prompt(text, ctx, jarvis.agent.clock.localDate(jarvis.platform.nowMillis()))
    return try {
        val answer = freeTiers.llm.chat(LlmRequest(
            messages = listOf(ChatMessage.System("You summarise one item of a personal task system. Plain words, no markdown."), ChatMessage.User(ask)),
            duty = Duty.LIGHT, needsTools = false, background = false, providers = usableProviders(),
        ))
        answer.text?.trim()?.takeIf { it.isNotEmpty() }?.let { Result.success(it) } ?: Result.failure(IllegalStateException("The model sent nothing back."))
    } catch (e: CancellationException) {
        throw e
    } catch (e: LlmExhausted) {
        Result.failure(IllegalStateException(e.message ?: "No model is free right now."))
    } catch (e: Exception) {
        Result.failure(IllegalStateException("Could not summarise: ${e.message ?: "unknown error"}"))
    }
}
