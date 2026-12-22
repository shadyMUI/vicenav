package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.i18n.L10n
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Category search typed in the app language. */
class LocalKeywordsTest {
    @After
    fun italian() = L10n.apply(AppLanguage.ITALIAN)

    private fun tag(language: AppLanguage, query: String): String? {
        L10n.apply(language)
        return NearbyCategories.forQuery(query)?.osmTag
    }

    @Test
    fun `places are found with the words of each language`() {
        assertEquals("amenity:pharmacy", tag(AppLanguage.GERMAN, "Apotheke in der Nähe"))
        assertEquals("amenity:pharmacy", tag(AppLanguage.FRENCH, "pharmacie près de moi"))
        assertEquals("amenity:pharmacy", tag(AppLanguage.SPANISH, "farmacia más cercana"))
        assertEquals("amenity:pharmacy", tag(AppLanguage.PORTUGUESE, "farmácia perto de mim"))
        assertEquals("amenity:fuel", tag(AppLanguage.GERMAN, "Tankstelle"))
        assertEquals("amenity:fuel", tag(AppLanguage.FRENCH, "station-service"))
        assertEquals("amenity:fuel", tag(AppLanguage.SPANISH, "gasolinera"))
        assertEquals("amenity:fuel", tag(AppLanguage.PORTUGUESE, "posto de gasolina"))
        assertEquals("shop:bakery", tag(AppLanguage.GERMAN, "Bäckerei"))
        assertEquals("shop:bakery", tag(AppLanguage.FRENCH, "boulangerie"))
        assertEquals("amenity:parking", tag(AppLanguage.SPANISH, "aparcamiento"))
        assertEquals("amenity:parking", tag(AppLanguage.PORTUGUESE, "estacionamento"))
    }

    @Test
    fun `typos are tolerated and Italian keywords still work`() {
        assertEquals("amenity:pharmacy", tag(AppLanguage.GERMAN, "Apoteke"))
        assertEquals("amenity:pharmacy", tag(AppLanguage.FRENCH, "pharmcie"))
        assertEquals("amenity:pharmacy", tag(AppLanguage.ENGLISH, "pharmcy"))
        assertEquals("amenity:fuel", tag(AppLanguage.FRENCH, "benzinaio"))
    }

    @Test
    fun `suggestions are shown and searchable in the app language`() {
        L10n.apply(AppLanguage.GERMAN)
        val labels = NearbyCategories.suggestionsFor("apot")
        assertTrue(labels.toString(), labels.any { L10n.t(it) == "Apotheke" })
        for (language in AppLanguage.entries - AppLanguage.SYSTEM) {
            L10n.apply(language)
            for (prefix in listOf("ap", "ba", "pa", "re", "su", "ta", "me", "ho", "es", "ph", "fa")) {
                for (label in NearbyCategories.suggestionsFor(prefix)) {
                    assertEquals("$language: $label", true, NearbyCategories.match(label)?.exact)
                    assertEquals("$language: ${L10n.t(label)}", true, NearbyCategories.match(L10n.t(label))?.exact)
                }
            }
        }
    }

    /** A translated category must lead to the same places as its Italian keyword. */
    @Test
    fun `every local keyword points to a known Italian keyword`() {
        for (language in AppLanguage.entries) {
            for ((italian, words) in L10n.searchKeywords(language)) {
                L10n.apply(AppLanguage.ITALIAN)
                assertTrue("$language: $italian", NearbyCategories.normalize(italian) in NearbyCategories.keywords)
                val expected = NearbyCategories.forQueryAll(italian)
                L10n.apply(language)
                for (word in words) {
                    assertTrue("$language: $word", NearbyCategories.forQueryAll(word).any { it in expected })
                }
            }
        }
    }
}
