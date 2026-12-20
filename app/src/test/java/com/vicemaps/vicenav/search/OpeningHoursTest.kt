package com.vicemaps.vicenav.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class OpeningHoursTest {
    // 2026-12-21 is a Monday.
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 12, 21 + day, hour, minute)

    @Test
    fun `weekday ranges with lunch and dinner`() {
        val hours = "Tu-Su 12:00-14:30, 19:00-23:00"
        assertFalse(OpeningHours.statusAt(hours, at(0, 13))!!.isOpen) // Monday closed
        val lunch = OpeningHours.statusAt(hours, at(1, 13))!!
        assertTrue(lunch.isOpen)
        assertEquals("Aperto · chiude alle 14:30", lunch.label)
        val afternoon = OpeningHours.statusAt(hours, at(1, 16))!!
        assertFalse(afternoon.isOpen)
        assertEquals("Chiuso · apre alle 19:00", afternoon.label)
        assertEquals("Chiuso · apre domani alle 12:00", OpeningHours.statusAt(hours, at(0, 23, 30))!!.label)
    }

    @Test
    fun `wrapping day ranges off days and midnight`() {
        val hours = "Mo-Sa 19:30-24:00; We off; Su 12:30-15:30,19:30-24:00"
        assertTrue(OpeningHours.statusAt(hours, at(0, 23, 59))!!.isOpen)
        assertFalse(OpeningHours.statusAt(hours, at(2, 20))!!.isOpen) // Wednesday off
        assertTrue(OpeningHours.statusAt("We-Mo 12:00-20:30; Tu 12:00-15:00", at(0, 19))!!.isOpen) // We-Mo wraps
        assertFalse(OpeningHours.statusAt("We-Mo 12:00-20:30; Tu 12:00-15:00", at(1, 19))!!.isOpen)
        val lateBar = "Fr,Sa 18:00-02:00"
        assertTrue(OpeningHours.statusAt(lateBar, at(5, 1))!!.isOpen) // Saturday 01:00 from Friday
        assertEquals("Aperto · chiude alle 02:00", OpeningHours.statusAt(lateBar, at(5, 1))!!.label)
    }

    @Test
    fun `additional rules spaces and holidays`() {
        val hours = "Mo,We-Fr 19:00-23:30, Sa,Su 12:30-15:30, Sa 19:00-24:00, Su 19:00-23:00"
        assertTrue(OpeningHours.statusAt(hours, at(5, 13))!!.isOpen)
        assertTrue(OpeningHours.statusAt(hours, at(5, 21))!!.isOpen) // additional rule keeps lunch
        assertFalse(OpeningHours.statusAt(hours, at(1, 21))!!.isOpen) // Tuesday not listed
        assertTrue(OpeningHours.statusAt("We, Th 06:00-16:00; Fr, Sa 06:00-16:00, 18:00-23:00", at(4, 19))!!.isOpen)
        assertTrue(OpeningHours.statusAt("Mo-Fr 10:00-13:30; Sa 10:00-19:30; PH off", at(0, 11))!!.isOpen)
    }

    @Test
    fun `always open and unsupported syntax`() {
        val always = OpeningHours.statusAt("24/7", at(3, 3))!!
        assertTrue(always.isOpen)
        assertEquals("Aperto 24 ore su 24", always.label)
        assertTrue(OpeningHours.statusAt("Mo-Su 09:00-23:00", at(6, 22))!!.isOpen)
        assertNull(OpeningHours.statusAt("Jun-Sep Mo-Su 10:00-20:00", at(0, 12)))
        assertNull(OpeningHours.statusAt("sunrise-sunset", at(0, 12)))
        assertNull(OpeningHours.statusAt(null, at(0, 12)))
        assertNull(OpeningHours.statusAt("", at(0, 12)))
    }

    @Test
    fun `lookup answer maps osm refs to hours and batches the request`() {
        val body = """
            [
              {"osm_type": "node", "osm_id": 2066108535, "extratags": {"opening_hours": "Mo-Su 12:00-23:00", "cuisine": "ice_cream"}},
              {"osm_type": "way", "osm_id": 294267544, "extratags": {}},
              {"osm_type": "relation", "osm_id": 7, "extratags": null}
            ]
        """.trimIndent()
        assertEquals(mapOf("N2066108535" to "Mo-Su 12:00-23:00"), OpeningHoursRepository.parse(body))
        val url = OpeningHoursRepository(client = okhttp3.OkHttpClient()).buildUrl(listOf("N1", "W2"))
        assertEquals("N1,W2", url.queryParameter("osm_ids"))
        assertEquals("1", url.queryParameter("extratags"))
    }

    @Test
    fun `next opening on another weekday uses its name`() {
        assertEquals("Chiuso · apre mer alle 12:00", OpeningHours.statusAt("We-Su 12:00-15:00", at(0, 16))!!.label)
    }
}
