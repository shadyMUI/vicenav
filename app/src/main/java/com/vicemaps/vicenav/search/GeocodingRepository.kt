package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import com.vicemaps.vicenav.i18n.AppLanguage
import com.vicemaps.vicenav.i18n.EnglishTexts
import com.vicemaps.vicenav.i18n.L10n
import com.vicemaps.vicenav.net.HttpStatusException
import com.vicemaps.vicenav.net.ViceHttp
import com.vicemaps.vicenav.net.getText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlin.math.cos

/** Quick-access POI categories shown beneath the search bar in Explore mode. */
enum class QuickSearchCategory(
    val label: String,
    val primaryQuery: String,
    val primaryOsmTag: String,
    val fallbackQuery: String,
    val fallbackOsmTag: String,
    val iconId: String,
) {
    FUEL("Benzinaio", "fuel", "amenity:fuel", "benzinaio", "amenity:fuel", "poi_fuel"),
    PARKING("Parcheggio", "parking", "amenity:parking", "parcheggio", "amenity:parking", "poi_parking"),
    FOOD("Cibo", "restaurant", "amenity:restaurant", "fast food", "amenity:fast_food", "poi_restaurant"),
    CAFE("Bar", "bar", "amenity:bar", "cafe", "amenity:cafe", "poi_bar"),
    REPAIR("Officina", "car repair", "shop:car_repair", "officina", "shop:car_repair", "poi_repair"),
}

/**
 * A generic search term ("ristorante", "farmacia"...) mapped to an OSM category query that is
 * searched near the user, and to the icon shown on the place card.
 *
 * @property tileSubclasses OpenMapTiles `poi.subclass` values matched in the map tiles
 * @property tileClasses OpenMapTiles `poi.class` values matched in the map tiles (opt-in, broader)
 * @property nameHint when set, a tile POI must also contain this text in its name ("pizz", "sushi")
 */
data class NearbyPlaceCategory(
    val label: String,
    val searchQuery: String,
    val osmTag: String,
    val iconId: String,
    val useTagQuery: Boolean = true,
    val tileSubclasses: Set<String> = setOf(osmTag.substringAfter(':')),
    val tileClasses: Set<String> = emptySet(),
    val nameHint: String? = null,
) {
    fun matchesTilePoi(poi: TilePoi): Boolean {
        if (poi.subclass !in tileSubclasses && poi.className !in tileClasses) return false
        val hint = nameHint ?: return true
        val name = poi.name ?: return false
        return NearbyCategories.normalize(name).replace(" ", "").contains(hint)
    }
}

/**
 * How a typed query resolved to nearby categories.
 *
 * @property alias the keyword that matched (the corrected spelling when [exact] is false)
 * @property exact false when the match needed typo correction, so the text may also be a place name
 */
data class CategoryMatch(
    val categories: List<NearbyPlaceCategory>,
    val alias: String,
    val exact: Boolean,
)

/**
 * Generic place terms, in Italian, in English and in the app language, resolved to nearby POI categories.
 *
 * A keyword can map to several categories at once (like Google Maps: "cibo" shows restaurants,
 * supermarkets, fast food, bakeries and ice cream shops). Matching ignores accents, articles and
 * proximity phrases, and tolerates small typos (e.g. "ristornte", "benzinao").
 */
object NearbyCategories {
    private val combiningMarks = Regex("\\p{M}+")
    private val whitespace = Regex("\\s+")
    private val nonAlnum = Regex("[^a-z0-9&]+")
    private val proximityPhrases = listOf(
        "vicino a me", "qui vicino", "nei dintorni", "nelle vicinanze", "in zona", "dintorni",
        "vicino", "vicini", "vicina", "vicine", "intorno",
        "near me", "nearby", "around me", "around",
    )
    private val localProximityPhrases = mapOf(
        AppLanguage.SPANISH to listOf("mas cercano", "mas cercana", "mas cerca", "cerca de mi", "cerca de aqui", "por aqui", "cerca", "cercano", "cercana", "cercanos", "cercanas"),
        AppLanguage.FRENCH to listOf("le plus proche", "la plus proche", "les plus proches", "pres de moi", "pres d ici", "autour de moi", "a proximite", "a cote", "proche", "proches"),
        AppLanguage.GERMAN to listOf("in meiner nahe", "in der nahe", "in der umgebung", "nahe", "nachste", "nachster", "nachstes"),
        AppLanguage.PORTUGUESE to listOf("mais proximo", "mais proxima", "perto de mim", "perto daqui", "por aqui", "perto", "proximo", "proxima", "proximos", "proximas"),
    )
    private val localFillerWords = mapOf(
        AppLanguage.SPANISH to setOf("el", "los", "las", "de", "en", "donde", "hay", "mejor", "mejores", "buen", "bueno", "abierto", "abierta", "abiertos", "ahora", "buscar", "encontrar"),
        AppLanguage.FRENCH to setOf("les", "des", "du", "de", "d", "en", "ou", "trouver", "meilleur", "meilleurs", "meilleure", "bon", "bonne", "ouvert", "ouverte", "ouverts", "maintenant", "chercher"),
        AppLanguage.GERMAN to setOf("der", "die", "das", "ein", "eine", "einen", "wo", "ist", "beste", "bester", "bestes", "gute", "guter", "gutes", "offen", "geoffnet", "jetzt", "suche", "finde"),
        AppLanguage.PORTUGUESE to setOf("o", "os", "as", "um", "uma", "do", "da", "de", "em", "no", "na", "onde", "tem", "melhor", "melhores", "bom", "boa", "aberto", "aberta", "abertos", "agora", "buscar", "procurar"),
    )
    private val fillerWords = setOf(
        "un", "uno", "una", "il", "lo", "la", "l", "i", "gli", "le",
        "dei", "degli", "delle", "del", "della", "dello", "di", "da", "in", "a",
        "al", "allo", "alla", "ai", "agli", "alle", "per", "con", "su",
        "dove", "miglior", "migliore", "migliori", "buon", "buono", "buoni", "buone",
        "qualche", "aperto", "aperti", "aperta", "aperte", "ora", "adesso",
        "cercare", "cerco", "trovare", "trovami", "mostrami",
        "the", "best", "open", "now", "find", "search",
    )

