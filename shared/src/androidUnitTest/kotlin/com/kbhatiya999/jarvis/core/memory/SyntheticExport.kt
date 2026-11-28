package com.kbhatiya999.jarvis.core.memory

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A small, invented export in the earlier layout (Sphere, Intention, Fact, Resolution, Event, Contact, Item, Store, Topic), written the way
 * [MemoryExport] writes it. It touches every rule of the importer once; nothing in it is real. The real file is only ever read by the
 * opt-in live test (JARVIS_IMPORT_EXPORT_FILE).
 */
class SyntheticExport {
    private val groups = LinkedHashMap<String, MutableList<JsonObject>>()
    private val counters = HashMap<String, Int>()
    private val rels = ArrayList<JsonArray>()

    fun node(label: String, vararg props: Pair<String, Any?>): String {
        val n = (counters[label] ?: 0) + 1
        counters[label] = n
        val ref = "$label:$n"
        groups.getOrPut(label) { ArrayList() } += JsonObject(
            mapOf("ref" to JsonPrimitive(ref), "props" to JsonObject(props.filter { it.second != null }.associate { it.first to json(it.second) })),
        )
        return ref
    }

    fun rel(type: String, from: String, to: String, vararg props: Pair<String, Any?>) {
        rels += JsonArray(listOf(JsonPrimitive(type), JsonPrimitive(from), JsonPrimitive(to)) + if (props.isEmpty()) emptyList() else listOf(json(props.toMap())))
    }

    fun text(leftOut: Int = 3): String = JsonObject(
        mapOf(
            "format" to JsonPrimitive("jarvis-memory-export"),
            "version" to JsonPrimitive(1),
            "exported_at" to JsonPrimitive("2026-11-28T10:00:00+05:30"),
            "left_out" to JsonPrimitive(leftOut),
            "nodes" to JsonObject(groups.mapValues { JsonArray(it.value) }),
            "relationships" to JsonArray(rels),
        ),
    ).toString()

