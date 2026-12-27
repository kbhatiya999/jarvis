package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import com.kbhatiya999.jarvis.core.FakePlatform
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Core safety checks that protect privacy, backup exclusion, TLS trust, accessibility scope, and
 * persisted Payment-pause / reminder-mark keys (no data loss across upgrades).
 */
class CoreSafetyGuardTest {
    private val app = AppSources.main
    private val res = AppSources.res
    private val manifest get() = AppSources.manifest.readText()

    private fun backupExcludes(xml: String, section: String?): Set<String> {
        val scope = if (section == null) xml else Regex("<$section>(.*?)</$section>", RegexOption.DOT_MATCHES_ALL)
            .find(xml)?.groupValues?.get(1).orEmpty()
        return Regex("""<exclude\s+domain="file"\s+path="([^"]+)"""").findAll(scope).map { it.groupValues[1] }.toSet()
    }

    /** Behaviour remake of PreferencesDietGuardTest's storage-key check (Payment pause + already-reminded marks). */
    @Test fun appStateAndPaymentPauseKeysPersistAcrossUpgrades() {
        val platform = FakePlatform()
        val memStore = platform.store("jarvis_memory")
        var bumps = 0
        val state = AppStateStore(memStore) { bumps++ }

        state.paymentUntilMs = 1_700_000_000_000L
        state.paymentSavedListen = "hyper"
        state.paymentOverPending = true
        state.morningDay = "2026-12-22"
        state.morningPendingUntil = 1_700_000_010_000L
        state.waitingRaised = setOf("w1", "w2")
        state.bandEndKey = "2026-12-22:evening"
        state.dailyNoticeDay = "2026-12-22"
        state.neglectStart = 123L
        state.neglectSent = "n1"
        state.neglectSentAt = 456L

        assertEquals("1700000000000", memStore.get("payment_until"))
        assertEquals("hyper", memStore.get("payment_saved_listen"))
        assertEquals("true", memStore.get("payment_over_pending"))
        assertEquals("2026-12-22", memStore.get("morning_day"))
        assertEquals("1700000010000", memStore.get("morning_pending_until"))
        assertEquals(setOf("w1", "w2"), memStore.get("waiting_raised")?.split('\n')?.toSet())
        assertEquals("2026-12-22:evening", memStore.get("band_end_key"))
        assertEquals("2026-12-22", memStore.get("daily_notice_day"))
        assertEquals("123", memStore.get("neglect_start"))
        assertEquals("n1", memStore.get("neglect_sent"))
        assertEquals("456", memStore.get("neglect_sent_at"))
        assertTrue(bumps >= 11)

        // Fresh reader sees the same values from the backing store.
        val reloaded = AppStateStore(memStore) {}
        assertEquals(1_700_000_000_000L, reloaded.paymentUntilMs)
        assertEquals("hyper", reloaded.paymentSavedListen)
        assertTrue(reloaded.paymentOverPending)
        assertEquals(setOf("w1", "w2"), reloaded.waitingRaised)

        // Invalid paymentSavedListen degrades safely to "off".
        memStore.set("payment_saved_listen", "unknown")
        assertEquals("off", reloaded.paymentSavedListen)

        val activeStore = platform.store("jarvis_active")
        ActiveStateStore(activeStore).lastPromptAt = 999L
        assertEquals("999", activeStore.get("last_prompt_at"))
        assertEquals(999L, ActiveStateStore(activeStore).lastPromptAt)
    }

    /** Smallest XML/manifest check: impossible via Kotlin public APIs. Recordings and logs never go to cloud backup or device transfer. */
    @Test fun backupRulesExcludeRecordingsAndLogs() {
        val m = manifest
        assertTrue("""android:dataExtractionRules="@xml/data_extraction_rules"""" in m, "data extraction rules (API 31+)")
        assertTrue("""android:fullBackupContent="@xml/backup_rules"""" in m, "full backup content (API 30-)")

        val rules = File(res, "xml/data_extraction_rules.xml").readText()
        for (section in listOf("cloud-backup", "device-transfer")) {
            val out = backupExcludes(rules, section)
            assertTrue("talks/" in out && "logs/" in out, "$section must exclude talks/ and logs/ (found $out)")
        }
        val legacy = backupExcludes(File(res, "xml/backup_rules.xml").readText(), null)
        assertTrue("talks/" in legacy && "logs/" in legacy, "full backup must exclude talks/ and logs/ (found $legacy)")

        for (f in listOf("data_extraction_rules.xml", "backup_rules.xml")) {
            assertEquals(0, Regex("<include\\b").findAll(File(res, "xml/$f").readText()).count(), "$f must have no <include>")
        }
    }

    /** Smallest XML/manifest/PEM check: impossible via Kotlin public APIs. Keeps SSL.com 2022 root trusted for neo4j.io on Android <= 13. */
    @Test fun tlsTrustConfigBundlesSslCom2022RootForNeo4j() {
        assertTrue("""android:networkSecurityConfig="@xml/network_security_config"""" in manifest)
        val xml = File(res, "xml/network_security_config.xml").readText()
        assertTrue("""<domain includeSubdomains="true">neo4j.io</domain>""" in xml)
        assertTrue("""<certificates src="system" />""" in xml)
        assertTrue("""<certificates src="@raw/sslcom_tls_rsa_root_ca_2022" />""" in xml)

        val pem = File(res, "raw/sslcom_tls_rsa_root_ca_2022.pem")
        assertTrue(pem.isFile, "PEM missing: ${pem.path}")
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(pem.inputStream()) as X509Certificate
        assertTrue("CN=SSL.com TLS RSA Root CA 2022" in cert.subjectX500Principal.name)
    }

    /** Smallest XML/manifest check: impossible via Kotlin public APIs. Accessibility limited to Chrome; no calendar or Bluetooth connect permissions. */
    @Test fun accessibilityAndManifestKeepMinimalPrivacyScope() {
        val m = manifest
        assertEquals(1, m.split("BIND_ACCESSIBILITY_SERVICE").size - 1, "exactly one AccessibilityService")
        assertFalse("_CALENDAR" in m, "no phone calendar permission")
        assertFalse("BLUETOOTH_CONNECT" in m, "no BLUETOOTH_CONNECT permission")

        val xml = File(res, "xml/gemini_account_watcher.xml").readText()
        assertTrue("com.android.chrome" in xml && "firefox" !in xml && "brave" !in xml)
    }

    @Test fun aChoiceWhoseSwitchWasRemovedGoesBackToTheDefaultOnce() {
        val platform = com.kbhatiya999.jarvis.core.FakePlatform()
        val settings = MemorySettings(platform, { null }) {}
        settings.proactive = false
        settings.powerful = true
        settings.resetLimitsOnce()
        // 145/40.118: speak up stays off once the person turned it off.
        kotlin.test.assertFalse(settings.proactive)
        kotlin.test.assertFalse(settings.powerful)
    }
}
