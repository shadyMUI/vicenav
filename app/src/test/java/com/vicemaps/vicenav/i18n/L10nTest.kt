package com.vicemaps.vicenav.i18n

import com.vicemaps.vicenav.config.MapLayerMode
import com.vicemaps.vicenav.map.PoiCatalog
import com.vicemaps.vicenav.routing.TravelMode
import com.vicemaps.vicenav.routing.WeatherCodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class L10nTest {
    @After
    fun backToItalian() = L10n.apply(AppLanguage.ITALIAN)

    @Test
    fun `system language follows the phone and explicit choices win`() {
        assertFalse(L10n.resolveEnglish(AppLanguage.SYSTEM, Locale.ITALY))
        assertTrue(L10n.resolveEnglish(AppLanguage.SYSTEM, Locale.US))
        assertTrue(L10n.resolveEnglish(AppLanguage.SYSTEM, Locale.JAPAN))
        assertFalse(L10n.resolveEnglish(AppLanguage.ITALIAN, Locale.US))
        assertTrue(L10n.resolveEnglish(AppLanguage.ENGLISH, Locale.ITALY))
        assertEquals(AppLanguage.GERMAN, L10n.resolve(AppLanguage.SYSTEM, Locale.GERMANY))
        assertEquals(AppLanguage.FRENCH, L10n.resolve(AppLanguage.SYSTEM, Locale.CANADA_FRENCH))
        assertEquals(AppLanguage.SPANISH, L10n.resolve(AppLanguage.SYSTEM, Locale("es", "MX")))
        assertEquals(AppLanguage.PORTUGUESE, L10n.resolve(AppLanguage.SYSTEM, Locale("pt", "PT")))
        assertEquals(AppLanguage.PORTUGUESE, L10n.resolve(AppLanguage.PORTUGUESE, Locale.ITALY))
    }

    @Test
    fun `texts switch language and fill placeholders`() {
        L10n.apply(AppLanguage.ITALIAN)
        assertEquals("Lingua", L10n.t("Lingua"))
        L10n.apply(AppLanguage.ENGLISH)
        assertEquals("Language", L10n.t("Lingua"))
        assertEquals("Testo senza traduzione", L10n.t("Testo senza traduzione"))
        assertEquals(Locale.UK, L10n.locale)
    }

    /**
     * Every literal passed to `L10n.t("...")`, `t("...")`, `L10n.f("...")` or `f("...")` in the
     * app sources must have an English entry, so no Italian text leaks into the English UI.
     */
    @Test
    fun `every translated text has an English version`() {
        val sources = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.exists() }
            ?: error("App sources not found from ${File(".").absolutePath}")
        val call = Regex("""(?<![A-Za-z0-9_])(?:L10n\.)?[tf]\(\s*"((?:[^"\\]|\\.)*)"""")
        val missing = sortedSetOf<String>()
        var checked = 0
        sources.walkTopDown().filter { it.extension == "kt" && it.parentFile.name != "i18n" }.forEach { file ->
            val text = file.readText()
            if (!text.contains("L10n")) return@forEach
            call.findAll(text).forEach { match ->
                val key = match.groupValues[1].replace("\\\"", "\"").replace("\\n", "\n").replace("\\$", "$")
                if (key.contains("\${")) return@forEach // runtime template, checked by hand
                checked++
                if (key !in EnglishTexts.map) missing.add("${file.name}: $key")
            }
        }
        assertTrue("Missing English texts:\n" + missing.joinToString("\n"), missing.isEmpty())
        assertTrue("No translated text found in the sources", checked > 100)
    }

    private val translated = AppLanguage.entries - setOf(AppLanguage.SYSTEM, AppLanguage.ITALIAN, AppLanguage.ENGLISH)

    @Test
    fun `every language has the same texts and placeholders as English`() {
        val number = Regex("""\{\d\}""")
        fun placeholders(text: String) = number.findAll(text).map { it.value }.toSortedSet()
        for (language in translated) {
            val texts = L10n.texts(language)
            assertEquals("$language keys", EnglishTexts.map.keys, texts.keys)
            for ((key, text) in texts) {
                assertTrue("$language: $key is blank", text.isNotBlank())
                assertEquals("$language: $key", placeholders(key), placeholders(text))
                assertEquals("$language: $key ends with a space", key.endsWith(" "), text.endsWith(" "))
            }
        }
    }

    @Test
    fun `placeholders inside a name are left alone`() {
        L10n.apply(AppLanguage.ITALIAN)
        assertEquals("Usa la corsia {1} di 2, da sinistra", L10n.f("Usa la corsia {0} di {1}, da sinistra", "{1}", 2))
    }

    /** Texts that reach [L10n.t] through a variable, which the scan above cannot see. */
    @Test
    fun `labels and messages translated at runtime have an English version`() {
        val routing = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.exists() }
            ?.resolve("com/vicemaps/vicenav/routing")
            ?: error("App sources not found from ${File(".").absolutePath}")
        val message = Regex("""(?:RoutingException\(\s*|const val [A-Z_]*(?:MESSAGE|NOT_FOUND)[A-Z_]* = )"([^"$]+)"""")
        val routingMessages = routing.walkTopDown().filter { it.extension == "kt" }
            .flatMap { file -> message.findAll(file.readText()).map { it.groupValues[1] } }
            .filterNot { it.startsWith("OSRM") } // technical, never shown as is
            .toList()
        assertTrue("No routing message found in the sources", routingMessages.size > 5)

        val keys = buildSet {
            PoiCatalog.categories.forEach { category ->
                add(category.label)
                addAll(category.namesByOsmValue.values)
            }
            TravelMode.entries.forEach { mode ->
                add(mode.label)
                add(mode.chipLabel)
            }
            MapLayerMode.entries.forEach { add(it.label) }
            (0..99).forEach { add(WeatherCodes.italian(it)) }
            addAll(routingMessages)
        }
        val missing = keys.filterNot { it in EnglishTexts.map }.sorted()
        assertTrue("Missing English texts:\n" + missing.joinToString("\n"), missing.isEmpty())
    }
}