    companion object {
        const val STAMP = "2026-11-20T10:00:00.123+05:30[Asia/Kolkata]"

        /** The invented graph. [ids] returns what the tests look up by name. */
        fun build(): Pair<SyntheticExport, Map<String, String>> {
            val x = SyntheticExport()
            val ref = HashMap<String, String>()
            fun intention(key: String, text: String, vararg p: Pair<String, Any?>): String {
                val r = x.node("Intention", "id" to "int-$key", "text" to text, "status" to "active", "created_at" to STAMP, *p)
                ref[key] = r; return r
            }
            fun fact(key: String, kind: String, statement: String, vararg p: Pair<String, Any?>): String {
                val r = x.node("Fact", "id" to "fact-$key", "kind" to kind, "statement" to statement, "confidence" to 0.9, "created_at" to STAMP, "updated_at" to STAMP, *p)
                ref[key] = r; return r
            }
            fun event(key: String, type: String, text: String, vararg p: Pair<String, Any?>): String {
                val r = x.node("Event", "id" to "ev-$key", "type" to type, "text" to text, "at" to STAMP, *p)
                ref[key] = r; return r
            }

            val work = x.node("Sphere", "name" to "work", "version" to 1)
            val home = x.node("Sphere", "name" to "home", "version" to 1)
            val health = x.node("Sphere", "name" to "health", "version" to 1)
            val me = x.node("Person", "id" to "me", "name" to "Asha Test", "timezone" to "Asia/Kolkata", "language" to "en", "pronoun_subject" to "she", "schema_version" to 3, "updated_at" to STAMP)
            x.rel("TRUSTS", me, work, "level" to 0.6, "updated_at" to STAMP)

            val gym = intention("gym", "Gym every day", "cadence" to "daily", "cadence_days" to listOf(1, 2, 3, 4, 5, 6, 7), "cadence_time" to "06:30")
            val form = intention("form", "Submit the form", "deadline" to "2026-12-05T10:00:00+05:30", "time_anchor" to "2026-12-05T09:00:00+05:30", "stakes" to "CRITICAL: the release depends on it", "next_action_at" to "2026-12-04T18:00:00+05:30")
            val calm = intention("calm", "Be calmer")
            val bike = intention("bike", "Fix the bike")
            val bank = intention("bank", "Call the bank", "status" to "done")
            val prep = intention("prep", "Meeting prep", "time_anchor" to "2026-11-26T09:30:00+05:30")
            val tidy = intention("tidy", "Tidy up the garage", "deadline" to "2026-12-10T10:00:00+05:30")
            val long = intention("long", "Plan the whole year of learning to cook: " + "one more recipe, ".repeat(20) + "and then some.")
            x.rel("IN_SPHERE", gym, health); x.rel("IN_SPHERE", form, work); x.rel("IN_SPHERE", calm, home); x.rel("IN_SPHERE", bike, home); x.rel("IN_SPHERE", bike, health)
            x.rel("IN_SPHERE", bank, home); x.rel("IN_SPHERE", prep, work); x.rel("IN_SPHERE", tidy, home); x.rel("IN_SPHERE", tidy, health); x.rel("IN_SPHERE", long, home)
            x.rel("DEPENDS_ON", form, calm); x.rel("DEPENDS_ON", calm, form) // the second closes a cycle

            val saidEv = event("said", "said", "I want more rest and I keep getting distracted by my phone")
            val action = event("action", "action", "Checked in about the gym", "action" to "stay-silent", "origin" to "noticed", "reason" to "everything is on track")
            val happened = event("happened", "happened", "Moved the sofa")
            val attempt = event("attempt", "attempt", "Called the bank", "outcome" to "done", "key" to "int-bank|2026-11-20")
            val obs = event("obs", "observation", "Brain fog after lunch", "feeling" to "foggy", "intensity" to 3, "context" to "after lunch")
            val memory = event("memory", "memory", "I once lived by the sea", "when_from" to "2010-01-01T00:00:00+05:30", "when_text" to "around 2010", "when_certainty" to "approximate")
            val purchase = event("purchase", "purchase", "Memory card at Mart", "price" to 3256, "qty" to 128, "unit" to "GB", "available" to true)
            val bought = event("bought", "purchase", "Bought a memory card", "qty" to 128, "unit" to "GB")
            val leak = event("leak", "said", "my card number is 4111111111111111")
            x.rel("ABOUT", action, gym); x.rel("ABOUT", attempt, bank); x.rel("ABOUT", saidEv, form)
            for (e in listOf(saidEv, action, happened, attempt, obs, memory, purchase, bought, leak)) x.rel("IN_SPHERE", e, home)
            x.rel("IN_SPHERE", action, health)

            val value = fact("value", "value", "I value rest", "private" to true)
            val pref = fact("pref", "preference", "I like quiet mornings")
            val bound = fact("bound", "boundary", "No crypto talk")
            val phone = fact("phone", "hurdle", "My phone distracts me")
            val sleepy = fact("sleepy", "hurdle", "I get sleepy after lunch")
            val style = fact("style", "style", "I like short answers")
            val rship = fact("rship", "relationship", "Asha is my oldest friend")
            val old = fact("old", "hurdle", "I forget to pack lunch")
            val newer = fact("newer", "hurdle", "I forget to pack lunch and snacks")
            val pwd = fact("pwd", "value", "my password is hunter2")
            for (f in listOf(value, pref, bound, old, newer)) x.rel("IN_SPHERE", f, home)
            x.rel("IN_SPHERE", phone, home); x.rel("IN_SPHERE", phone, work)
            x.rel("IN_SPHERE", sleepy, health); x.rel("IN_SPHERE", style, home); x.rel("IN_SPHERE", rship, home); x.rel("IN_SPHERE", pwd, home)
            x.rel("DERIVED_FROM", value, saidEv); x.rel("DERIVED_FROM", phone, saidEv)
            x.rel("BLOCKS", phone, form); x.rel("REVISES", newer, old)
            x.rel("BECAUSE", action, value)
            val crypto = x.node("Topic", "name" to "crypto"); val rest = x.node("Topic", "name" to "rest")
            x.rel("TAGGED", bound, crypto); x.rel("TAGGED", value, rest); x.rel("TAGGED", saidEv, rest)

            val timer = x.node("Resolution", "id" to "res-timer", "text" to "Use a timer for focus blocks", "status" to "trying", "created_at" to STAMP, "updated_at" to "2026-11-22T10:00:00+05:30")
            val oldTimer = x.node("Resolution", "id" to "res-old", "text" to "Put the phone in a drawer", "status" to "superseded", "created_at" to STAMP, "updated_at" to STAMP)
            ref["timer"] = timer; ref["oldTimer"] = oldTimer
            x.rel("IN_SPHERE", timer, work); x.rel("IN_SPHERE", oldTimer, work)
            x.rel("ADDRESSES", timer, phone); x.rel("ADDRESSES", oldTimer, phone); x.rel("SUPERSEDES", timer, oldTimer)
            x.rel("ABOUT", saidEv, timer)

            val asha = x.node("Contact", "id" to "contact-asha", "name" to "Asha", "relation" to "friend")
            x.rel("INVOLVES", saidEv, asha); x.rel("KNOWS", me, asha)
            val card = x.node("Item", "id" to "item-card", "name" to "Memory card", "category" to "memory-card", "site" to "mart.example/cards", "do_not_surface" to true, "created_at" to STAMP)
            val mart = x.node("Store", "name" to "Mart")
            x.rel("OF", purchase, card); x.rel("AT", purchase, mart)
            x.rel("HAS_INTENTION", me, gym)

            ref["long"] = long
            return x to ref
        }
    }
}
