package com.vicemaps.vicenav.ui.components

import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.i18n.L10n
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class FormattersTest {
    @Before
    fun italian() = L10n.apply(AppLanguage.ITALIAN)

    @After
    fun reset() = L10n.apply(AppLanguage.ITALIAN)

    @Test
    fun `distances just under a unit change roll over to the next unit`() {
        assertEquals("990 m", formatDistance(994.0))
        assertEquals("1,0 km", formatDistance(995.0))
        assertEquals("1,0 km", formatDistance(999.0))
        assertEquals("1,0 km", formatDistance(1000.0))
        assertEquals("99,9 km", formatDistance(99_940.0))
        assertEquals("100 km", formatDistance(99_960.0))
    }

    @Test
    fun `ratings use the decimal separator of the app language`() {
        assertEquals("4,5", formatRating(4.5f))
        L10n.apply(AppLanguage.ENGLISH)
        assertEquals("4.5", formatRating(4.5f))
    }
}
