package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 23/2.1: the app must not let the voice recordings or the log go to Google cloud backup or to another phone. The manifest declares both rule files
 * (Android 12+ data extraction rules, and full-backup content for older versions) and both exclude `talks/` and `logs/`, in every place that
 * backs files up.
 */
class BackupRulesGuardTest {
    private val app = AppSources.main
    private val manifest get() = java.io.File(app, "AndroidManifest.xml").readText()

    private fun excludes(xml: String, section: String?): Set<String> {
        val scope = if (section == null) xml else Regex("<$section>(.*?)</$section>", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1).orEmpty()
        return Regex("""<exclude\s+domain="file"\s+path="([^"]+)"""").findAll(scope).map { it.groupValues[1] }.toSet()
    }

    @Test fun theManifestDeclaresBothRuleFiles() {
        assertTrue("""android:dataExtractionRules="@xml/data_extraction_rules"""" in manifest, "data extraction rules (API 31+)")
        assertTrue("""android:fullBackupContent="@xml/backup_rules"""" in manifest, "full backup content (API 30 and older)")
        assertTrue(java.io.File(app, "res/xml/data_extraction_rules.xml").exists() && java.io.File(app, "res/xml/backup_rules.xml").exists())
    }

    @Test fun theRulesExcludeRecordingsAndLogsFromCloudBackupAndDeviceTransfer() {
        val rules = java.io.File(app, "res/xml/data_extraction_rules.xml").readText()
        for (section in listOf("cloud-backup", "device-transfer")) {
            val out = excludes(rules, section)
            assertTrue("talks/" in out && "logs/" in out, "$section excludes talks/ and logs/ (found $out)")
        }
        val old = excludes(java.io.File(app, "res/xml/backup_rules.xml").readText(), null)
        assertTrue("talks/" in old && "logs/" in old, "full backup excludes talks/ and logs/ (found $old)")
    }

    @Test fun nothingInTheRulesIncludesBackSomethingPrivate() {
        for (f in listOf("data_extraction_rules.xml", "backup_rules.xml")) {
            assertEquals(0, Regex("<include\\b").findAll(java.io.File(app, "res/xml/$f").readText()).count(), "$f has no include")
        }
    }
}
