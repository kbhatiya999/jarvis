package com.kbhatiya999.jarvis.core.memory

import com.kbhatiya999.jarvis.core.AppSources
import java.io.File
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Regression guard: Android <= 13 devices lack `SSL.com TLS RSA Root CA 2022` in `/system/etc/security/cacerts`,
 * so `neo4j.io` (MCP & Aura DB endpoints) must stay trusted via `network_security_config.xml`.
 */
class TlsTrustGuardTest {
    private val appRes = AppSources.res
    private val manifest = AppSources.manifest

    @Test fun neo4jUsesBundledSslCom2022RootAlongsideSystemCAs() {
        val m = manifest.readText()
        assertTrue("android:networkSecurityConfig=\"@xml/network_security_config\"" in m, "AndroidManifest must reference network_security_config")

        val xml = File(appRes, "xml/network_security_config.xml").readText()
        assertTrue("<domain includeSubdomains=\"true\">neo4j.io</domain>" in xml, "neo4j.io domain config required")
        assertTrue("<certificates src=\"system\" />" in xml, "must retain system trust anchors")
        assertTrue("<certificates src=\"@raw/sslcom_tls_rsa_root_ca_2022\" />" in xml, "must bundle SSL.com 2022 root CA")

        val pem = File(appRes, "raw/sslcom_tls_rsa_root_ca_2022.pem")
        assertTrue(pem.isFile, "PEM certificate missing at ${pem.path}")
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(pem.inputStream()) as X509Certificate
        assertTrue("CN=SSL.com TLS RSA Root CA 2022" in cert.subjectX500Principal.name, "unexpected subject: ${cert.subjectX500Principal}")
    }
}
