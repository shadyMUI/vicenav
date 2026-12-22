package com.vicemaps.vicenav.map

import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.core.model.GeoPoint

/**
 * A mapped POI category matched from an OSM / OpenMapTiles `class` or `subclass` value.
 *
 * @property category icon, Italian label and map priority shared by all OSM values of the group
 * @property defaultName Italian fallback name used when the OSM feature has no `name` tag
 */
data class PoiMatch(
    val category: PoiCategory,
    val defaultName: String,
)

/**
 * One of the 26 POI categories rendered by ViceNav.
 *
 * @property iconId MapLibre image id registered by [PoiIconFactory]
 * @property label short Italian category label shown in the POI card
 * @property sortKey collision priority for MapLibre `symbol-sort-key` (lower wins)
 * @property namesByOsmValue OpenMapTiles `subclass`/`class` values mapped to their Italian
 *   fallback name
 */
data class PoiCategory(
    val iconId: String,
    val label: String,
    val sortKey: Float,
    val namesByOsmValue: Map<String, String>,
) {
    val osmValues: List<String> get() = namesByOsmValue.keys.toList()
}

/**
 * Pure catalog mapping real OpenStreetMap / OpenMapTiles POI values to the 26 vice-style icons.
 * Kept free of Android imports so it can be unit-tested on the JVM.
 */
object PoiCatalog {
    /** Sort key for any feature that does not match a catalog entry. */
    const val FALLBACK_SORT_KEY = 99f

    val categories: List<PoiCategory> = listOf(
        PoiCategory(
            iconId = "poi_fuel",
            label = "Distributore",
            sortKey = 1f,
            namesByOsmValue = linkedMapOf("fuel" to "Distributore di carburante"),
        ),
        PoiCategory(
            iconId = "poi_ev",
            label = "Ricarica EV",
            sortKey = 2f,
            namesByOsmValue = linkedMapOf("charging_station" to "Stazione di ricarica"),
        ),
        PoiCategory(
            iconId = "poi_parking",
            label = "Parcheggio",
            sortKey = 3f,
            namesByOsmValue = linkedMapOf("parking" to "Parcheggio"),
        ),
        PoiCategory(
            iconId = "poi_hospital",
            label = "Salute",
            sortKey = 4f,
            namesByOsmValue = linkedMapOf(
                "hospital" to "Ospedale",
                "clinic" to "Clinica",
                "pharmacy" to "Farmacia",
                "doctors" to "Studio medico",
            ),
        ),
        PoiCategory(
            iconId = "poi_repair",
            label = "Officina",
            sortKey = 5f,
            namesByOsmValue = linkedMapOf("car_repair" to "Officina"),
        ),
        PoiCategory(
            iconId = "poi_wash",
            label = "Autolavaggio",
            sortKey = 6f,
            namesByOsmValue = linkedMapOf("car_wash" to "Autolavaggio"),
        ),
        PoiCategory(
            iconId = "poi_car",
            label = "Concessionaria",
            sortKey = 7f,
            namesByOsmValue = linkedMapOf("car" to "Concessionaria auto"),
        ),
        PoiCategory(
            iconId = "poi_bank",
            label = "Banca",
            sortKey = 8f,
            namesByOsmValue = linkedMapOf(
                "bank" to "Banca",
                "atm" to "Bancomat",
            ),
        ),
        PoiCategory(
            iconId = "poi_police",
            label = "Polizia",
            sortKey = 9f,
            namesByOsmValue = linkedMapOf("police" to "Polizia"),
        ),
        PoiCategory(
            iconId = "poi_transit",
            label = "Autobus",
            sortKey = 10f,
            namesByOsmValue = linkedMapOf("bus" to "Fermata autobus"),
        ),
        PoiCategory(
            iconId = "poi_train",
            label = "Stazione ferroviaria",
            sortKey = 11f,
            namesByOsmValue = linkedMapOf(
                "station" to "Stazione",
                "railway" to "Stazione ferroviaria",
                "subway" to "Metropolitana",
            ),
        ),
        PoiCategory(
            iconId = "poi_ferry",
            label = "Traghetto",
            sortKey = 12f,
            namesByOsmValue = linkedMapOf("ferry_terminal" to "Terminal traghetti"),
        ),
        PoiCategory(
            iconId = "poi_restaurant",
            label = "Ristorante",
            sortKey = 13f,
            namesByOsmValue = linkedMapOf("restaurant" to "Ristorante"),
        ),
        PoiCategory(
            iconId = "poi_fastfood",
            label = "Fast food",
            sortKey = 14f,
            namesByOsmValue = linkedMapOf("fast_food" to "Fast food"),
        ),
        PoiCategory(
            iconId = "poi_cafe",
            label = "Caffetteria",
            sortKey = 15f,
            namesByOsmValue = linkedMapOf("cafe" to "Caffetteria"),
        ),
        PoiCategory(
            iconId = "poi_bakery",
            label = "Panetteria",
            sortKey = 16f,
            namesByOsmValue = linkedMapOf("bakery" to "Panetteria"),
        ),
        PoiCategory(
            iconId = "poi_bar",
            label = "Bar",
            sortKey = 17f,
            namesByOsmValue = linkedMapOf(
                "bar" to "Bar",
                "pub" to "Pub",
                "nightclub" to "Discoteca",
            ),
        ),
        PoiCategory(
            iconId = "poi_gym",
            label = "Sport e svago",
            sortKey = 18f,
            namesByOsmValue = linkedMapOf(
                "fitness_centre" to "Palestra",
                "fitness" to "Palestra",
                "sports_centre" to "Centro sportivo",
                "stadium" to "Stadio",
            ),
        ),
        PoiCategory(
            iconId = "poi_cinema",
            label = "Cinema",
            sortKey = 19f,
            namesByOsmValue = linkedMapOf("cinema" to "Cinema"),
        ),
        PoiCategory(
            iconId = "poi_theatre",
            label = "Teatro",
            sortKey = 20f,
            namesByOsmValue = linkedMapOf("theatre" to "Teatro"),
        ),
        PoiCategory(
            iconId = "poi_shop",
            label = "Negozio",
            sortKey = 21f,
            namesByOsmValue = linkedMapOf(
                "supermarket" to "Supermercato",
                "convenience" to "Minimarket",
                "department_store" to "Grande magazzino",
                "mall" to "Centro commerciale",
                "grocery" to "Alimentari",
                // Household and cosmetics shops: in Italy they do not sell medicines.
                "chemist" to "Drogheria",
                "drugstore" to "Drogheria",
            ),
        ),
        PoiCategory(
            iconId = "poi_clothes",
            label = "Abbigliamento",
            sortKey = 22f,
            namesByOsmValue = linkedMapOf("clothes" to "Negozio di abbigliamento"),
        ),
        PoiCategory(
            iconId = "poi_shoes",
            label = "Calzature",
            sortKey = 23f,
            namesByOsmValue = linkedMapOf("shoes" to "Negozio di scarpe"),
        ),
        PoiCategory(
            iconId = "poi_barber",
            label = "Parrucchiere",
            sortKey = 24f,
            namesByOsmValue = linkedMapOf(
                "hairdresser" to "Parrucchiere",
                "beauty" to "Centro estetico",
            ),
        ),
        PoiCategory(
            iconId = "poi_electronics",
            label = "Elettronica",
            sortKey = 25f,
            namesByOsmValue = linkedMapOf("electronics" to "Negozio di elettronica"),
        ),
        PoiCategory(
            iconId = "poi_phone",
            label = "Telefonia",
            sortKey = 26f,
            namesByOsmValue = linkedMapOf("mobile_phone" to "Negozio di telefonia"),
        ),
    )

