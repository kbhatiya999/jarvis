package dev.freellm

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 25/2.2: the bundled catalogue is the file FreeLLMAPI signed. Its feed sends an Ed25519 signature over the exact bytes; the public key is the one pinned in FreeLLMAPI's own source
 * (`PINNED_CATALOG_PUBKEY` in `server/src/services/catalog-sync.ts`). If they rotate the key this fails and says so; if the file is edited by hand, it fails too.
 */
class SignatureTest {
    private val pinned = "MCowBQYDK2VwAyEAq9yv4+3EeyMHKsfVYBhkcz1lYgIXSUeHNnN6tNgYX3k="

    private fun verify(bytes: ByteArray, signatureBase64: String): Boolean {
        val key = KeyFactory.getInstance("Ed25519").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(pinned)))
        return Signature.getInstance("Ed25519").run { initVerify(key); update(bytes); verify(Base64.getDecoder().decode(signatureBase64)) }
    }

    @Test fun `25-2-2 the bundled catalogue verifies against FreeLLMAPI's pinned key`() {
        val text = BundledData.text("freellmapi-catalog.json")!!
        val source = assertNotNull(ModelCatalogue.bundledSource())
        assertTrue(verify(text.encodeToByteArray(), source.signature), "the signature does not match the bundled file: it was edited, or FreeLLMAPI rotated its catalogue key (check catalog-sync.ts in their repository)")
    }

    @Test fun `25-2-2 an edited file does not verify`() {
        val text = BundledData.text("freellmapi-catalog.json")!!
        val source = assertNotNull(ModelCatalogue.bundledSource())
        assertFalse(verify(text.replaceFirst("\"rpm\"", "\"rpx\"").encodeToByteArray(), source.signature))
    }
}
