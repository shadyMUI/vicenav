package com.vicemaps.vicenav.i18n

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
        assertTrue(L10n.resolveEnglish(AppLanguage.SYSTEM, Locale.GERMANY))
        assertFalse(L10n.resolveEnglish(AppLanguage.ITALIAN, Locale.US))
        assertTrue(L10n.resolveEnglish(AppLanguage.ENGLISH, Locale.ITALY))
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
        val sources = listOf(File("src/main/java"), File("app/src/main/java")).firstOrNull { it.exists() } ?: return
        val call = Regex("""(?<![A-Za-z0-9_])(?:L10n\.)?[tf]\(\s*"((?:[^"\\]|\\.)*)"""")
        val missing = sortedSetOf<String>()
        sources.walkTopDown().filter { it.extension == "kt" && it.parentFile.name != "i18n" }.forEach { file ->
            val text = file.readText()
            if (!text.contains("L10n")) return@forEach
            call.findAll(text).forEach { match ->
                val key = match.groupValues[1].replace("\\\"", "\"").replace("\\n", "\n").replace("\\$", "$")
                if (key.contains("\${")) return@forEach // runtime template, checked by hand
                if (key !in EnglishTexts.map) missing.add("${file.name}: $key")
            }
        }
        assertTrue("Missing English texts:\n" + missing.joinToString("\n"), missing.isEmpty())
    }
}
