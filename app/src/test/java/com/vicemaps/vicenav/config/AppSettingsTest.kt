package com.vicemaps.vicenav.config

import com.vicemaps.vicenav.core.model.GeoPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSettingsTest {
    private val here = GeoPoint(45.0, 9.0)
    private val tenMetersAway = GeoPoint(45.00009, 9.0)

    private fun saved(id: String, title: String, kind: SavedPlaceKind = SavedPlaceKind.FAVORITE) =
        SavedPlace(id = id, title = title, subtitle = "", location = here, kind = kind)

    @Test
    fun `neighbouring shops are different favourites`() {
        val places = listOf(saved("N1", "Bar Sport"))
        assertNull(places.findFavorite("N2", "Panetteria", tenMetersAway))
        assertNotNull(places.findFavorite("N1", "Bar Sport", tenMetersAway))
        assertNotNull("same place mapped twice", places.findFavorite("W9", "bar sport", tenMetersAway))
        assertNotNull("dropped pin on the place", places.findFavorite(null, "Via Roma", tenMetersAway))
    }

    @Test
    fun `the exact element wins over a near one and home is never a favourite`() {
        val places = listOf(saved("fav-1", "Pin"), saved("N7", "Museo"))
        assertEquals("N7", places.findFavorite("N7", "Museo", tenMetersAway)?.id)
        assertNull(listOf(saved("N1", "Casa mia", SavedPlaceKind.HOME)).findFavorite("N1", "Casa mia", here))
    }

    @Test
    fun `recent searches are unique, clean and limited`() {
        val texts = listOf("pizza", "bar").withRecentSearch("  PIZZA ")
        assertEquals(listOf("PIZZA", "bar"), texts)
        assertEquals(texts, texts.withRecentSearch("  "))
        val many = (1..20).fold(emptyList<String>()) { list, i -> list.withRecentSearch("q$i") }
        assertEquals(MAX_RECENT_SEARCHES, many.size)
        assertEquals("q20", many.first())
    }

    @Test
    fun `an interrupted trip is offered only for a few hours`() {
        val trip = ResumableTrip(RecentDestination("a", "A", "", here), savedAtMillis = 1_000_000L)
        assertTrue(trip.isFresh(1_000_000L + 60_000L))
        assertFalse(trip.isFresh(1_000_000L + ResumableTrip.MAX_AGE_MILLIS + 1))
        assertFalse("clock moved back", trip.isFresh(999_999L))
    }

    @Test
    fun `settings survive a round trip and old or unknown fields`() {
        val settings = AppSettings(voiceVolume = 0.5f, recentSearches = listOf("bar"), savedPlaces = listOf(saved("N1", "Bar")))
        assertEquals(settings, SettingsJson.decodeOrNull(SettingsJson.encode(settings)))
        val old = SettingsJson.decodeOrNull("""{"mockMode":true,"gone":1,"themeMode":"NEVER_EXISTED"}""")!!
        assertTrue(old.mockMode)
        assertEquals(ThemeMode.AUTO, old.themeMode)
        assertEquals(1f, old.voiceVolume)
        assertNull(SettingsJson.decodeOrNull("{broken"))
    }
}
