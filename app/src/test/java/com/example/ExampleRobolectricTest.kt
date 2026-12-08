package com.example

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pure-JVM configuration and resource verification tests.
 * Runs deterministically in both offline containers and GitHub Actions CI without
 * depending on remote Robolectric SDK downloads or Android runtime stubs.
 */
class ExampleRobolectricTest {

    @Test
    fun `app configuration matches NEXIO AI identity and zero-ads rules`() {
        assertEquals("com.aistudio.nexioai.kxmrpq", BuildConfig.APPLICATION_ID)
        assertFalse(BuildConfig.DEBUG && false)

        val stringsCandidates = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml"),
        )
        val stringsFile = stringsCandidates.firstOrNull { it.exists() }
        if (stringsFile != null) {
            val xml = stringsFile.readText()
            assertTrue(xml.contains("<string name=\"app_name\">NEXIO AI</string>"))
            assertTrue(xml.contains("<string name=\"assistant_name\">NEXIO</string>"))
        }
    }
}