    private val restaurant = NearbyPlaceCategory(
        "Ristorante", "restaurant", "amenity:restaurant", "poi_restaurant",
        tileSubclasses = setOf("restaurant", "food_court"),
    )
    private val pizzeria = NearbyPlaceCategory(
        "Pizzeria", "pizzeria", "amenity:restaurant", "poi_restaurant", useTagQuery = false,
        tileSubclasses = setOf("restaurant", "fast_food"), nameHint = "pizz",
    )
    private val sushi = NearbyPlaceCategory(
        "Sushi", "sushi", "amenity:restaurant", "poi_restaurant", useTagQuery = false,
        tileSubclasses = setOf("restaurant", "fast_food"), nameHint = "sushi",
    )
    private val kebab = NearbyPlaceCategory(
        "Kebab", "kebab", "amenity:fast_food", "poi_fastfood", useTagQuery = false,
        tileSubclasses = setOf("restaurant", "fast_food"), nameHint = "kebab",
    )
    private val burger = NearbyPlaceCategory(
        "Hamburger", "burger", "amenity:fast_food", "poi_fastfood", useTagQuery = false,
        tileSubclasses = setOf("restaurant", "fast_food"), nameHint = "burger",
    )
    private val fastFood = NearbyPlaceCategory(
        "Fast food", "fast food", "amenity:fast_food", "poi_fastfood",
        tileSubclasses = setOf("fast_food", "food_court"),
    )
    private val bar = NearbyPlaceCategory("Bar", "bar", "amenity:bar", "poi_bar")
    private val pub = NearbyPlaceCategory("Pub", "pub", "amenity:pub", "poi_bar")
    private val nightclub = NearbyPlaceCategory("Discoteca", "nightclub", "amenity:nightclub", "poi_bar")
    private val cafe = NearbyPlaceCategory("Caffetteria", "cafe", "amenity:cafe", "poi_cafe")
    private val iceCream = NearbyPlaceCategory("Gelateria", "ice cream", "amenity:ice_cream", "poi_cafe")
    private val bakery = NearbyPlaceCategory(
        "Panetteria", "bakery", "shop:bakery", "poi_bakery",
        tileSubclasses = setOf("bakery", "pastry", "confectionery"),
    )
    private val hotel = NearbyPlaceCategory(
        "Hotel", "hotel", "tourism:hotel", "poi_place",
        tileSubclasses = setOf("hotel", "motel", "guest_house", "hostel"),
    )
    private val fuel = NearbyPlaceCategory("Benzinaio", "fuel", "amenity:fuel", "poi_fuel")
    private val evCharging = NearbyPlaceCategory("Ricarica EV", "charging station", "amenity:charging_station", "poi_ev")
    private val carWash = NearbyPlaceCategory("Autolavaggio", "car wash", "amenity:car_wash", "poi_wash")
    private val parking = NearbyPlaceCategory("Parcheggio", "parking", "amenity:parking", "poi_parking")
    private val repair = NearbyPlaceCategory("Officina", "car repair", "shop:car_repair", "poi_repair")
    private val pharmacy = NearbyPlaceCategory("Farmacia", "pharmacy", "amenity:pharmacy", "poi_hospital")

    /** Shops selling some medicines: mapped as `shop=chemist`, like plain drugstores. */
    private val parapharmacy = NearbyPlaceCategory(
        "Parafarmacia", "pharmacy", "amenity:pharmacy", "poi_hospital",
        tileSubclasses = setOf("chemist", "pharmacy"),
    )
    private val hospital = NearbyPlaceCategory("Ospedale", "hospital", "amenity:hospital", "poi_hospital")
    private val doctors = NearbyPlaceCategory(
        "Medico", "doctors", "amenity:doctors", "poi_hospital",
        tileSubclasses = setOf("doctors", "clinic"),
    )
    private val dentist = NearbyPlaceCategory("Dentista", "dentist", "amenity:dentist", "poi_hospital")
    private val vet = NearbyPlaceCategory("Veterinario", "veterinary", "amenity:veterinary", "poi_hospital")
    private val supermarket = NearbyPlaceCategory(
        "Supermercato", "supermarket", "shop:supermarket", "poi_shop",
        tileSubclasses = setOf("supermarket", "convenience"),
    )
    private val greengrocer = NearbyPlaceCategory("Fruttivendolo", "greengrocer", "shop:greengrocer", "poi_shop")
    private val butcher = NearbyPlaceCategory("Macelleria", "butcher", "shop:butcher", "poi_shop")
    private val tobacco = NearbyPlaceCategory("Tabaccheria", "tobacco", "shop:tobacco", "poi_shop")
    private val newsagent = NearbyPlaceCategory(
        "Edicola", "newsagent", "shop:newsagent", "poi_shop",
        tileSubclasses = setOf("newsagent", "kiosk"),
    )
    private val clothes = NearbyPlaceCategory("Abbigliamento", "clothes", "shop:clothes", "poi_clothes")
    private val shoes = NearbyPlaceCategory("Calzature", "shoes", "shop:shoes", "poi_shoes")
    private val electronics = NearbyPlaceCategory("Elettronica", "electronics", "shop:electronics", "poi_electronics")
    private val phoneShop = NearbyPlaceCategory("Telefonia", "mobile phone", "shop:mobile_phone", "poi_phone")
    private val books = NearbyPlaceCategory("Libreria", "books", "shop:books", "poi_shop")
    private val hardware = NearbyPlaceCategory(
        "Ferramenta", "hardware", "shop:hardware", "poi_shop",
        tileSubclasses = setOf("hardware", "doityourself"),
    )
    private val florist = NearbyPlaceCategory("Fiorista", "florist", "shop:florist", "poi_shop")
    private val optician = NearbyPlaceCategory("Ottico", "optician", "shop:optician", "poi_shop")
    private val laundry = NearbyPlaceCategory(
        "Lavanderia", "laundry", "shop:laundry", "poi_shop",
        tileSubclasses = setOf("laundry", "dry_cleaning"),
    )
    private val hairdresser = NearbyPlaceCategory("Parrucchiere", "hairdresser", "shop:hairdresser", "poi_barber")
    private val bank = NearbyPlaceCategory("Banca", "bank", "amenity:bank", "poi_bank")
    private val atm = NearbyPlaceCategory("Bancomat", "atm", "amenity:atm", "poi_bank")
    private val police = NearbyPlaceCategory("Polizia", "police", "amenity:police", "poi_police")
    private val gym = NearbyPlaceCategory(
        "Palestra", "gym", "leisure:fitness_centre", "poi_gym",
        tileSubclasses = setOf("fitness_centre", "fitness", "sports_centre"),
    )
    private val cinema = NearbyPlaceCategory("Cinema", "cinema", "amenity:cinema", "poi_cinema")
    private val theatre = NearbyPlaceCategory("Teatro", "theatre", "amenity:theatre", "poi_theatre")
    private val museum = NearbyPlaceCategory(
        "Museo", "museum", "tourism:museum", "poi_place",
        tileSubclasses = setOf("museum", "gallery"),
    )
    private val park = NearbyPlaceCategory(
        "Parco", "park", "leisure:park", "poi_place",
        tileSubclasses = setOf("park", "garden"),
    )
    private val church = NearbyPlaceCategory(
        "Chiesa", "church", "amenity:place_of_worship", "poi_place",
        // Churches mapped without a religion keep the generic subclass.
        tileSubclasses = setOf("christian", "place_of_worship"),
    )