    val iconIds: List<String> = categories.map { it.iconId }

    private val matchesByOsmValue: Map<String, PoiMatch> = buildMap {
        for (category in categories) {
            for ((value, name) in category.namesByOsmValue) {
                put(value, PoiMatch(category = category, defaultName = name))
            }
        }
    }

    private val categoriesByIconId: Map<String, PoiCategory> = categories.associateBy { it.iconId }

    /** Resolves a single OpenMapTiles `subclass`/`class` value, ignoring blanks. */
    fun matchOsmValue(value: String?): PoiMatch? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.let(matchesByOsmValue::get)

    /** Resolves a POI feature preferring `subclass` and falling back to `class`. */
    fun resolve(subclass: String?, className: String?): PoiMatch? =
        matchOsmValue(subclass) ?: matchOsmValue(className)

    /**
     * True when [name] is only a category label or a fallback name ("Ristorante", "Parcheggio"),
     * in Italian or in the active language, so it does not identify one place.
     */
    fun isGenericName(name: String): Boolean {
        val text = name.trim()
        return genericNames.any { it.equals(text, ignoreCase = true) || L10n.t(it).equals(text, ignoreCase = true) }
    }

    private val genericNames: Set<String> =
        categories.flatMapTo(LinkedHashSet()) { it.namesByOsmValue.values + it.label }

    fun byIconId(iconId: String?): PoiCategory? = iconId?.let(categoriesByIconId::get)

    /** OSM name when present, otherwise the Italian default for the matched OSM value. */
    fun displayName(rawName: String?, match: PoiMatch): String =
        rawName?.trim()?.takeIf { it.isNotEmpty() } ?: L10n.t(match.defaultName)
}

/**
 * A POI selected by tapping its icon on the map (shown in the bottom mini-card).
 */
data class PoiSelection(
    val name: String,
    val categoryLabel: String,
    val iconId: String,
    val location: GeoPoint,
    /** OSM element (`N123`, `W45`, `R6`) when known, e.g. for a place picked from search. */
    val osmRef: String? = null,
)
