package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Aura credentials parsing, URL derivation and round-trip (fake values only). */
class AuraCredentialsTest {
    private val file = """
        # Wait a few minutes before connecting using these details.
        NEO4J_URI=neo4j+s://abc12345.databases.neo4j.io
        NEO4J_USERNAME=abc12345
        NEO4J_PASSWORD=fake-password_X-1
        NEO4J_DATABASE=abc12345
        AURA_INSTANCEID=abc12345
        AURA_INSTANCENAME=Instance01
    """.trimIndent()

    @Test fun parsesValidAndToleratesFormattingRejectsJunkAndRoundTrips() {
        val c = assertNotNull(AuraCredentials.parse(file))
        assertEquals("neo4j+s://abc12345.databases.neo4j.io", c.url)
        assertEquals("abc12345", c.user)
        assertEquals("fake-password_X-1", c.password)
        assertEquals("abc12345", c.database)
        assertTrue(c.usable)
        assertEquals("https://abc12345.mcp-instances.neo4j.io", c.mcpUrl)

        val messy = assertNotNull(AuraCredentials.parse("\uFEFF NEO4J_URI = \"neo4j+s://x.databases.neo4j.io\" \r\nNEO4J_PASSWORD='p=w'\r\n"))
        assertEquals("neo4j+s://x.databases.neo4j.io", messy.url)
        assertEquals("p=w", messy.password)
        assertNull(messy.user)

        assertNull(AuraCredentials.parse("hello world\nsome=thing"))
        assertFalse(assertNotNull(AuraCredentials.parse("NEO4J_USERNAME=a")).usable)

        assertEquals("https://x1.mcp-instances.neo4j.io", AuraCredentials.mcpUrlFor(" neo4j+s://X1.databases.neo4j.io:7687/ "))
        assertNull(AuraCredentials.mcpUrlFor("bolt://localhost:7687"))
        assertNull(AuraCredentials.mcpUrlFor("neo4j+s://evil.example.com/.databases.neo4j.io"))
        assertEquals("https://zz9.mcp-instances.neo4j.io", AuraCredentials.parse("AURA_INSTANCEID=zz9")?.mcpUrl)

        val back = assertNotNull(AuraCredentials.parse(c.toFileText()))
        assertEquals(c.url, back.url)
        assertEquals(c.password, back.password)
        assertEquals(c.user, back.user)
        assertEquals(c.database, back.database)
    }
}
