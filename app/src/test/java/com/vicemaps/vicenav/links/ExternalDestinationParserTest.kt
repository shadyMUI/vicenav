package com.vicemaps.vicenav.links

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.links.ExternalDestination.Point
import com.vicemaps.vicenav.links.ExternalDestination.Query
import com.vicemaps.vicenav.routing.TravelMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExternalDestinationParserTest {
    private val duomo = GeoPoint(45.4642, 9.19)

    private fun uri(text: String) = ExternalDestinationParser.parseUri(text)

    @Test
    fun `geo links give a point, a named point or a search`() {
        assertEquals(Point(duomo), uri("geo:45.4642,9.19"))
        assertEquals(Point(duomo), uri("geo:45.4642,9.19?z=17"))
        assertEquals(Point(duomo), uri("geo:45.4642,9.19;u=35"))
        assertEquals(Point(duomo, "Duomo di Milano"), uri("geo:0,0?q=45.4642,9.19(Duomo+di+Milano)"))
        assertEquals(Query("Via Roma 1, Torino"), uri("geo:0,0?q=Via%20Roma%201%2C%20Torino"))
    }

    @Test
    fun `empty or impossible geo links are refused`() {
        assertNull(uri("geo:0,0"))
        assertNull(uri("geo:"))
        assertNull(uri("geo:95.0,9.0"))
        assertNull(uri("geo:0,0?q=45.0,200.0"))
        assertNull(uri("mailto:a@b.it"))
        assertNull(uri(""))
    }

    @Test
    fun `google navigation links ask for directions with their travel mode`() {
        assertEquals(Point(duomo, mode = TravelMode.FOOT, directions = true), uri("google.navigation:q=45.4642,9.19&mode=w"))
        assertEquals(Point(duomo, mode = TravelMode.BIKE, directions = true), uri("google.navigation:q=45.4642,9.19&mode=b"))
        assertEquals(Point(duomo, directions = true), uri("google.navigation:///?q=45.4642,9.19"))
        assertEquals(Query("Stazione Centrale Milano"), uri("google.navigation:q=Stazione+Centrale+Milano"))
        assertNull(uri("google.navigation:mode=d"))
    }

    @Test
    fun `openstreetmap links use the marker before the visible area`() {
        assertEquals(Point(duomo), uri("https://www.openstreetmap.org/?mlat=45.4642&mlon=9.19#map=17/45.0/9.0"))
        assertEquals(Point(duomo), uri("https://www.openstreetmap.org/#map=17/45.4642/9.19"))
        assertEquals(Query("Piazza Navona"), uri("https://www.openstreetmap.org/search?query=Piazza%20Navona"))
        assertNull(uri("https://www.openstreetmap.org/about"))
    }

    @Test
    fun `google maps links use the pin, the destination, the text and then the camera`() {
        assertEquals(
            Point(duomo, "Duomo di Milano"),
            uri("https://www.google.com/maps/place/Duomo+di+Milano/@45.0,9.0,17z/data=!3m1!4b1!3d45.4642!4d9.19"),
        )
        assertEquals(Point(duomo, directions = true), uri("https://www.google.com/maps/dir/?api=1&destination=45.4642,9.19"))
        assertEquals(Query("Roma"), uri("https://www.google.com/maps/dir/Milano/Roma/@43.6,10.8,7z/data=!4m2!4m1!3e0"))
        assertEquals(Point(duomo, directions = true), uri("https://www.google.com/maps/dir//45.4642,9.19/@43.6,10.8,7z"))
        assertNull(uri("https://www.google.com/maps/dir/@43.6,10.8,7z"))
        assertEquals(Point(duomo), uri("https://maps.google.com/?q=45.4642,9.19"))
        assertEquals(Point(duomo), uri("https://www.google.it/maps/@45.4642,9.19,15z"))
        assertEquals(Query("pizzeria roma"), uri("https://www.google.com/maps/search/?api=1&query=pizzeria+roma"))
    }

    @Test
    fun `other sites are never read as maps`() {
        assertNull(uri("https://example.com/maps?q=45.4642,9.19"))
        assertNull(uri("https://openstreetmap.org.evil.example/?mlat=45.4&mlon=9.1"))
        assertNull(uri("https://www.google.com/search?q=roma"))
    }

    @Test
    fun `shared text prefers the link, then coordinates, then the first line`() {
        assertEquals(
            Point(duomo),
            ExternalDestinationParser.parseSharedText("Ci vediamo qui: https://www.openstreetmap.org/?mlat=45.4642&mlon=9.19."),
        )
        assertEquals(Point(duomo), ExternalDestinationParser.parseSharedText(" 45.4642, 9.19 "))
        assertEquals(
            Query("Trattoria da Mario"),
            ExternalDestinationParser.parseSharedText("Trattoria da Mario\nhttps://maps.app.goo.gl/abc"),
        )
        assertNull(ExternalDestinationParser.parseSharedText("  \n "))
        assertNull(ExternalDestinationParser.parseSharedText("https://example.com/x"))
    }

    @Test
    fun `a very long shared text is shortened`() {
        val query = ExternalDestinationParser.parseSharedText("a".repeat(5_000)) as Query
        assertEquals(200, query.text.length)
    }

    @Test
    fun `typed coordinates are read in the usual notations`() {
        val parse = ExternalDestinationParser::parseCoordinates
        assertEquals(duomo, parse("45.4642,9.19"))
        assertEquals(duomo, parse("45.4642 9.19"))
        assertEquals(duomo, parse("(45.4642; 9.19)"))
        assertEquals(duomo, parse("45,4642 9,19"))
        assertEquals(GeoPoint(-33.5, -70.25), parse("-33.5, -70.25"))
        val dms = parse("""45°27'51.1"N 9°11'24.0"E""")!!
        assertEquals(45.46419, dms.lat, 0.0001)
        assertEquals(9.19, dms.lon, 0.0001)
        assertEquals(-9.5, parse("""38°30'00"N 9°30'00"O""")!!.lon, 0.0001)
    }

    @Test
    fun `addresses and numbers are not coordinates`() {
        val parse = ExternalDestinationParser::parseCoordinates
        listOf("Via Roma 12", "20 30", "20121 Milano", "91.5, 9.0", "45.1", "SS36", "", "12, 14").forEach {
            assertNull(it, parse(it))
        }
    }
}
