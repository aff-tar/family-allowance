package com.familyallowance.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class StringResourcesParityTest {

    private val placeholderRegex = Regex("%\\d+\\$[sd]")

    @Test
    fun englishAndHebrewStringsHaveExactKeyAndPlaceholderParity() {
        val enFile = locateResFile("src/main/res/values/strings.xml")
        val heFile = locateResFile("src/main/res/values-iw/strings.xml")

        val enStrings = parseStrings(enFile)
        val heStrings = parseStrings(heFile)

        val missingInHe = enStrings.keys - heStrings.keys
        val extraInHe = heStrings.keys - enStrings.keys

        assertTrue("Missing Hebrew keys: $missingInHe", missingInHe.isEmpty())
        assertTrue("Extra Hebrew keys: $extraInHe", extraInHe.isEmpty())

        for ((key, enValue) in enStrings) {
            val heValue = heStrings.getValue(key)
            assertTrue("Blank Hebrew value for key '$key'", heValue.isNotBlank())
            val enPlaceholders = placeholderRegex.findAll(enValue).map { it.value }.sorted().toList()
            val hePlaceholders = placeholderRegex.findAll(heValue).map { it.value }.sorted().toList()
            assertEquals("Placeholder mismatch for key '$key'", enPlaceholders, hePlaceholders)
        }
    }

    private fun locateResFile(relative: String): File {
        val direct = File(relative)
        if (direct.exists()) return direct
        val fromRoot = File("app/$relative")
        assertTrue("Could not find $relative", fromRoot.exists())
        return fromRoot
    }

    private fun parseStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            map[el.getAttribute("name")] = el.textContent
        }
        return map
    }
}
