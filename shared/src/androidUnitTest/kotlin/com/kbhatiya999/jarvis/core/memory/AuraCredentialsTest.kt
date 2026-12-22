package com.kbhatiya999.jarvis.core.memory

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 105/1.1: the text of Aura's credentials file fills the database-password form. Fake values only. */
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

    @Test fun readsAllFour() {
        val c = assertNotNull(AuraCredentials.parse(file))
        assertEquals("neo4j+s://abc12345.databases.neo4j.io", c.url)
        assertEquals("abc12345", c.user)
        assertEquals("fake-password_X-1", c.password)
        assertEquals("abc12345", c.database)
        assertTrue(c.usable)
    }

    @Test fun toleratesWindowsLinesQuotesAndSpaces() {
        val c = assertNotNull(AuraCredentials.parse("\uFEFF NEO4J_URI = \"neo4j+s://x.databases.neo4j.io\" \r\nNEO4J_PASSWORD='p=w'\r\n"))
        assertEquals("neo4j+s://x.databases.neo4j.io", c.url)
        assertEquals("p=w", c.password)
        assertNull(c.user)
    }

    @Test fun unrelatedTextIsNotCredentials() {
        assertNull(AuraCredentials.parse("hello world\nsome=thing"))
        assertFalse(assertNotNull(AuraCredentials.parse("NEO4J_USERNAME=a")).usable)
    }

    @Test fun connectorAddressIsWorkedOutFromTheDatabaseAddress() {
        val c = assertNotNull(AuraCredentials.parse(file))
        assertEquals("https://abc12345.mcp-instances.neo4j.io", c.mcpUrl)
        assertEquals("https://x1.mcp-instances.neo4j.io", AuraCredentials.mcpUrlFor(" neo4j+s://X1.databases.neo4j.io:7687/ "))
        assertNull(AuraCredentials.mcpUrlFor("bolt://localhost:7687"))
        assertNull(AuraCredentials.mcpUrlFor("neo4j+s://evil.example.com/.databases.neo4j.io"))
        assertEquals("https://zz9.mcp-instances.neo4j.io", AuraCredentials.parse("AURA_INSTANCEID=zz9")?.mcpUrl)
    }

    @Test fun savedCopyReadsBackTheSame() {
        val c = assertNotNull(AuraCredentials.parse(file))
        val back = assertNotNull(AuraCredentials.parse(c.toFileText()))
        assertEquals(c.url, back.url); assertEquals(c.password, back.password); assertEquals(c.user, back.user); assertEquals(c.database, back.database)
    }
}