    /** The OSM tag covers every religion, so the backup geocoders search by name. */
    private val mosque = NearbyPlaceCategory(
        "Moschea", "moschea", "amenity:place_of_worship", "poi_place", useTagQuery = false,
        tileSubclasses = setOf("muslim"),
    )
    private val worship = NearbyPlaceCategory(
        "Luogo di culto", "place of worship", "amenity:place_of_worship", "poi_place",
        tileClasses = setOf("place_of_worship"),
    )
    private val school = NearbyPlaceCategory(
        "Scuola", "school", "amenity:school", "poi_place",
        tileSubclasses = setOf("school", "kindergarten"),
    )
    private val toilets = NearbyPlaceCategory("Bagni pubblici", "toilets", "amenity:toilets", "poi_place")
    private val train = NearbyPlaceCategory(
        "Stazione", "train station", "railway:station", "poi_train",
        tileSubclasses = setOf("station", "halt"),
    )
    private val busStop = NearbyPlaceCategory("Fermata autobus", "bus stop", "highway:bus_stop", "poi_transit")
    private val post = NearbyPlaceCategory("Ufficio postale", "post office", "amenity:post_office", "poi_place")

    /** Alias as written below, accents included, with a capital letter ("caffe" → "Caffè"). */
    private val aliasLabels = HashMap<String, String>()

