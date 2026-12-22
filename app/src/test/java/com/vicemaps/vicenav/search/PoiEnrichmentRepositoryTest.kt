package com.vicemaps.vicenav.search

import com.vicemaps.vicenav.core.model.GeoPoint
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PoiEnrichmentRepositoryTest {
    private val repository = PoiEnrichmentRepository(client = OkHttpClient())

    @Test
    fun `commons url searches files around the poi`() {
        val url = repository.buildCommonsUrl(GeoPoint(25.7900, -80.1300))
        assertEquals("commons.wikimedia.org", url.host)
        assertEquals("geosearch", url.queryParameter("generator"))
        assertEquals("25.79000|-80.13000", url.queryParameter("ggscoord"))
        assertEquals("60", url.queryParameter("ggsradius"))
        assertEquals("6", url.queryParameter("ggsnamespace"))
        assertEquals("imageinfo", url.queryParameter("prop"))
    }

    @Test
    fun `commons parse keeps raster photos and skips svg`() {
        val body = """
            {"query":{"pages":{
              "1":{"title":"File:A.jpg","imageinfo":[{"thumburl":"https://thumb.example/a.jpg","descriptionurl":"https://commons.example/a","mime":"image/jpeg"}]},
              "2":{"title":"File:B.svg","imageinfo":[{"thumburl":"https://thumb.example/b.svg","mime":"image/svg+xml"}]},
              "3":{"title":"File:C.jpg","imageinfo":[{"mime":"image/jpeg"}]}
            }}}
        """.trimIndent()
        val photos = repository.parseCommonsPhotos(body)
        assertEquals(1, photos.size)
        assertEquals("https://thumb.example/a.jpg", photos.first().thumbUrl)
        assertEquals("https://commons.example/a", photos.first().pageUrl)
    }

    @Test
    fun `commons name search url asks for bitmap files with coordinates`() {
        val url = repository.buildCommonsNameSearchUrl("Antico Caffè Greco")
        assertEquals("commons.wikimedia.org", url.host)
        assertEquals("search", url.queryParameter("generator"))
        assertEquals("\"Antico Caffè Greco\" filetype:bitmap", url.queryParameter("gsrsearch"))
        assertEquals("6", url.queryParameter("gsrnamespace"))
        assertTrue(url.queryParameter("prop")!!.contains("coordinates"))
    }

    @Test
    fun `commons name search keeps only files located near the poi`() {
        val body = """
            {"query":{"pages":{
              "1":{"title":"File:Near.jpg","coordinates":[{"lat":41.89050,"lon":12.49220}],"imageinfo":[{"thumburl":"https://thumb.example/near.jpg","descriptionurl":"https://commons.example/near","mime":"image/jpeg"}]},
              "2":{"title":"File:Far.jpg","coordinates":[{"lat":41.90000,"lon":12.49220}],"imageinfo":[{"thumburl":"https://thumb.example/far.jpg","mime":"image/jpeg"}]},
              "3":{"title":"File:NoCoords.jpg","imageinfo":[{"thumburl":"https://thumb.example/nocoords.jpg","mime":"image/jpeg"}]}
            }}}
        """.trimIndent()
        val photos = repository.parseCommonsNamePhotos(body, GeoPoint(41.8902, 12.4922))
        assertEquals(1, photos.size)
        assertEquals("https://thumb.example/near.jpg", photos.first().thumbUrl)
        assertEquals(PoiPhotoSource.WIKIMEDIA_COMMONS, photos.first().source)
    }

    @Test
    fun `panoramax url is a small bbox around the poi`() {
        val url = repository.buildPanoramaxUrl(GeoPoint(41.8902, 12.4922))
        assertEquals("api.panoramax.xyz", url.host)
        assertEquals("/api/search", url.encodedPath)
        assertEquals("6", url.queryParameter("limit"))
        val bbox = url.queryParameter("bbox")!!.split(',').map { it.toDouble() }
        assertEquals(4, bbox.size)
        assertTrue(bbox[0] < 12.4922 && bbox[2] > 12.4922)
        assertTrue(bbox[1] < 41.8902 && bbox[3] > 41.8902)
        assertTrue(bbox[2] - bbox[0] in 0.002..0.003)
    }

    @Test
    fun `panoramax parse keeps flat photos and skips 360 panoramas`() {
        val body = """
            {"features":[
              {"id":"pic-1","properties":{"view:azimuth":251},"assets":{"thumb":{"href":"https://panoramax.example/thumb1.jpg"}}},
              {"id":"pic-2","properties":{"geovisio:proj":"equirectangular"},"assets":{"thumb":{"href":"https://panoramax.example/thumb2.jpg"}}},
              {"id":"pic-3","assets":{"sd":{"href":"https://panoramax.example/sd3.jpg"}}}
            ]}
        """.trimIndent()
        val photos = repository.parsePanoramaxPhotos(body)
        assertEquals(1, photos.size)
        assertEquals("https://panoramax.example/thumb1.jpg", photos.first().thumbUrl)
        assertEquals("https://api.panoramax.xyz/#focus=pic&pic=pic-1", photos.first().pageUrl)
        assertEquals(PoiPhotoSource.PANORAMAX, photos.first().source)
    }

    @Test
    fun `photo selection prefers place photos then street view then nearby commons`() {
        val church = PoiArticle(title = "Chiesa di Santa Maria", extract = "X", thumbnailUrl = "https://thumb.example/church.jpg")
        val churchNearby = PoiPhoto("https://thumb.example/church-near.jpg")
        val street = PoiPhoto("https://thumb.example/street.jpg", source = PoiPhotoSource.PANORAMAX)
        val named = PoiPhoto("https://thumb.example/shop.jpg")

        val shopNearChurch = repository.selectPhotos(
            name = "Café le volte",
            article = church,
            named = emptyList(),
            nearby = listOf(churchNearby),
            street = listOf(street),
        )
        assertEquals(listOf("https://thumb.example/street.jpg"), shopNearChurch.map { it.thumbUrl })

        val withNamed = repository.selectPhotos(
            name = "Antico Caffè Greco",
            article = null,
            named = listOf(named),
            nearby = listOf(churchNearby),
            street = listOf(street),
        )
        assertEquals(listOf("https://thumb.example/shop.jpg", "https://thumb.example/church-near.jpg"), withNamed.map { it.thumbUrl })

        val theatre = repository.selectPhotos(
            name = "Teatro dell'Opera",
            article = PoiArticle(title = "Teatro dell'Opera di Roma", extract = "X", thumbnailUrl = "https://thumb.example/theatre.jpg"),
            named = emptyList(),
            nearby = listOf(churchNearby),
            street = listOf(street),
        )
        assertEquals(listOf("https://thumb.example/theatre.jpg", "https://thumb.example/church-near.jpg"), theatre.map { it.thumbUrl })

        val noStreet = repository.selectPhotos("Café le volte", church, emptyList(), listOf(churchNearby), emptyList())
        assertEquals(listOf("https://thumb.example/church.jpg", "https://thumb.example/church-near.jpg"), noStreet.map { it.thumbUrl })

        assertTrue(repository.selectPhotos("Panificio Bonci", null, emptyList(), emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `wikipedia search url and summary url are built correctly`() {
        val search = repository.buildWikipediaSearchUrl(GeoPoint(41.8902, 12.4922))
        assertEquals("it.wikipedia.org", search.host)
        assertEquals("geosearch", search.queryParameter("list"))
        assertEquals("41.89020|12.49220", search.queryParameter("gscoord"))

        val summary = repository.buildWikipediaSummaryUrl("Museo del Prado")
        assertEquals("/api/rest_v1/page/summary/Museo_del_Prado", summary.encodedPath)
    }

    @Test
    fun `pick wikipedia title prefers matching name over closer unrelated page`() {
        val candidates = listOf(
            WikiCandidate("Chiesa di San Giovanni", 20.0),
            WikiCandidate("Museo del Prado", 60.0),
        )
        assertEquals("Museo del Prado", repository.pickWikipediaTitle(candidates, "Museo del Prado"))
    }

    @Test
    fun `pick wikipedia title accepts a very close page but not a far one`() {
        val near = listOf(WikiCandidate("Chiesa di San Giovanni", 20.0))
        assertEquals("Chiesa di San Giovanni", repository.pickWikipediaTitle(near, "Pizzeria da Mario"))
        val far = listOf(WikiCandidate("Chiesa di San Giovanni", 80.0))
        assertNull(repository.pickWikipediaTitle(far, "Pizzeria da Mario"))
    }

    @Test
    fun `article summary parses extract description thumbnail and url`() {
        val body = """
            {"type":"standard","title":"Colosseo","description":"antico anfiteatro romano",
             "extract":"Il Colosseo era il più grande anfiteatro romano del mondo.",
             "thumbnail":{"source":"https://thumb.example/colosseo.jpg"},
             "content_urls":{"desktop":{"page":"https://it.wikipedia.org/wiki/Colosseo"}}}
        """.trimIndent()
        val article = repository.parseArticleSummary(body)!!
        assertEquals("Colosseo", article.title)
        assertEquals("antico anfiteatro romano", article.description)
        assertTrue(article.extract.startsWith("Il Colosseo"))
        assertEquals("https://thumb.example/colosseo.jpg", article.thumbnailUrl)
        assertEquals("https://it.wikipedia.org/wiki/Colosseo", article.pageUrl)
        assertNull(repository.parseArticleSummary("""{"type":"disambiguation","title":"X","extract":"Y"}"""))
    }

    @Test
    fun `reviews url queries mangrove by geo subject radius`() {
        val url = repository.buildReviewsUrl(GeoPoint(41.8902, 12.4922))
        assertEquals("api.mangrove.reviews", url.host)
        assertEquals("geo:41.89020,12.49220?u=100", url.queryParameter("sub"))
        assertEquals("20", url.queryParameter("limit"))
    }

    @Test
    fun `reviews parse keeps matching places and very close ones and drops the rest`() {
        val body = """
            {"reviews":[
              {"payload":{"sub":"geo:41.89026,12.49238?q=Colosseo&u=30","rating":100,"opinion":"Bellissimo","iat":1791661958,"metadata":{"nickname":"Greenland"}}},
              {"payload":{"sub":"geo:41.89095,12.49238?q=Colosseo&u=30","rating":80,"opinion":"Bello","iat":1700000000,"metadata":{"nickname":"Marco"}}},
              {"payload":{"sub":"geo:41.89100,12.49300?q=Altro Posto&u=30","rating":20,"opinion":"Brutto","iat":1791661900,"metadata":{"nickname":"X"}}},
              {"payload":{"sub":"geo:41.89025,12.49225?q=Panificio Bonci&u=30","rating":100,"opinion":"Pane buono","iat":1791661900,"metadata":{"nickname":"Y"}}},
              {"payload":{"sub":"geo:41.89026,12.49238?q=Colosseo&u=30","rating":100,"iat":1791661900}}
            ]}
        """.trimIndent()
        val reviews = repository.parseReviews(body, GeoPoint(41.8902, 12.4922), "Colosseo")
        assertEquals(2, reviews.size)
        val first = reviews.first()
        assertEquals("Greenland", first.author)
        assertEquals(5f, first.rating!!, 0.001f)
        assertEquals("Bellissimo", first.opinion)
        assertEquals(1791661958L, first.timestampSeconds)
        assertEquals("Marco", reviews[1].author)
        assertEquals(4f, reviews[1].rating!!, 0.001f)
    }

    @Test
    fun `reviews parse falls back to decoding the jwt payload`() {
        val payload = """{"sub":"geo:41.89026,12.49238?q=Colosseo&u=30","rating":60,"opinion":"Carino","iat":1600000000,"metadata":{"nickname":"Anna"}}"""
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray())
        val body = """{"reviews":[{"jwt":"header.$encoded.signature"}]}"""
        val reviews = repository.parseReviews(body, GeoPoint(41.8902, 12.4922), "Colosseo")
        assertEquals(1, reviews.size)
        assertEquals("Anna", reviews.first().author)
        assertEquals(3f, reviews.first().rating!!, 0.001f)
    }

    @Test
    fun `names match ignores case accents and extra words`() {
        assertTrue(PoiEnrichmentRepository.namesMatch("Publix Super Market", "Publix"))
        assertTrue(PoiEnrichmentRepository.namesMatch("Caffè dell'Arco", "Caffe dell Arco"))
        assertFalse(PoiEnrichmentRepository.namesMatch("Colosseo", "Altro Posto"))
    }

    @Test
    fun `names sharing only a generic word do not match`() {
        assertFalse(PoiEnrichmentRepository.namesMatch("Ristorante La Pace", "Ristorante Il Cambio"))
        assertFalse(PoiEnrichmentRepository.namesMatch("Chiesa di San Carlo", "Chiesa di San Giovanni"))
        assertFalse(PoiEnrichmentRepository.namesMatch("Hotel", "Hotel Roma"))
        assertTrue(PoiEnrichmentRepository.namesMatch("Hotel", "hotel"))
        assertTrue(PoiEnrichmentRepository.namesMatch("La Pace", "Ristorante La Pace"))
        assertTrue(PoiEnrichmentRepository.namesMatch("Teatro dell'Opera", "Teatro dell'Opera di Roma"))
        val churches = listOf(WikiCandidate("Chiesa di San Giovanni", 40.0), WikiCandidate("Chiesa di San Carlo", 90.0))
        assertEquals("Chiesa di San Carlo", repository.pickWikipediaTitle(churches, "Chiesa di San Carlo"))
    }

    @Test
    fun `merge keeps osm contact data and adds enrichment`() {
        val osm = PoiDetails(phone = "+39 055 1234567", openingHours = "Mo-Su 09:00-20:00")
        val extra = PoiDetails(
            photos = listOf(PoiPhoto("https://thumb.example/a.jpg")),
            reviews = listOf(PoiReview(author = "Anna", rating = 4f, opinion = "Carino")),
        )
        val merged = osm.merge(extra)
        assertEquals("+39 055 1234567", merged.phone)
        assertEquals("Mo-Su 09:00-20:00", merged.openingHours)
        assertEquals(1, merged.photos.size)
        assertEquals(1, merged.reviews.size)
        assertFalse(merged.isEmpty)
        assertTrue(PoiDetails(photos = listOf(PoiPhoto("https://thumb.example/a.jpg"))).isEmpty.not())
        assertTrue(PoiDetails(article = PoiArticle(title = "X", extract = "Y")).isEmpty.not())
        assertTrue(PoiDetails(address = "Via Roma 1").isEmpty.not())
        assertTrue(PoiDetails().isEmpty)
    }
}
