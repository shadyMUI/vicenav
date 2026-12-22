package com.vicemaps.vicenav.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoiCatalogTest {

    @Test
    fun `catalog has exactly the 26 requested icons with unique ids and osm values`() {
        assertEquals(26, PoiCatalog.categories.size)
        assertEquals(26, PoiCatalog.iconIds.toSet().size)

        val expectedIds = setOf(
            "poi_fuel", "poi_ev", "poi_repair", "poi_wash", "poi_car", "poi_restaurant",
            "poi_fastfood", "poi_cafe", "poi_bakery", "poi_bar", "poi_clothes", "poi_shoes",
            "poi_barber", "poi_shop", "poi_electronics", "poi_phone", "poi_transit", "poi_train",
            "poi_ferry", "poi_parking", "poi_bank", "poi_gym", "poi_cinema", "poi_theatre",
            "poi_hospital", "poi_police",
        )
        assertEquals(expectedIds, PoiCatalog.iconIds.toSet())

        val allValues = PoiCatalog.categories.flatMap { it.osmValues }
        assertEquals(allValues.size, allValues.toSet().size)
    }

    @Test
    fun `every requested osm value maps to the right icon`() {
        val expected = mapOf(
            "fuel" to "poi_fuel",
            "charging_station" to "poi_ev",
            "car_repair" to "poi_repair",
            "car" to "poi_car",
            "car_wash" to "poi_wash",
            "restaurant" to "poi_restaurant",
            "fast_food" to "poi_fastfood",
            "cafe" to "poi_cafe",
            "bakery" to "poi_bakery",
            "bar" to "poi_bar",
            "pub" to "poi_bar",
            "nightclub" to "poi_bar",
            "clothes" to "poi_clothes",
            "shoes" to "poi_shoes",
            "hairdresser" to "poi_barber",
            "beauty" to "poi_barber",
            "supermarket" to "poi_shop",
            "convenience" to "poi_shop",
            "department_store" to "poi_shop",
            "mall" to "poi_shop",
            "grocery" to "poi_shop",
            "electronics" to "poi_electronics",
            "mobile_phone" to "poi_phone",
            "bus" to "poi_transit",
            "station" to "poi_train",
            "railway" to "poi_train",
            "subway" to "poi_train",
            "ferry_terminal" to "poi_ferry",
            "parking" to "poi_parking",
            "bank" to "poi_bank",
            "atm" to "poi_bank",
            "fitness_centre" to "poi_gym",
            "fitness" to "poi_gym",
            "sports_centre" to "poi_gym",
            "stadium" to "poi_gym",
            "cinema" to "poi_cinema",
            "theatre" to "poi_theatre",
            "hospital" to "poi_hospital",
            "clinic" to "poi_hospital",
            "pharmacy" to "poi_hospital",
            "chemist" to "poi_shop",
            "drugstore" to "poi_shop",
            "doctors" to "poi_hospital",
            "police" to "poi_police",
        )
        for ((osmValue, iconId) in expected) {
            val match = PoiCatalog.matchOsmValue(osmValue)
            assertNotNull("missing mapping for $osmValue", match)
            assertEquals(osmValue, iconId, match!!.category.iconId)
        }
    }

    @Test
    fun `fixed activities have their own category, icon and label`() {
        val expected = mapOf(
            "car" to ("poi_car" to "Concessionaria"),
            "car_repair" to ("poi_repair" to "Officina"),
            "bakery" to ("poi_bakery" to "Panetteria"),
            "cafe" to ("poi_cafe" to "Caffetteria"),
            "bus" to ("poi_transit" to "Autobus"),
            "station" to ("poi_train" to "Stazione ferroviaria"),
            "railway" to ("poi_train" to "Stazione ferroviaria"),
            "subway" to ("poi_train" to "Stazione ferroviaria"),
            "ferry_terminal" to ("poi_ferry" to "Traghetto"),
            "cinema" to ("poi_cinema" to "Cinema"),
            "theatre" to ("poi_theatre" to "Teatro"),
            "clothes" to ("poi_clothes" to "Abbigliamento"),
            "shoes" to ("poi_shoes" to "Calzature"),
            "electronics" to ("poi_electronics" to "Elettronica"),
            "mobile_phone" to ("poi_phone" to "Telefonia"),
        )
        for ((osmValue, expectedPair) in expected) {
            val (iconId, label) = expectedPair
            val match = PoiCatalog.matchOsmValue(osmValue)
            assertNotNull("missing mapping for $osmValue", match)
            assertEquals(osmValue, iconId, match!!.category.iconId)
            assertEquals(osmValue, label, match.category.label)
            assertTrue(osmValue, match.defaultName.isNotBlank())
        }
    }

    @Test
    fun `unmapped values and blanks are ignored`() {
        assertNull(PoiCatalog.matchOsmValue("bench"))
        assertNull(PoiCatalog.matchOsmValue("waste_basket"))
        assertNull(PoiCatalog.matchOsmValue(""))
        assertNull(PoiCatalog.matchOsmValue("   "))
        assertNull(PoiCatalog.matchOsmValue(null))
        assertNull(PoiCatalog.resolve(subclass = "drinking_water", className = "amenity"))
    }

    @Test
    fun `resolve prefers subclass and falls back to class`() {
        assertEquals("poi_fastfood", PoiCatalog.resolve("fast_food", "restaurant")!!.category.iconId)
        // Unknown subclass falls back to class.
        assertEquals("poi_parking", PoiCatalog.resolve("parking_entrance", "parking")!!.category.iconId)
        // Blank subclass behaves like missing.
        assertEquals("poi_bar", PoiCatalog.resolve("  ", "bar")!!.category.iconId)
    }

    @Test
    fun `display name uses osm name or italian category fallback`() {
        val fuel = PoiCatalog.resolve("fuel", "fuel")!!
        assertEquals("Stazione Edison", PoiCatalog.displayName("  Stazione Edison ", fuel))
        assertEquals("Distributore di carburante", PoiCatalog.displayName("   ", fuel))
        assertEquals("Distributore di carburante", PoiCatalog.displayName(null, fuel))

        val bakery = PoiCatalog.resolve("bakery", "bakery")!!
        assertEquals("Panetteria", PoiCatalog.displayName(null, bakery))
        assertEquals("Panetteria", bakery.category.label)

        val phone = PoiCatalog.resolve("mobile_phone", "mobile_phone")!!
        assertEquals("Negozio di telefonia", PoiCatalog.displayName(null, phone))
        assertEquals("Telefonia", phone.category.label)

        val pharmacy = PoiCatalog.resolve("pharmacy", "pharmacy")!!
        assertEquals("Farmacia", PoiCatalog.displayName(null, pharmacy))
        assertEquals("Salute", pharmacy.category.label)
        assertEquals("poi_hospital", PoiCatalog.byIconId("poi_hospital")!!.iconId)
    }

    @Test
    fun `drugstores are not pharmacies and generic names are recognised`() {
        assertEquals("Drogheria", PoiCatalog.displayName(null, PoiCatalog.resolve("chemist", "shop")!!))
        assertTrue(PoiCatalog.isGenericName("Ristorante"))
        assertTrue(PoiCatalog.isGenericName(" parcheggio "))
        assertFalse(PoiCatalog.isGenericName("Ristorante La Pace"))
    }

    @Test
    fun `driving essentials sort before shops and bars`() {
        val priorityIds = listOf("poi_fuel", "poi_ev", "poi_parking", "poi_hospital", "poi_repair")
        val leisureIds = listOf("poi_shop", "poi_fastfood", "poi_cafe", "poi_bar", "poi_gym", "poi_clothes", "poi_barber")

        val highestPriority = priorityIds.maxOf { PoiCatalog.byIconId(it)!!.sortKey }
        val lowestLeisure = leisureIds.minOf { PoiCatalog.byIconId(it)!!.sortKey }

        assertTrue("driving POIs ($highestPriority) must beat shops ($lowestLeisure)", highestPriority < lowestLeisure)
        assertEquals(PoiCatalog.categories.size, PoiCatalog.categories.map { it.sortKey }.toSet().size)
    }
}
