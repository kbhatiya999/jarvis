package dev.freellm

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Core catalogue & snapshot integrity: Ed25519 signature, untrusted snapshot parsing, overrides, and provider specs. */
class SnapshotTest {
    private val text = BundledData.text("freellmapi-catalog.json") ?: error("the bundled freellmapi-catalog.json is missing")
    private val snapshot = Snapshot.parse(text)
    private val pinned = "MCowBQYDK2VwAyEAq9yv4+3EeyMHKsfVYBhkcz1lYgIXSUeHNnN6tNgYX3k="
    private fun ref(p: Provider, id: String) = ModelRef(p, id)
    private val qwen = ref(Provider.GROQ, "qwen/qwen3.8-27b")
    private val g120 = ref(Provider.GROQ, "openai/gpt-oss-120b")

    private fun verify(bytes: ByteArray, signatureBase64: String): Boolean {
        val key = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(pinned)))
        return Signature.getInstance("Ed25519").run { initVerify(key); update(bytes); verify(Base64.getDecoder().decode(signatureBase64)) }
    }

    @Test fun bundledCatalogueVerifiesEd25519SignatureAndRejectsTampering() {
        val source = assertNotNull(ModelCatalogue.bundledSource())
        assertTrue(verify(text.encodeToByteArray(), source.signature))
        assertFalse(verify(text.replaceFirst("\"rpm\"", "\"rpx\"").encodeToByteArray(), source.signature))
    }

    @Test fun bundledCatalogueSourceAndProviderSpecsAgree() {
        assertTrue(snapshot.models.size > 100 && snapshot.platforms.size > 20)
        assertEquals("monthly", snapshot.tier)
        for (p in Provider.entries) {
            assertTrue(p.snapshotId in snapshot.platforms)
            val rows = snapshot.models.filter { it.platform == p.snapshotId && it.isChat }
            assertTrue(rows.any { it.hasKnownTier && it.enabled && it.supportsTools }, p.label)
            val spec = ProviderSpecs.of(p)
            assertEquals(p.baseUrl, spec.baseUrl)
            assertEquals(if (p.perModelLimit) Counting.PER_MODEL else Counting.PER_ACCOUNT, spec.counting)
        }
        val source = assertNotNull(ModelCatalogue.bundledSource())
        assertEquals(snapshot.version, source.snapshotVersion)
        val sha = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(sha, source.sha256)
    }

    @Test fun snapshotParseRejectsMissingKeyWrongTypeAndUnknownTier() {
        val row = """{"platform":"groq","modelId":"m","displayName":"M","intelligenceRank":1,"sizeLabel":"Small","limits":{"rpm":1,"rpd":null,"tpm":null,"tpd":null},"contextWindow":8,"enabled":true,"supportsTools":true,"quirks":[],"aNewKey":{"x":1}}"""
        assertEquals(1, Snapshot.parse("""{"version":"1","generatedAt":"2026-01-01T00:00:00Z","platforms":[{"id":"groq","name":"Groq"}],"models":[$row],"somethingNew":[1,2]}""").models.size)

        val broken = listOf(
            text.replaceFirst("\"modelId\"", "\"model_id\"") to "modelId",
            """{"version":"1","generatedAt":"x","platforms":[],"models":[]}""" to "empty",
            "<html>not found</html>" to "",
            """{"version":"1","generatedAt":"x","platforms":[]}""" to "",
            """{"version":"1","generatedAt":"x","platforms":[],"models":[${row.replace("\"intelligenceRank\":1", "\"intelligenceRank\":\"best\"")}]}""" to "intelligenceRank",
            text.replace(Regex("\"sizeLabel\":\\s*\"(Frontier|Large|Medium|Small)\""), "\"sizeLabel\":\"Tier9\"") to "sizeLabel",
        )
        for ((input, expected) in broken) {
            val e = assertFailsWith<FormatException> { Snapshot.parse(input) }
            if (expected.isNotEmpty()) assertTrue(expected in e.message!!, "$expected not in ${e.message}")
        }
    }

    @Test fun overridesLayerDisableAndRejectUnknownModelOrTypo() {
        val c = ModelCatalogue.bundled(TestCatalogue.overrides, select = ModelCatalogue.Select.LISTED)
        assertEquals(7_000, c.of(qwen)!!.limits.itpm)
        assertNull(c.of(qwen)!!.limits.tpm)
        assertEquals(TestCatalogue.overrides.models.map { it.ref }, c.models.map { it.ref })
        assertTrue(ModelCatalogue.bundled(select = ModelCatalogue.Select.LISTED).models.isEmpty())

        assertFailsWith<FormatException> {
            ModelCatalogue.build(snapshot, null, listOf(Overrides(listOf(ModelOverride(Provider.GROQ, "gone/model-1", duties = setOf(Duty.HEAVY))))))
        }
        val first = Overrides(listOf(ModelOverride(Provider.GROQ, g120.id, limits = mapOf(Window.TPM to 5_000), label = "first")))
        val second = Overrides(listOf(ModelOverride(Provider.GROQ, g120.id, limits = mapOf(Window.TPM to 6_000, Window.RPM to null), label = "second")))
        val merged = ModelCatalogue.build(snapshot, null, listOf(first, second)).of(g120)!!
        assertEquals(6_000, merged.limits.tpm)
        assertNull(merged.limits.rpm)
        assertNull(ModelCatalogue.build(snapshot, null, listOf(Overrides(listOf(ModelOverride(Provider.GROQ, g120.id, disabled = true))))).of(g120))

        for (bad in listOf(
            """{"models":[{"provider":"GROQ","id":"x","limitz":{}}]}""",
            """{"models":[{"provider":"NOPE","id":"x"}]}""",
            """{"models":[{"provider":"GROQ","id":"x","limits":{"tpx":1}}]}""",
            """{"models":[{"provider":"GROQ"}]}""",
        )) assertFailsWith<FormatException> { Overrides.parse(bad) }
        assertTrue(ModelCatalogue.bundledOverrides().models.isNotEmpty())
    }

    @Test fun smallModelAndRequestCapFromCatalogue() {
        val c = TestCatalogue.catalogue
        assertTrue(c.small(g120) && c.small(qwen))
        assertFalse(c.small(ref(Provider.GEMINI, "gemini-3.8-flash")))
        assertEquals(8_000, c.requestCap(g120))
        assertEquals(7_000, c.requestCap(qwen))
        assertNull(c.requestCap(ref(Provider.GEMINI, "gemini-3.8-flash")))
        assertTrue(c.small(ref(Provider.GROQ, "not/listed")))
        assertFalse(c.small(ref(Provider.GEMINI, "not-listed")))
    }
}
