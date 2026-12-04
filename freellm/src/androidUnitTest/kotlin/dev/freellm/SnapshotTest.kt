package dev.freellm

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 25/2.1 and 25/5.1: the bundled FreeLLMAPI catalogue is read by the library's parser as published, and a change in its format fails here, with the row and the key named. This is the test
 * `mise run freellm:sync` runs against a freshly fetched file before it keeps it.
 */
class SnapshotTest {
    private val text = BundledData.text("freellmapi-catalog.json") ?: error("the bundled freellmapi-catalog.json is missing")

    @Test fun `25-2-1 the bundled catalogue is read as published`() {
        val s = Snapshot.parse(text)
        assertTrue(s.models.size > 100, "the catalogue lists hundreds of models; this one has ${s.models.size}")
        assertTrue(s.platforms.size > 20)
        assertEquals("monthly", s.tier, "only the public monthly tier is bundled")
        // every provider the library can call has rows, with a tier of the four known labels, limits and a rank
        for (p in Provider.entries) {
            val rows = s.models.filter { it.platform == p.snapshotId && it.isChat }
            assertTrue(rows.isNotEmpty(), "${p.label} (${p.snapshotId}) has chat rows in the catalogue")
            assertTrue(rows.any { it.hasKnownTier && it.enabled && it.supportsTools }, "${p.label} has an enabled model with tools and a known tier")
        }
        assertTrue(Provider.entries.all { it.snapshotId in s.platforms }, "the provider ids are platform ids of the catalogue")
    }

    @Test fun `25-2-1 the source record says where the file came from and matches it`() {
        val source = ModelCatalogue.bundledSource()
        assertNotNull(source, "freellmapi-source.json is bundled with the catalogue")
        assertEquals(Snapshot.parse(text).version, source.snapshotVersion, "the record is for this file")
        assertEquals("monthly", source.tier)
        assertTrue(source.repositoryCommit.length == 40 || source.repositoryCommit == "unknown")
        assertTrue("MIT" in source.licence && "not stated" in source.licenceNote, "the licence note says what is and is not licensed")
        assertEquals(sha256(text.encodeToByteArray()), source.sha256, "the file is exactly as fetched (its signature is over these bytes)")
    }

    @Test fun `25-2-1 a key the parser needs that is gone is named`() {
        val broken = text.replaceFirst("\"modelId\"", "\"model_id\"")
        val e = assertFailsWith<FormatException> { Snapshot.parse(broken) }
        assertTrue("modelId" in e.message!! && "models[0]" in e.message!!, e.message)
        val noModels = assertFailsWith<FormatException> { Snapshot.parse("""{"version":"1","generatedAt":"x","platforms":[],"models":[]}""") }
        assertTrue("empty" in noModels.message!!, noModels.message)
        assertFailsWith<FormatException> { Snapshot.parse("<html>not found</html>") }
        assertFailsWith<FormatException> { Snapshot.parse("""{"version":"1","generatedAt":"x","platforms":[]}""") }
    }

    @Test fun `25-2-1 a value of another type is a format error and new keys are ignored`() {
        val row = """{"platform":"groq","modelId":"m","displayName":"M","intelligenceRank":1,"sizeLabel":"Small","limits":{"rpm":1,"rpd":null,"tpm":null,"tpd":null},"contextWindow":8,"enabled":true,"supportsTools":true,"quirks":[],"aNewKey":{"x":1}}"""
        val ok = Snapshot.parse("""{"version":"1","generatedAt":"2026-01-01T00:00:00Z","platforms":[{"id":"groq","name":"Groq"}],"models":[$row],"somethingNew":[1,2]}""")
        assertEquals(1, ok.models.size)
        val bad = row.replace("\"rank\"", "").replace("\"intelligenceRank\":1", "\"intelligenceRank\":\"best\"")
        val e = assertFailsWith<FormatException> { Snapshot.parse("""{"version":"1","generatedAt":"x","platforms":[],"models":[$bad]}""") }
        assertTrue("intelligenceRank" in e.message!!, e.message)
    }

    @Test fun `25-2-1 a vocabulary change in the tiers is noticed`() {
        val relabelled = text.replace(Regex("\"sizeLabel\":\\s*\"(Frontier|Large|Medium|Small)\""), "\"sizeLabel\":\"Tier9\"")
        val e = assertFailsWith<FormatException> { Snapshot.parse(relabelled) }
        assertTrue("sizeLabel" in e.message!!, e.message)
    }
}

/** SHA-256 of [bytes] as lower-case hex (the JVM's, for tests: the library itself carries no crypto). */
internal fun sha256(bytes: ByteArray): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