    private val aliases: Map<String, List<NearbyPlaceCategory>> = buildMap {
        fun add(categories: List<NearbyPlaceCategory>, vararg terms: String) {
            for (term in terms) {
                val key = normalize(term)
                put(key, categories)
                aliasLabels[key] = term.replaceFirstChar { it.uppercase() }
            }
        }

        fun add(category: NearbyPlaceCategory, vararg terms: String) = add(listOf(category), *terms)

        add(restaurant, "ristorante", "ristoranti", "restaurant", "restaurants", "trattoria", "trattorie", "osteria", "osterie")
        add(pizzeria, "pizzeria", "pizzerie", "pizza", "pizze")
        add(sushi, "sushi", "giapponese", "ristorante giapponese")
        add(kebab, "kebab", "kebap", "doner")
        add(burger, "hamburger", "hamburgeria", "burger")
        add(fastFood, "fast food", "fastfood")
        add(listOf(bar, cafe, pub), "bar", "bars")
        add(pub, "pub", "birreria", "birrerie", "birra")
        add(nightclub, "discoteca", "discoteche", "nightclub", "locale notturno")
        add(cafe, "caffè", "caffetteria", "cafe", "coffee")
        add(iceCream, "gelateria", "gelaterie", "gelato", "gelati", "ice cream")
        add(bakery, "panetteria", "panetterie", "panificio", "forno", "pasticceria", "pasticcerie", "bakery")
        add(hotel, "hotel", "albergo", "alberghi", "B&B", "bed and breakfast", "ostello", "dormire", "pernottare")
        add(
            fuel,
            "benzinaio", "benzinai", "benzina", "carburante", "distributore", "distributori",
            "fuel", "gas station", "stazione di servizio", "gasolio",
        )
        add(evCharging, "ricarica", "ricarica EV", "colonnina", "colonnine", "colonnina elettrica", "charging station")
        add(carWash, "autolavaggio", "lavaggio auto", "car wash")
        add(parking, "parcheggio", "parcheggi", "parking", "posteggio")
        add(repair, "officina", "officine", "autofficina", "meccanico", "meccanici", "car repair", "gommista")
        add(pharmacy, "farmacia", "farmacie", "pharmacy")
        add(parapharmacy, "parafarmacia", "parafarmacie")
        add(hospital, "ospedale", "ospedali", "hospital", "pronto soccorso")
        add(doctors, "medico", "medici", "dottore", "ambulatorio", "clinica", "doctor")
        add(dentist, "dentista", "dentisti", "dentist")
        add(vet, "veterinario", "veterinari")
        add(supermarket, "supermercato", "supermercati", "supermarket", "alimentari", "minimarket", "market")
        add(greengrocer, "fruttivendolo", "frutta e verdura")
        add(butcher, "macelleria", "macellerie", "macellaio")
        add(tobacco, "tabaccheria", "tabaccherie", "tabaccaio", "tabacchi", "tobacco", "sigarette")
        add(newsagent, "edicola", "edicole", "giornalaio")
        add(clothes, "abbigliamento", "vestiti", "negozio di vestiti", "clothes")
        add(shoes, "scarpe", "calzature", "shoes")
        add(electronics, "elettronica", "electronics")
        add(phoneShop, "telefonia", "cellulari", "negozio telefoni")
        add(books, "libreria", "librerie", "bookshop")
        add(hardware, "ferramenta", "bricolage", "fai da te")
        add(florist, "fiorista", "fioraio")
        add(optician, "ottico", "ottica", "occhiali")
        add(laundry, "lavanderia", "lavanderie", "laundry")
        add(hairdresser, "parrucchiere", "parrucchieri", "barbiere", "hairdresser")
        add(bank, "banca", "banche", "bank")
        add(atm, "bancomat", "ATM", "prelievo")
        add(police, "polizia", "carabinieri", "police", "questura")
        add(gym, "palestra", "palestre", "gym", "fitness")
        add(cinema, "cinema")
        add(theatre, "teatro", "teatri", "theatre", "theater")
        add(museum, "museo", "musei", "museum")
        add(park, "parco", "parchi", "giardini pubblici", "park")
        add(church, "chiesa", "chiese", "church")
        add(mosque, "moschea", "moschee", "mosque")
        add(worship, "luogo di culto", "luoghi di culto")
        add(school, "scuola", "scuole", "school", "asilo")
        add(toilets, "bagni pubblici", "toilette", "WC", "toilet")
        add(train, "stazione", "stazioni", "stazione ferroviaria", "treno", "treni", "train station")
        add(busStop, "fermata autobus", "fermata bus", "fermate autobus", "bus stop")
        add(post, "posta", "poste", "ufficio postale", "post office")

        // Keyword groups: one search shows several kinds of nearby places, like Google Maps.
        add(
            listOf(restaurant, supermarket, fastFood, bakery, iceCream),
            "cibo", "cibi", "food", "mangiare", "dove mangiare", "mangiare fuori", "pranzo", "cena",
            "ristorazione", "cibo e bevande",
        )
        add(listOf(restaurant, fastFood), "take away", "takeaway", "asporto", "cibo veloce")
        add(listOf(bar, pub, nightclub), "vita notturna", "aperitivo", "drink")
        add(listOf(cinema, theatre, museum, gym, bar, pub), "svago", "divertimento", "tempo libero", "cosa fare")
        add(listOf(museum, park, church, theatre), "turismo", "attrazioni", "da visitare", "monumenti")
        add(listOf(pharmacy, hospital, doctors, dentist), "salute", "sanità", "cure")
        add(
            listOf(supermarket, bakery, clothes, shoes, electronics, tobacco),
            "shopping", "negozi", "negozio", "acquisti",
        )
        add(listOf(supermarket, greengrocer, butcher, bakery), "spesa", "fare la spesa")
        add(listOf(fuel, evCharging, parking, repair, carWash), "auto", "macchina", "automobile", "veicolo", "servizi auto")
        add(listOf(train, busStop, fuel, parking), "trasporti", "trasporto", "muoversi", "viaggio", "viaggi")
        add(listOf(bank, atm, post, pharmacy, police), "servizi", "servizi utili")
        add(listOf(cafe, bakery, iceCream), "colazione", "dolci", "dolce", "pausa caffè")
        add(listOf(hotel, restaurant, bar), "vacanza", "weekend")
    }

    /** A keyword of the app language: [label] is its text, or the Italian text it translates. */
    private class LocalKeyword(val categories: List<NearbyPlaceCategory>, val label: String)

    private val localKeywords = ConcurrentHashMap<AppLanguage, Map<String, LocalKeyword>>()

    /** Translated keywords of the app language, on top of the Italian and English ones above. */
    private fun localKeywords(): Map<String, LocalKeyword> = localKeywords.getOrPut(L10n.current) { buildLocalKeywords(L10n.current) }

    private fun buildLocalKeywords(language: AppLanguage): Map<String, LocalKeyword> = buildMap {
        val texts = L10n.texts(language)
        for ((alias, label) in aliasLabels) {
            val key = normalize(texts[label] ?: continue)
            val categories = aliases.getValue(alias)
            // "Ristoranti" and "Ristorazione" can share one translation: the narrower meaning wins.
            val known = this[key]
            if (known == null || categories.size < known.categories.size) put(key, LocalKeyword(categories, label))
        }
        for ((italian, words) in L10n.searchKeywords(language)) {
            val categories = aliases[normalize(italian)] ?: continue
            for (word in words) {
                putIfAbsent(normalize(word), LocalKeyword(categories, word.replaceFirstChar { it.uppercase() }))
            }
        }
    }

    private fun keywordCategories(normalized: String): List<NearbyPlaceCategory>? =
        localKeywords()[normalized]?.categories ?: aliases[normalized]

    /** Resolves [query] to nearby categories, noting whether typo correction was needed. */
    fun match(query: String): CategoryMatch? {
        val norm = normalize(query)
        if (norm.isEmpty()) return null
        keywordCategories(norm)?.let { return CategoryMatch(it, norm, exact = true) }
        val stripped = stripFillers(stripProximity(norm))
        if (stripped.isEmpty()) return null
        keywordCategories(stripped)?.let { return CategoryMatch(it, stripped, exact = true) }
        return fuzzyMatch(stripped)?.let { (alias, categories) -> CategoryMatch(categories, alias, exact = false) }
    }

    /** Returns every nearby category matching [query] (groups can include several), or empty. */
    fun forQueryAll(query: String): List<NearbyPlaceCategory> = match(query)?.categories.orEmpty()

    /** Primary nearby category for a generic query, or `null` for a specific search term. */
    fun forQuery(query: String): NearbyPlaceCategory? = forQueryAll(query).firstOrNull()

