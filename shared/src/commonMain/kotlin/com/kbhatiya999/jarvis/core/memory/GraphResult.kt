package com.kbhatiya999.jarvis.core.memory

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.io.encoding.Base64

/** A statement failed, the database could not be reached ([unreachable]), or the Aura sign-in is gone ([signedOut]). The message is fit to show the user. */
class GraphException(message: String, val unreachable: Boolean = false, val signedOut: Boolean = false) : Exception(message)

/** Rows of one statement. Values are plain JSON: a node is `{elementId, labels, properties}`, a datetime a string. */
class QueryResult(val fields: List<String>, val rows: List<List<JsonElement>>, val counters: JsonObject?) {
    /** Column [name] of every row, as strings (null values dropped). */
    fun strings(name: String): List<String> {
        val i = fields.indexOf(name)
        if (i < 0) return emptyList()
        return rows.mapNotNull { (it.getOrNull(i) as? JsonPrimitive)?.contentOrNull }
    }

    fun first(name: String): JsonElement? = fields.indexOf(name).takeIf { it >= 0 }?.let { rows.firstOrNull()?.getOrNull(it) }
}
