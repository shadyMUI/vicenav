package com.vicemaps.vicenav.i18n

import com.vicemaps.vicenav.widget.LaunchActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Checks on the XML resources, which the Kotlin sources cannot guarantee. */
class ResourceStringsTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).firstOrNull { it.exists() }
        ?: error("App resources not found from ${File(".").absolutePath}")

    private fun elements(file: File, tag: String): List<Element> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName(tag)
        return List(nodes.length) { nodes.item(it) as Element }
    }

    private fun strings(folder: String): Map<String, String> =
        res.resolve(folder).listFiles().orEmpty()
            .filter { it.extension == "xml" }
            .flatMap { elements(it, "string") }
            .associate { it.getAttribute("name") to it.textContent }

    @Test
    fun `every string resource exists in English and Italian`() {
        val english = strings("values")
        val italian = strings("values-it")
        assertTrue(english.size > 5)
        assertEquals(english.keys, italian.keys)
        assertTrue((english.values + italian.values).none { it.isBlank() })
    }

    @Test
    fun `every app language has its resources and is offered in the system settings`() {
        val codes = AppLanguage.entries.map { it.code }.filter { it.isNotEmpty() }.toSet()
        assertEquals(codes, elements(res.resolve("xml/locales_config.xml"), "locale").map { it.getAttribute("android:name") }.toSet())
        for (code in codes - "en") {
            val texts = strings("values-$code")
            assertEquals(code, strings("values").keys, texts.keys)
            assertTrue(code, texts.values.none { it.isBlank() })
        }
    }

    @Test
    fun `launcher shortcuts use the same actions as the widget`() {
        val shortcuts = elements(res.resolve("xml/shortcuts.xml"), "intent").map { it.getAttribute("android:action") }
        assertEquals(listOf(LaunchActions.SEARCH, LaunchActions.HOME, LaunchActions.WORK), shortcuts)
        assertEquals(shortcuts.toSet(), LaunchActions.ALL)
    }
}