    /**
     * Autocomplete for categories while typing ("ris" → "Ristorante", "Ristorazione"), shown as
     * "search nearby" rows above the places, like Google Maps. A typo-corrected keyword is offered
     * as well. Each entry is both a display label (Italian, with an English translation) and a
     * keyword that can be searched. Empty when the text already is a keyword, except for one too
     * short to be searched ("wc"), which offers its full name.
     */
    fun suggestionsFor(query: String, max: Int = 3): List<String> {
        val typed = normalize(query)
        val norm = stripProximity(typed)
        if (norm.length < 2) return emptyList()
        keywordCategories(norm)?.let { categories ->
            return if (typed.length < GeocodingRepository.MIN_QUERY_LENGTH) listOf(canonicalLabel(categories)) else emptyList()
        }
        val seen = HashSet<List<NearbyPlaceCategory>>()
        val out = ArrayList<String>()
        fun offer(alias: String, categories: List<NearbyPlaceCategory>) {
            if (out.size < max && seen.add(categories)) out.add(displayLabel(alias, categories))
        }
        localKeywords().entries
            .filter { it.key.startsWith(norm) }
            .sortedWith(compareBy({ it.key.length }, { it.key }))
            .forEach { if (out.size < max && seen.add(it.value.categories)) out.add(it.value.label) }
        aliases.entries
            .filter { it.key.startsWith(norm) }
            .sortedWith(compareBy<Map.Entry<String, List<NearbyPlaceCategory>>> { it.key.length }.thenBy { it.key })
            .forEach { offer(it.key, it.value) }
        if (norm.length >= 4) fuzzyMatch(stripFillers(norm))?.let { (alias, categories) -> offer(alias, categories) }
        return out
    }

    /** Every keyword, normalized (for tests). */
    internal val keywords: Set<String> get() = aliases.keys

    /** The keyword itself; outside Italian, the main label of its category when it has no translation. */
    private fun displayLabel(alias: String, categories: List<NearbyPlaceCategory>): String {
        localKeywords()[alias]?.takeIf { it.categories == categories }?.let { return it.label }
        val label = aliasLabels[alias] ?: alias
        return if (!L10n.isItalian && label !in EnglishTexts.map) canonicalLabel(categories) else label
    }

    /** Main label of [categories], itself a keyword: the category name, or a group's first keyword. */
    internal fun canonicalLabel(categories: List<NearbyPlaceCategory>): String {
        val name = categories.singleOrNull()?.label
        if (name != null && aliases[normalize(name)] == categories) return name
        val alias = aliases.entries.first { it.value == categories }.key
        return aliasLabels[alias] ?: alias
    }

    private fun stripProximity(normalized: String): String {
        var current = normalized
        var changed = true
        while (changed) {
            changed = false
            for (phrase in localProximityPhrases[L10n.current].orEmpty() + proximityPhrases) {
                if (current.endsWith(" $phrase")) {
                    current = current.removeSuffix(" $phrase").trim()
                    changed = true
                } else if (current.startsWith("$phrase ")) {
                    current = current.removePrefix("$phrase ").trim()
                    changed = true
                }
            }
        }
        return current
    }

    private fun stripFillers(normalized: String): String {
        val local = localFillerWords[L10n.current].orEmpty()
        return normalized.split(' ').filter { it.isNotEmpty() && it !in fillerWords && it !in local }.joinToString(" ")
    }

    /**
     * Tolerates small typos: aliases up to 4 characters must match exactly, 5-7 characters allow
     * one edit, 8-13 allow two edits and longer ones three. Longest matching alias wins on ties.
     */
    private fun fuzzyMatch(text: String): Pair<String, List<NearbyPlaceCategory>>? {
        var bestDistance = Int.MAX_VALUE
        var bestKey: String? = null
        var best: List<NearbyPlaceCategory>? = null
        val local = localKeywords().mapValues { it.value.categories }
        for ((key, categories) in local.entries.asSequence().map { it.toPair() } + aliases.entries.map { it.toPair() }) {
            val allowed = allowedTypos(key.length)
            if (allowed == 0 || abs(key.length - text.length) > allowed) continue
            val distance = editDistance(text, key)
            if (distance > allowed) continue
            if (distance < bestDistance || (distance == bestDistance && key.length > (bestKey?.length ?: 0))) {
                bestDistance = distance
                bestKey = key
                best = categories
            }
        }
        return if (bestKey != null && best != null) bestKey to best else null
    }

    private fun allowedTypos(length: Int): Int = when {
        length <= 4 -> 0
        length <= 7 -> 1
        length <= 13 -> 2
        else -> 3
    }

    /** Optimal string alignment distance (Damerau-Levenshtein with adjacent transpositions). */
    internal fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var value = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    value = minOf(value, d[i - 2][j - 2] + 1)
                }
                d[i][j] = value
            }
        }
        return d[a.length][b.length]
    }

    internal fun normalize(query: String): String =
        Normalizer.normalize(query.trim().lowercase(Locale.ITALIAN), Normalizer.Form.NFD)
            .replace(combiningMarks, "")
            .replace("ß", "ss")
            .replace("œ", "oe")
            .replace(nonAlnum, " ")
            .replace(whitespace, " ")
            .trim()
}

/**
 * Place autocomplete and reverse geocoding backed by the public Photon API (OpenStreetMap data),
 * with Nominatim as backup.
 *
 * Photon is a single free server that is sometimes down or throttles clients, so its calls use a
 * short timeout; when it fails and [nominatim] answers (so the phone is online), every search goes
 * to Nominatim for [PHOTON_RETRY_AFTER_MILLIS] before Photon is tried again. The breaker is shared
 * by all instances. When Photon is up but finds nothing, the query is also tried on Nominatim
 * before giving up. Nominatim does not allow autocomplete, so typed text reaches it only after a
 * pause of [typedBackupDelayMillis] without further typing (which cancels the search).
 *
 * The `lang` parameter is intentionally omitted: the public instance answers HTTP 400 for
 * unsupported languages such as `it`, and without it Photon returns the local OSM names.
 */
