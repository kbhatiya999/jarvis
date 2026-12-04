package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * 25/4.1: the LLM client, its messages, errors, limits, ledger and router live in the `freellm` module (package `dev.freellm`, handover 25). What stays here is what only Jarvis knows about a
 * provider, and the small helpers its prompts use.
 */

/**
 * Whether the provider is not the one the owner already trusts with the private parts of memory (Google, whose Gemini app holds the memory skill): a third party gets the withheld view of a
 * graph result unless the owner allowed private data for it (`MemorySettings.allowPrivate`).
 */
val dev.freellm.Provider.thirdParty: Boolean get() = this != dev.freellm.Provider.GEMINI

/** An object schema whose properties are all strings: (name, description, required). */
internal fun toolSchema(vararg props: Triple<String, String, Boolean>): JsonObject = buildJsonObject {
    put("type", "object")
    putJsonObject("properties") {
        for ((name, description, _) in props) putJsonObject(name) {
            put("type", "string")
            put("description", description)
        }
    }
    putJsonArray("required") { for ((name, _, required) in props) if (required) add(JsonPrimitive(name)) }
}
