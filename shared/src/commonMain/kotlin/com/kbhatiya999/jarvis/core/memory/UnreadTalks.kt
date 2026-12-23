package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.JarvisLog
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    /** Max raw WAV bytes per single inlineData request (~12 MB raw -> ~16 MB base64, safely under Gemini's 20 MB ceiling). */
    const val MAX_INLINE_WAV_BYTES = 12 * 1024 * 1024
    private const val WAV_HEADER_BYTES = 44
    private const val CHUNK_PCM_BYTES = 10 * 1024 * 1024 // ~5.5 min of 16 kHz mono 16-bit PCM; even multiple of frame size
    private const val CONNECT_TIMEOUT_MS = 15_000L
    private const val REQUEST_TIMEOUT_MS = 45_000L

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(list: List<UnreadTalk>): String = json.encodeToString(list)

    fun decode(raw: String?): List<UnreadTalk> =
        if (raw.isNullOrBlank()) emptyList()
        else try { json.decodeFromString<List<UnreadTalk>>(raw) } catch (_: Exception) { emptyList() }

    /**
     * T11: sends a kept WAV recording to Gemini's `generateContent` endpoint with inline audio bytes and returns
     * the verbatim transcript, or null when offline / over quota / empty. Larger recordings are split into
     * valid WAV chunks so they stay below Gemini's 20 MB inline limit. Pure Kotlin Multiplatform; encodes off Main.
     */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun transcribeWav(
        apiKey: String,
        wavBytes: ByteArray,
        models: List<String>,
        languages: List<String> = emptyList(),
    ): String? {
        if (apiKey.isBlank() || wavBytes.isEmpty() || models.isEmpty()) return null
        val chunks = withContext(Dispatchers.Default) { splitWavIfNeeded(wavBytes) }
        val langHint = if (languages.isNotEmpty()) " Languages: ${languages.joinToString(", ")}." else ""
        val prompt = "Transcribe this audio verbatim in the language spoken.$langHint Return only the spoken words, nothing else."

        val client = HttpClient {
            install(HttpTimeout) {
                connectTimeoutMillis = CONNECT_TIMEOUT_MS
                requestTimeoutMillis = REQUEST_TIMEOUT_MS
                socketTimeoutMillis = REQUEST_TIMEOUT_MS
            }
        }
        try {
            val transcripts = mutableListOf<String>()
            for (chunk in chunks) {
                val body = withContext(Dispatchers.Default) {
                    val b64 = Base64.encode(chunk)
                    JsonObject(mapOf(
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
                }
                val chunkText = postForTranscript(client, apiKey, models, body) ?: return null
                transcripts += chunkText
            }
            return transcripts.joinToString(" ").trim().takeIf { it.isNotEmpty() }
        } finally {
            client.close()
        }
    }

    private suspend fun postForTranscript(
        client: HttpClient,
        apiKey: String,
        models: List<String>,
        body: String,
    ): String? {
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
    }

    /** Splits a WAV exceeding [MAX_INLINE_WAV_BYTES] into valid WAV chunks reusing its 44-byte header. */
    internal fun splitWavIfNeeded(wavBytes: ByteArray): List<ByteArray> {
        if (wavBytes.size <= MAX_INLINE_WAV_BYTES || wavBytes.size <= WAV_HEADER_BYTES) return listOf(wavBytes)
        val header = wavBytes.copyOfRange(0, WAV_HEADER_BYTES)
        val totalPcm = wavBytes.size - WAV_HEADER_BYTES
        val out = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < totalPcm) {
            val len = minOf(CHUNK_PCM_BYTES, totalPcm - offset)
            val chunk = ByteArray(WAV_HEADER_BYTES + len)
            header.copyInto(chunk, destinationOffset = 0, startIndex = 0, endIndex = WAV_HEADER_BYTES)
            putIntLE(chunk, 4, 36 + len)
            putIntLE(chunk, 40, len)
            wavBytes.copyInto(chunk, destinationOffset = WAV_HEADER_BYTES, startIndex = WAV_HEADER_BYTES + offset, endIndex = WAV_HEADER_BYTES + offset + len)
            out += chunk
            offset += len
        }
        return out
    }

    private fun putIntLE(dst: ByteArray, offset: Int, value: Int) {
        dst[offset] = (value and 0xFF).toByte()
        dst[offset + 1] = ((value ushr 8) and 0xFF).toByte()
        dst[offset + 2] = ((value ushr 16) and 0xFF).toByte()
        dst[offset + 3] = ((value ushr 24) and 0xFF).toByte()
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
