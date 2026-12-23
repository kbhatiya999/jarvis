package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * T11: one talk whose speech was heard on the phone (e.g. offline / airplane mode) before Gemini transcribed it.
 * Stored locally in [MemorySettings] until read when the network returns.
 */
@Serializable
data class UnreadTalk(
    val id: String,
    val atMs: Long,
    val audio: String? = null,
    val audioSeconds: Int = 0,
    val heardSeconds: Int = 0,
    val where: String = "phone",
)

object UnreadTalks {
    const val NOTICE_TITLE = "Jarvis"
    const val NOTICE_TEXT = "Something you said is not read yet. Tap to open and set a date."
    const val TRAY_LABEL = "Kept, not yet read"
    /** Stay below Gemini inlineData's 20 MB request ceiling. */
    const val MAX_AUDIO_BYTES = 18 * 1024 * 1024

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(list: List<UnreadTalk>): String = json.encodeToString(list)

    fun decode(raw: String?): List<UnreadTalk> =
        if (raw.isNullOrBlank()) emptyList()
        else try { json.decodeFromString<List<UnreadTalk>>(raw) } catch (_: Exception) { emptyList() }

    /**
     * T11: sends a kept WAV recording to Gemini's `generateContent` endpoint with inline audio bytes and returns
     * the verbatim transcript, or null when offline / over quota / empty. Pure Kotlin Multiplatform.
     */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun transcribeWav(
        apiKey: String,
        wavBytes: ByteArray,
        models: List<String>,
        languages: List<String> = emptyList(),
    ): String? {
        if (apiKey.isBlank() || wavBytes.isEmpty() || wavBytes.size > MAX_AUDIO_BYTES || models.isEmpty()) return null
        val b64 = Base64.encode(wavBytes)
        val langHint = if (languages.isNotEmpty()) " Languages: ${languages.joinToString(", ")}." else ""
        val prompt = "Transcribe this audio verbatim in the language spoken.$langHint Return only the spoken words, nothing else."
        val body = JsonObject(mapOf(
            "contents" to JsonArray(listOf(
                JsonObject(mapOf(
                    "parts" to JsonArray(listOf(
                        JsonObject(mapOf("text" to JsonPrimitive(prompt))),
                        JsonObject(mapOf(
                            "inlineData" to JsonObject(mapOf(
                                "mimeType" to JsonPrimitive("audio/wav"),
                                "data" to JsonPrimitive(b64),
                            )),
                        )),
                    )),
                )),
            )),
        )).toString()

        val client = HttpClient()
        try {
            for (model in models) {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
                val resp = try {
                    client.post(url) {
                        header("x-goog-api-key", apiKey)
                        contentType(ContentType.Application.Json)
                        setBody(body)
                    }
                } catch (e: Exception) {
                    JarvisLog.w("UnreadTalks", "transcribe $model failed: ${e.message}")
                    continue
                }
                if (!resp.status.isSuccess()) {
                    JarvisLog.w("UnreadTalks", "transcribe $model HTTP ${resp.status.value}")
                    continue
                }
                val text = extractText(resp.bodyAsText())
                if (!text.isNullOrBlank()) return text
            }
            return null
        } finally {
            client.close()
        }
    }

    internal fun extractText(responseJson: String): String? = try {
        val root = json.parseToJsonElement(responseJson).jsonObject
        val parts = root["candidates"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?: return null
        parts.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.content }
            .joinToString("")
            .trim()
            .takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }
}