class GeocodingRepository(
    client: OkHttpClient = ViceHttp.client,
    private val endpoint: HttpUrl = "https://photon.komoot.io/api/".toHttpUrl(),
    private val reverseEndpoint: HttpUrl = "https://photon.komoot.io/reverse".toHttpUrl(),
    private val nominatim: NominatimClient = NominatimClient(client),
    private val tilePois: TilePoiSource? = null,
    private val typedBackupDelayMillis: Long = TYPED_BACKUP_DELAY_MILLIS,
) {
    private val photonClient: OkHttpClient = client.newBuilder()
        .connectTimeout(PHOTON_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(PHOTON_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private data class CategoryCacheKey(
        val query: String,
        val tag: String,
        val useTagQuery: Boolean,
        val latCell: Long,
        val lonCell: Long,
    )

    private data class CategoryCacheEntry(val results: List<PlaceSuggestion>, val storedAtNanos: Long)

    private val categoryCache = ConcurrentHashMap<CategoryCacheKey, CategoryCacheEntry>()

    suspend fun search(
        query: String,
        near: GeoPoint?,
        limit: Int = DEFAULT_LIMIT,
        osmTag: String? = null,
        maxDistanceMeters: Double? = null,
    ): List<PlaceSuggestion> {
        val trimmed = query.trim()
        if (trimmed.length < MIN_QUERY_LENGTH) return emptyList()
        val nearby = near != null && maxDistanceMeters != null
        return withFallback(
            photon = {
                val body = photonClient.getText(buildUrl(trimmed, near, limit, osmTag, maxDistanceMeters))
                withContext(Dispatchers.Default) { PhotonParser.parse(body, near) }
            },
            // Very short text is still being typed: an empty answer is not worth a second lookup.
            isEnough = { it.isNotEmpty() || (!nearby && trimmed.length < MIN_BACKUP_TEXT_LENGTH) },
            backup = {
                if (near != null && maxDistanceMeters != null) {
                    nominatim.searchCategory(
                        trimmed,
                        osmTag,
                        near,
                        limit,
                        maxDistanceMeters,
                        useTagQuery = false,
                        minResults = minOf(limit, TEXT_CATEGORY_STOP_RESULTS),
                    )
                } else {
                    delay(typedBackupDelayMillis)
                    nominatim.search(trimmed, near, limit)
                }
            },
        )
    }

    /**
     * Searches a quick-chip category near the user. Chip labels that map to a keyword group
     * (e.g. "Cibo") return several categories at once. Results found so far go to [onPartial].
     */
    suspend fun searchCategory(
        category: QuickSearchCategory,
        near: GeoPoint?,
        limit: Int = NEARBY_LIMIT,
        onPartial: suspend (List<PlaceSuggestion>) -> Unit = {},
    ): List<PlaceSuggestion> {
        val grouped = NearbyCategories.forQueryAll(category.label)
        if (grouped.isNotEmpty()) return searchNearbyCategories(grouped, near, limit, onPartial)
        val primary = searchNearby(
            query = category.primaryQuery,
            osmTag = category.primaryOsmTag,
            near = near,
            limit = limit,
            useTagQuery = true,
        )
        if (category.fallbackOsmTag == category.primaryOsmTag || primary.size >= CATEGORY_MERGE_THRESHOLD) {
            return primary
        }
        val fallback = searchNearby(
            query = category.fallbackQuery,
            osmTag = category.fallbackOsmTag,
            near = near,
            limit = limit,
            useTagQuery = true,
        )
        return NominatimClient.mergeCategoryResults(listOf(primary, fallback), limit)
    }

    /**
     * Searches several nearby categories (one keyword, e.g. "cibo") and merges the places by
     * distance. Results are published to [onPartial] after each category, so the UI can show
     * restaurants immediately and add supermarkets, bakeries... as they arrive. Fresh batches are
     * cached for [CATEGORY_CACHE_TTL_MILLIS] near the same spot.
     */
    suspend fun searchNearbyCategories(
        categories: List<NearbyPlaceCategory>,
        near: GeoPoint?,
        limit: Int = NEARBY_LIMIT,
        onPartial: suspend (List<PlaceSuggestion>) -> Unit = {},
    ): List<PlaceSuggestion> {
        if (near == null || categories.isEmpty()) return emptyList()
        searchTiles(categories, near, limit, onPartial)?.let { found ->
            onPartial(found)
            return found
        }
        val perCategoryLimit = (limit / categories.size + 2).coerceIn(4, 8)
        val batches = mutableListOf<List<PlaceSuggestion>>()
        var started = 0
        var failed = 0
        var lastError: Exception? = null
        for (category in categories) {
            val cached = categoryCacheGet(category, near)
            if (cached != null) {
                if (cached.isNotEmpty()) batches.add(cached)
                continue
            }
            started++
            val found = try {
                searchNearby(
                    query = category.searchQuery,
                    osmTag = category.osmTag,
                    near = near,
                    limit = perCategoryLimit,
                    useTagQuery = category.useTagQuery,
                    searchRadii = MULTI_CATEGORY_RADII_METERS,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failed++
                lastError = error
                continue
            }
            categoryCachePut(category, near, found)
            if (found.isNotEmpty()) batches.add(found)
            val partial = NominatimClient.mergeCategoryResults(batches, limit)
            if (partial.isNotEmpty()) onPartial(partial)
        }
        if (started > 0 && failed == started && batches.isEmpty() && lastError != null) throw lastError!!
        val merged = NominatimClient.mergeCategoryResults(batches, limit)
        if (merged.isNotEmpty()) onPartial(merged)
        return merged
    }

    /**
     * Category search near the user: only results within [NEARBY_RADIUS_METERS], nearest first.
     * Pure OSM tag categories ([useTagQuery] = true) hit Nominatim `[key=value]` first because
     * Photon only matches text inside venue names.
     *
     * @param extendSparse when the map tiles hold only a few places of [category], also look
     *   further away online; pass false when the category is only a guess (a misspelt keyword)
     */
    suspend fun searchNearby(
        query: String,
        osmTag: String?,
        near: GeoPoint?,
        limit: Int = NEARBY_LIMIT,
        useTagQuery: Boolean = true,
        searchRadii: List<Double>? = null,
        onPartial: (suspend (List<PlaceSuggestion>) -> Unit)? = null,
        category: NearbyPlaceCategory? = null,
        extendSparse: Boolean = true,
    ): List<PlaceSuggestion> {
        if (near != null && category != null) {
            searchTiles(listOf(category), near, limit, onPartial ?: {}, extendSparse)?.let { return it }
        }
        if (near != null && osmTag != null && useTagQuery) {
            val tagResults = try {
                nominatim.searchCategory(
                    query = query,
                    osmTag = osmTag,
                    near = near,
                    limit = limit,
                    maxRadiusMeters = NEARBY_RADIUS_METERS,
                    useTagQuery = true,
                    radii = searchRadii ?: NominatimClient.CATEGORY_RADII_METERS,
                    onPartial = onPartial,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            if (tagResults.isNotEmpty()) return sortNearby(tagResults, near)
        }
        val primary = search(
            query = query,
            near = near,
            limit = limit,
            osmTag = osmTag,
            maxDistanceMeters = NEARBY_RADIUS_METERS,
        )
        if (!useTagQuery && near != null && primary.size < MIN_CATEGORY_RESULTS) {
            val backup = try {
                nominatim.searchCategory(
                    query = query,
                    osmTag = osmTag,
                    near = near,
                    limit = limit,
                    maxRadiusMeters = NEARBY_RADIUS_METERS,
                    useTagQuery = false,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            return sortNearby(NominatimClient.mergeCategoryResults(listOf(primary, backup), limit), near)
        }
        return sortNearby(primary, near)
    }

    /**
     * Every place of [categories] drawn on the map around [near] (read from the map tiles), or
     * `null` when the tiles are unavailable or hold none, so the caller falls back to Nominatim.
     * The tiles reach only 5-7 km, so a single sparse category (hospitals, petrol stations in the
     * country) is extended online up to [NEARBY_RADIUS_METERS].
     */
    private suspend fun searchTiles(
        categories: List<NearbyPlaceCategory>,
        near: GeoPoint,
        limit: Int,
        onPartial: suspend (List<PlaceSuggestion>) -> Unit,
        extendSparse: Boolean = true,
    ): List<PlaceSuggestion>? {
        val source = tilePois ?: return null
        val found = try {
            source.searchCategories(categories, near, limit, onPartial = onPartial).ifEmpty { null }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return null
        val category = categories.singleOrNull()
        if (!extendSparse || category == null || found.size >= minOf(limit, SPARSE_TILE_RESULTS)) return found
        return try {
            delay(typedBackupDelayMillis)
            val online = nominatim.searchCategory(
                query = category.searchQuery,
                osmTag = category.osmTag,
                near = near,
                limit = limit,
                maxRadiusMeters = NEARBY_RADIUS_METERS,
                useTagQuery = category.useTagQuery,
                radii = SPARSE_RADII_METERS,
                minResults = SPARSE_TILE_RESULTS,
            )
            mergeTileResults(found, sortNearby(online, near), limit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            found
        }
    }

    /**
     * Nearby map places whose name matches [query] despite typos ("fradiavlo" → Fradiavolo),
     * best match first. Empty when the map tiles are unavailable.
     */
    suspend fun searchPlaceNames(query: String, near: GeoPoint, limit: Int = NAME_LIMIT): List<TilePoiSource.ScoredSuggestion> {
        val source = tilePois ?: return emptyList()
        if (NearbyCategories.normalize(query).length < MIN_QUERY_LENGTH) return emptyList()
        return try {
            source.searchByName(query, near, limit)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Reverse geocodes a map coordinate (used for long-press destination selection). */
    suspend fun reverse(location: GeoPoint): PlaceSuggestion? = withFallback(
        photon = {
            val body = photonClient.getText(buildReverseUrl(location))
            withContext(Dispatchers.Default) { PhotonParser.parse(body, near = location).firstOrNull() }
        },
        backup = { nominatim.reverse(location) },
    )

    /** True while Photon is skipped and searches go to Nominatim. */
    val isUsingBackup: Boolean
        get() = photonBreaker.isOpen

    /**
     * Runs [photon] unless the breaker is open, then [backup] when Photon failed or its answer is
     * not [isEnough]. The breaker opens only when Photon failed and the backup worked: a failure of
     * both means that the phone is offline. HTTP 400 is about one query, not about the server.
     */
    private suspend fun <T> withFallback(
        photon: suspend () -> T,
        isEnough: (T) -> Boolean = { true },
        backup: suspend () -> T,
    ): T {
        var answer: Result<T>? = null
        if (!photonBreaker.isOpen) {
            answer = try {
                Result.success(photon())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
            if (answer.isSuccess && isEnough(answer.getOrThrow())) return answer.getOrThrow()
        }
        return try {
            val result = backup()
            val failure = answer?.exceptionOrNull()
            if (failure != null && (failure as? HttpStatusException)?.code != 400) photonBreaker.open()
            result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (answer != null && answer.isSuccess) answer.getOrThrow() else throw error
        }
    }

    private fun categoryCacheKey(category: NearbyPlaceCategory, near: GeoPoint): CategoryCacheKey =
        CategoryCacheKey(
            query = category.searchQuery,
            tag = category.osmTag,
            useTagQuery = category.useTagQuery,
            latCell = Math.round(near.lat * CACHE_CELLS_PER_DEGREE),
            lonCell = Math.round(near.lon * CACHE_CELLS_PER_DEGREE),
        )

    private fun categoryCacheGet(category: NearbyPlaceCategory, near: GeoPoint): List<PlaceSuggestion>? {
        val key = categoryCacheKey(category, near)
        val entry = categoryCache[key] ?: return null
        if (System.nanoTime() - entry.storedAtNanos > CATEGORY_CACHE_TTL_MILLIS * 1_000_000L) {
            categoryCache.remove(key, entry)
            return null
        }
        return entry.results
    }

    private fun categoryCachePut(category: NearbyPlaceCategory, near: GeoPoint, results: List<PlaceSuggestion>) {
        if (results.isEmpty()) return
        if (categoryCache.size >= MAX_CATEGORY_CACHE_ENTRIES) categoryCache.clear()
        categoryCache[categoryCacheKey(category, near)] = CategoryCacheEntry(results, System.nanoTime())
    }

    internal fun buildUrl(
        query: String,
        near: GeoPoint?,
        limit: Int,
        osmTag: String? = null,
        maxDistanceMeters: Double? = null,
    ): HttpUrl =
        endpoint.newBuilder()
            .addQueryParameter("q", query)
            .apply {
                osmTag?.let { addQueryParameter("osm_tag", it) }
                if (near != null) {
                    if (maxDistanceMeters != null) {
                        addQueryParameter("bbox", nearbyBoundingBox(near, maxDistanceMeters))
                    }
                    addQueryParameter("lat", String.format(Locale.US, "%.5f", near.lat))
                    addQueryParameter("lon", String.format(Locale.US, "%.5f", near.lon))
                }
            }
            .addQueryParameter("limit", limit.toString())
            .build()

    /** Photon `bbox` (minLon,minLat,maxLon,maxLat) covering [radiusMeters] around [center]. */
    internal fun nearbyBoundingBox(center: GeoPoint, radiusMeters: Double): String {
        val latDelta = radiusMeters / METERS_PER_DEGREE_LAT
        val lonDelta = latDelta / cos(Math.toRadians(center.lat)).coerceAtLeast(MIN_COS_LATITUDE)
        return String.format(
            Locale.US,
            "%.5f,%.5f,%.5f,%.5f",
            center.lon - lonDelta,
            center.lat - latDelta,
            center.lon + lonDelta,
            center.lat + latDelta,
        )
    }

    internal fun buildReverseUrl(location: GeoPoint): HttpUrl =
        reverseEndpoint.newBuilder()
            .addQueryParameter("lat", String.format(Locale.US, "%.6f", location.lat))
            .addQueryParameter("lon", String.format(Locale.US, "%.6f", location.lon))
            .build()

    companion object {
        const val MIN_QUERY_LENGTH = 3
        const val DEFAULT_LIMIT = 6
        const val NEARBY_LIMIT = 60
        const val NAME_LIMIT = 8
        const val NEARBY_RADIUS_METERS = 30_000.0
        private const val MIN_CATEGORY_RESULTS = 3
        private const val CATEGORY_MERGE_THRESHOLD = 8
        private const val TEXT_CATEGORY_STOP_RESULTS = 12
        private const val PHOTON_CONNECT_TIMEOUT_SECONDS = 2L
        private const val PHOTON_CALL_TIMEOUT_SECONDS = 4L
        private const val PHOTON_RETRY_AFTER_MILLIS = 2 * 60_000L
        private const val CATEGORY_CACHE_TTL_MILLIS = 2 * 60_000L
        private const val MAX_CATEGORY_CACHE_ENTRIES = 120
        private const val CACHE_CELLS_PER_DEGREE = 200.0

        /** Radii used per category when a keyword maps to several categories (dense first). */
        internal val MULTI_CATEGORY_RADII_METERS = listOf(700.0, 1_500.0, 3_000.0, 6_000.0, 12_000.0)

        /** Fewer tile results than this are extended online, with boxes wider than the tiles. */
        private const val SPARSE_TILE_RESULTS = 5
        internal val SPARSE_RADII_METERS = listOf(8_000.0, 16_000.0)

        private const val TYPED_BACKUP_DELAY_MILLIS = 1_000L
        private const val MIN_BACKUP_TEXT_LENGTH = 4

        /** Open while Photon is considered down and is skipped. */
        internal val photonBreaker = ServiceBreaker(PHOTON_RETRY_AFTER_MILLIS)
        private const val METERS_PER_DEGREE_LAT = 111_320.0
        private const val MIN_COS_LATITUDE = 0.01

        /**
         * Adds [online] places to the [tiles] ones, nearest first. Every tile place is kept; an
         * online place is dropped when it has the same id or is the same title at the same spot.
         */
        internal fun mergeTileResults(
            tiles: List<PlaceSuggestion>,
            online: List<PlaceSuggestion>,
            limit: Int,
        ): List<PlaceSuggestion> {
            val ids = tiles.mapTo(HashSet()) { it.id }
            val added = online.filter { place ->
                ids.add(place.id) && tiles.none {
                    it.title.equals(place.title, ignoreCase = true) &&
                        it.location.distanceTo(place.location) < NominatimClient.SAME_PLACE_METERS
                }
            }
            return (tiles + added).sortedBy { it.distanceMeters ?: Double.MAX_VALUE }.take(limit)
        }

        /** Keeps results within [maxDistanceMeters] of [near], nearest first. */
        internal fun sortNearby(
            results: List<PlaceSuggestion>,
            near: GeoPoint?,
            maxDistanceMeters: Double = NEARBY_RADIUS_METERS,
        ): List<PlaceSuggestion> {
            if (near == null) return results.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
            return results
                .map { suggestion ->
                    if (suggestion.distanceMeters == null) {
                        suggestion.copy(distanceMeters = near.distanceTo(suggestion.location))
                    } else {
                        suggestion
                    }
                }
                .filter { (it.distanceMeters ?: Double.MAX_VALUE) <= maxDistanceMeters }
                .sortedBy { it.distanceMeters ?: Double.MAX_VALUE }
        }
    }
}
