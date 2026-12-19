package com.vicemaps.vicenav.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import org.maplibre.android.maps.Style
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws the 26 flat vice-style POI badges programmatically on an Android [Canvas] and registers
 * them into a MapLibre [Style].
 *
 * Visual language (from the reference map):
 * - one shape for all categories: rounded-square tile, white pictogram;
 * - tiles cycle through an 8-tone pink-family palette centred on `#FF4D9E`; every tone keeps
 *   at least 3:1 contrast against the white pictogram;
 * - a crisp 4.5 px `#11141B` border on every icon, zero gradients, zero glow, zero blurred shadow.
 *
 * MapLibre removes registered images on every style reload, so [registerAll] must be called each
 * time a style finishes loading (Day <-> Night <-> Auto).
 */
object PoiIconFactory {
    /** Logical art canvas size, in design units (the icon is drawn on a 72x72 grid). */
    const val ICON_SIZE = 72

    /**
     * Visual base size of a map badge in dp before `icon-size` is applied: with the layer's
     * 0.42–0.68 zoom ramp this yields ~22–35 dp badges, matching Google Maps-like density.
     */
    private const val MAP_BASE_DP = 52f

    private const val ART_SIZE = ICON_SIZE.toFloat()
    private const val BORDER_WIDTH = 4.5f
    private const val EDGE_INSET = 2.75f
    private const val TILE_RADIUS = 14f

    private const val INK = 0xFF11141B.toInt()
    private const val PICTURE_WHITE = 0xFFFFFFFF.toInt()

    /**
     * Eight distinct pink-family tones near the brand `#FF4D9E`: brand pink, berry rose, coral,
     * orchid, raspberry, plum, rose pink and fuchsia orchid.
     */
    private val PINK_PALETTE = listOf(
        0xFFFF4D9E.toInt(),
        0xFFBE3A7A.toInt(),
        0xFFF65B72.toInt(),
        0xFFD64FB8.toInt(),
        0xFFE04363.toInt(),
        0xFF9E438C.toInt(),
        0xFFE864A8.toInt(),
        0xFFB84CC0.toInt(),
    )

    /** Colours cycle in catalog order so icons that sit close in the catalog get different tones. */
    private val tileColorByIconId: Map<String, Int> =
        PoiCatalog.iconIds.withIndex().associate { (index, id) ->
            id to PINK_PALETTE[index % PINK_PALETTE.size]
        }

    /**
     * Registers all 26 POI icons on [style] (id = [PoiCategory.iconId]). Safe to call after every
     * style load; existing images are kept as-is.
     *
     * MapLibre draws a registered bitmap 1 image pixel = 1 screen pixel, so the 72x72 art grid
     * is rasterised at `MAP_BASE_DP * density` physical pixels: it stays crisp on high-density
     * screens while `icon-size` still produces the intended dp-sized badge on the map.
     */
    fun registerAll(style: Style, density: Float = 1f) {
        val pixels = (MAP_BASE_DP * density.coerceAtLeast(1f)).roundToInt()
        for (category in PoiCatalog.categories) {
            if (style.getImage(category.iconId) == null) {
                style.addImage(category.iconId, createIcon(category.iconId, pixels))
            }
        }
    }

    /**
     * Renders [iconId] on a square transparent bitmap. The map uses the default 72x72 px canvas;
     * UI previews can request a larger pixel size for extra sharpness.
     */
    fun createIcon(iconId: String, sizePx: Int = ICON_SIZE): Bitmap {
        val size = sizePx.coerceAtLeast(16)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val scale = size / ART_SIZE
        if (scale != 1f) canvas.scale(scale, scale)

        val tile = tileColorByIconId[iconId] ?: PINK_PALETTE.first()
        drawTile(canvas, tile)
        when (iconId) {
            "poi_fuel" -> drawFuel(canvas, PICTURE_WHITE)
            "poi_ev" -> drawBolt(canvas, PICTURE_WHITE)
            "poi_repair" -> drawWrench(canvas, PICTURE_WHITE, tile)
            "poi_wash" -> drawCarWash(canvas, PICTURE_WHITE, tile)
            "poi_car" -> drawCar(canvas, PICTURE_WHITE, tile)
            "poi_restaurant" -> drawForkKnife(canvas, PICTURE_WHITE)
            "poi_fastfood" -> drawBurger(canvas, PICTURE_WHITE, tile)
            "poi_cafe" -> drawCoffee(canvas, PICTURE_WHITE)
            "poi_bakery" -> drawBread(canvas, PICTURE_WHITE, tile)
            "poi_bar" -> drawCocktail(canvas, PICTURE_WHITE)
            "poi_clothes" -> drawTshirt(canvas, PICTURE_WHITE)
            "poi_shoes" -> drawShoe(canvas, PICTURE_WHITE, tile)
            "poi_barber" -> drawScissors(canvas, PICTURE_WHITE)
            "poi_shop" -> drawShoppingBag(canvas, PICTURE_WHITE)
            "poi_electronics" -> drawHeadphones(canvas, PICTURE_WHITE)
            "poi_phone" -> drawPhone(canvas, PICTURE_WHITE, tile)
            "poi_transit" -> drawBus(canvas, PICTURE_WHITE, tile)
            "poi_train" -> drawTrain(canvas, PICTURE_WHITE, tile)
            "poi_ferry" -> drawFerry(canvas, PICTURE_WHITE, tile)
            "poi_parking" -> drawParkingLetter(canvas, PICTURE_WHITE)
            "poi_bank" -> drawBanknote(canvas, PICTURE_WHITE)
            "poi_gym" -> drawDumbbell(canvas, PICTURE_WHITE)
            "poi_cinema" -> drawClapper(canvas, PICTURE_WHITE, tile)
            "poi_theatre" -> drawMasks(canvas, PICTURE_WHITE, tile)
            "poi_hospital" -> drawMedicalCross(canvas, PICTURE_WHITE)
            "poi_police" -> drawPoliceShield(canvas, PICTURE_WHITE, tile)
            "poi_place" -> drawPlacePin(canvas, PICTURE_WHITE, tile)
            else -> drawShoppingBag(canvas, PICTURE_WHITE)
        }
        return bitmap
    }

    // region Badge frames

    private fun drawTile(canvas: Canvas, fillColor: Int) {
        val rect = RectF(EDGE_INSET, EDGE_INSET, ART_SIZE - EDGE_INSET, ART_SIZE - EDGE_INSET)
        canvas.drawRoundRect(rect, TILE_RADIUS, TILE_RADIUS, fill(fillColor))
        canvas.drawRoundRect(rect, TILE_RADIUS, TILE_RADIUS, stroke(INK, BORDER_WIDTH, join = Paint.Join.ROUND))
    }

    // endregion

    // region Pictograms

    private fun drawFuel(canvas: Canvas, fg: Int) {
        canvas.drawRoundRect(RectF(18f, 17f, 38f, 52f), 4f, 4f, stroke(fg, 4.2f, join = Paint.Join.ROUND))
        canvas.drawRoundRect(RectF(24f, 23f, 32f, 30f), 1.5f, 1.5f, fill(fg))
        canvas.drawLine(13f, 52.5f, 43f, 52.5f, stroke(fg, 4.4f))
        val hose = Path().apply {
            moveTo(38f, 32f)
            lineTo(46f, 32f)
            quadTo(51f, 32f, 51f, 37f)
            lineTo(51f, 47f)
        }
        canvas.drawPath(hose, stroke(fg, 4f))
        canvas.drawRoundRect(RectF(46f, 44f, 55.5f, 50f), 2.5f, 2.5f, fill(fg))
    }

    private fun drawBolt(canvas: Canvas, fg: Int) {
        val bolt = Path().apply {
            moveTo(42f, 12f)
            lineTo(23f, 39f)
            lineTo(34f, 39f)
            lineTo(29f, 60f)
            lineTo(49f, 31f)
            lineTo(37.5f, 31f)
            close()
        }
        canvas.drawPath(bolt, fill(fg))
    }

    private fun drawWrench(canvas: Canvas, fg: Int, bg: Int) {
        canvas.drawLine(21f, 52f, 42f, 31f, stroke(fg, 8f))
        canvas.drawCircle(46.5f, 25.5f, 11f, fill(fg))
        // Open jaw notch cut out of the head with the tile color.
        canvas.drawCircle(53f, 19f, 6.8f, fill(bg))
        canvas.drawCircle(21.5f, 51.5f, 2.4f, fill(bg))
    }

    private fun drawCarWash(canvas: Canvas, fg: Int, bg: Int) {
        val drops = listOf(Triple(21f, 22f, 5.2f), Triple(36f, 17f, 6f), Triple(51f, 22f, 5.2f))
        for ((x, y, r) in drops) {
            val drop = Path().apply {
                moveTo(x, y - r * 1.9f)
                cubicTo(x + r * 1.25f, y - r * 0.2f, x + r * 1.05f, y + r, x, y + r)
                cubicTo(x - r * 1.05f, y + r, x - r * 1.25f, y - r * 0.2f, x, y - r * 1.9f)
                close()
            }
            canvas.drawPath(drop, fill(fg))
        }
        canvas.drawRoundRect(RectF(25f, 27f, 47f, 42f), 5f, 5f, fill(fg))
        canvas.drawRoundRect(RectF(14f, 36f, 58f, 49f), 5f, 5f, fill(fg))
        canvas.drawRoundRect(RectF(28f, 30.5f, 35f, 37.5f), 1.5f, 1.5f, fill(bg))
        canvas.drawRoundRect(RectF(37f, 30.5f, 44f, 37.5f), 1.5f, 1.5f, fill(bg))
        canvas.drawCircle(24f, 50f, 6f, fill(fg))
        canvas.drawCircle(48f, 50f, 6f, fill(fg))
        canvas.drawCircle(24f, 50f, 2.4f, fill(bg))
        canvas.drawCircle(48f, 50f, 2.4f, fill(bg))
    }

    private fun drawForkKnife(canvas: Canvas, fg: Int) {
        val tine = stroke(fg, 4f)
        val forkHead = Path().apply {
            moveTo(20.5f, 14f)
            lineTo(20.5f, 28f)
            quadTo(20.5f, 35.5f, 27.5f, 35.5f)
            quadTo(34.5f, 35.5f, 34.5f, 28f)
            lineTo(34.5f, 14f)
        }
        canvas.drawPath(forkHead, tine)
        canvas.drawLine(27.5f, 15f, 27.5f, 31f, tine)
        canvas.drawLine(27.5f, 35f, 27.5f, 56f, stroke(fg, 4.6f))

        val blade = Path().apply {
            moveTo(42f, 14f)
            quadTo(49.5f, 17f, 49.5f, 25f)
            lineTo(49.5f, 35f)
            lineTo(42f, 35f)
            quadTo(42f, 24f, 42f, 14f)
            close()
        }
        canvas.drawPath(blade, fill(fg))
        canvas.drawLine(46f, 34f, 46f, 56f, stroke(fg, 4.6f))
    }

    private fun drawBurger(canvas: Canvas, fg: Int, bg: Int) {
        val topBun = Path().apply {
            moveTo(16.5f, 36f)
            cubicTo(16.5f, 24f, 25f, 16.5f, 36f, 16.5f)
            cubicTo(47f, 16.5f, 55.5f, 24f, 55.5f, 36f)
            close()
        }
        canvas.drawPath(topBun, fill(fg))
        val sesame = fill(bg)
        canvas.drawOval(RectF(26f, 26.5f, 30.6f, 29.6f), sesame)
        canvas.drawOval(RectF(34f, 22.6f, 38.6f, 25.7f), sesame)
        canvas.drawOval(RectF(41.4f, 26.5f, 46f, 29.6f), sesame)
        canvas.drawRoundRect(RectF(15f, 38.5f, 57f, 44.5f), 3f, 3f, fill(fg))
        canvas.drawRoundRect(RectF(18.5f, 47f, 53.5f, 54.5f), 3.8f, 3.8f, fill(fg))
    }

    private fun drawPlacePin(canvas: Canvas, fg: Int, bg: Int) {
        val pin = Path().apply {
            moveTo(36f, 59f)
            cubicTo(31f, 50f, 18f, 40f, 18f, 28f)
            cubicTo(18f, 17.5f, 26f, 11f, 36f, 11f)
            cubicTo(46f, 11f, 54f, 17.5f, 54f, 28f)
            cubicTo(54f, 40f, 41f, 50f, 36f, 59f)
            close()
        }
        canvas.drawPath(pin, fill(fg))
        canvas.drawCircle(36f, 28f, 7.5f, fill(bg))
    }

    private fun drawCoffee(canvas: Canvas, fg: Int) {
        val cup = Path().apply {
            moveTo(17f, 29f)
            lineTo(45f, 29f)
            lineTo(43f, 41.5f)
            quadTo(42f, 47.5f, 36.5f, 47.5f)
            lineTo(25.5f, 47.5f)
            quadTo(20f, 47.5f, 19f, 41.5f)
            close()
        }
        canvas.drawPath(cup, fill(fg))
        canvas.drawArc(RectF(37f, 31f, 52f, 45f), -90f, 180f, false, stroke(fg, 4.2f))
        canvas.drawLine(14f, 53.5f, 56f, 53.5f, stroke(fg, 4.2f))
        val steam = stroke(fg, 3.2f)
        val s1 = Path().apply {
            moveTo(25f, 23.5f)
            quadTo(22f, 19.5f, 25.5f, 14f)
        }
        val s2 = Path().apply {
            moveTo(36f, 23.5f)
            quadTo(33f, 19.5f, 36.5f, 14f)
        }
        canvas.drawPath(s1, steam)
        canvas.drawPath(s2, steam)
    }

    private fun drawCocktail(canvas: Canvas, fg: Int) {
        canvas.drawPath(
            Path().apply {
                moveTo(25.5f, 26f)
                lineTo(46.5f, 26f)
                lineTo(36f, 38.5f)
                close()
            },
            fill(fg),
        )
        canvas.drawPath(
            Path().apply {
                moveTo(17f, 17.5f)
                lineTo(55f, 17.5f)
                lineTo(36f, 43f)
                close()
            },
            stroke(fg, 4.2f, join = Paint.Join.ROUND),
        )
        canvas.drawLine(36f, 43f, 36f, 55f, stroke(fg, 4.2f))
        canvas.drawLine(24.5f, 55f, 47.5f, 55f, stroke(fg, 4.2f))
        canvas.drawLine(41f, 25f, 49.5f, 13.5f, stroke(fg, 2.8f))
        canvas.drawCircle(50f, 13.5f, 3.6f, fill(fg))
    }

    private fun drawTshirt(canvas: Canvas, fg: Int) {
        val shirt = Path().apply {
            moveTo(27f, 14f)
            lineTo(32.5f, 20.5f)
            lineTo(39.5f, 20.5f)
            lineTo(45f, 14f)
            lineTo(57f, 20.5f)
            lineTo(52f, 29f)
            lineTo(46.5f, 26f)
            lineTo(46.5f, 57f)
            lineTo(25.5f, 57f)
            lineTo(25.5f, 26f)
            lineTo(20f, 29f)
            lineTo(15f, 20.5f)
            close()
        }
        val paint = fill(fg).apply {
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 2.2f
            strokeJoin = Paint.Join.ROUND
        }
        canvas.drawPath(shirt, paint)
    }

    private fun drawScissors(canvas: Canvas, fg: Int) {
        val blade = stroke(fg, 4.2f)
        canvas.drawLine(18.5f, 16f, 49.5f, 49f, blade)
        canvas.drawLine(53.5f, 16f, 22.5f, 49f, blade)
        canvas.drawCircle(51f, 51f, 6.4f, stroke(fg, 4.2f))
        canvas.drawCircle(21f, 51f, 6.4f, stroke(fg, 4.2f))
        canvas.drawCircle(36f, 34f, 3.2f, fill(fg))
    }

    private fun drawShoppingBag(canvas: Canvas, fg: Int) {
        canvas.drawRoundRect(RectF(19f, 27f, 53f, 57f), 4f, 4f, fill(fg))
        val handle = Path().apply { addArc(RectF(26f, 14f, 46f, 38f), 180f, 180f) }
        canvas.drawPath(handle, stroke(fg, 4.5f))
    }

    private fun drawHeadphones(canvas: Canvas, fg: Int) {
        canvas.drawArc(RectF(17f, 15f, 55f, 53f), 180f, 180f, false, stroke(fg, 5.2f))
        canvas.drawRoundRect(RectF(13f, 34f, 23.5f, 55f), 4.8f, 4.8f, fill(fg))
        canvas.drawRoundRect(RectF(48.5f, 34f, 59f, 55f), 4.8f, 4.8f, fill(fg))
    }

    private fun drawBus(canvas: Canvas, fg: Int, bg: Int) {
        canvas.drawRoundRect(RectF(19f, 13.5f, 53f, 51f), 5.5f, 5.5f, fill(fg))
        canvas.drawRoundRect(RectF(25f, 19.5f, 47f, 32.5f), 2f, 2f, fill(bg))
        canvas.drawCircle(27.5f, 41.5f, 3f, fill(bg))
        canvas.drawCircle(44.5f, 41.5f, 3f, fill(bg))
        canvas.drawCircle(26f, 54f, 5.2f, fill(fg))
        canvas.drawCircle(46f, 54f, 5.2f, fill(fg))
        canvas.drawCircle(26f, 54f, 2f, fill(bg))
        canvas.drawCircle(46f, 54f, 2f, fill(bg))
    }

    private fun drawCar(canvas: Canvas, fg: Int, bg: Int) {
        val cabin = Path().apply {
            moveTo(20f, 35f)
            lineTo(26f, 23f)
            quadTo(27.5f, 20.5f, 30.5f, 20.5f)
            lineTo(44f, 20.5f)
            quadTo(47f, 20.5f, 48.5f, 23f)
            lineTo(54.5f, 35f)
            close()
        }
        canvas.drawPath(cabin, fill(fg))
        canvas.drawRoundRect(RectF(13f, 32f, 59f, 47f), 6f, 6f, fill(fg))
        canvas.drawRoundRect(RectF(27.5f, 25.5f, 36f, 33f), 1.6f, 1.6f, fill(bg))
        canvas.drawRoundRect(RectF(38.5f, 25.5f, 47f, 33f), 1.6f, 1.6f, fill(bg))
        canvas.drawCircle(23f, 48.5f, 6.2f, fill(fg))
        canvas.drawCircle(49f, 48.5f, 6.2f, fill(fg))
        canvas.drawCircle(23f, 48.5f, 2.5f, fill(bg))
        canvas.drawCircle(49f, 48.5f, 2.5f, fill(bg))
    }

    private fun drawBread(canvas: Canvas, fg: Int, bg: Int) {
        val loaf = Path().apply {
            moveTo(14f, 46f)
            lineTo(14f, 38f)
            cubicTo(14f, 26f, 24f, 20f, 36f, 20f)
            cubicTo(48f, 20f, 58f, 26f, 58f, 38f)
            lineTo(58f, 46f)
            quadTo(58f, 52f, 52f, 52f)
            lineTo(20f, 52f)
            quadTo(14f, 52f, 14f, 46f)
            close()
        }
        canvas.drawPath(loaf, fill(fg))
        val score = stroke(bg, 3.6f)
        canvas.drawLine(23f, 36f, 28.5f, 29f, score)
        canvas.drawLine(34f, 36f, 39.5f, 29f, score)
        canvas.drawLine(44.5f, 36f, 50f, 29f, score)
    }

    private fun drawTrain(canvas: Canvas, fg: Int, bg: Int) {
        canvas.drawRoundRect(RectF(18f, 14f, 54f, 47f), 7f, 7f, fill(fg))
        canvas.drawRoundRect(RectF(24f, 20f, 48f, 33f), 2.6f, 2.6f, fill(bg))
        canvas.drawCircle(26f, 40f, 3.2f, fill(bg))
        canvas.drawCircle(46f, 40f, 3.2f, fill(bg))
        val track = stroke(fg, 4f)
        canvas.drawLine(27f, 46f, 20f, 58f, track)
        canvas.drawLine(45f, 46f, 52f, 58f, track)
        canvas.drawLine(21f, 55f, 51f, 55f, track)
    }

    private fun drawFerry(canvas: Canvas, fg: Int, bg: Int) {
        canvas.drawRoundRect(RectF(32f, 19f, 40f, 30f), 2f, 2f, fill(fg))
        canvas.drawRoundRect(RectF(23f, 28f, 49f, 41f), 3f, 3f, fill(fg))
        canvas.drawRoundRect(RectF(28f, 32f, 34f, 37f), 1.4f, 1.4f, fill(bg))
        canvas.drawRoundRect(RectF(38f, 32f, 44f, 37f), 1.4f, 1.4f, fill(bg))
        val hull = Path().apply {
            moveTo(13f, 40f)
            lineTo(59f, 40f)
            lineTo(53f, 50f)
            lineTo(19f, 50f)
            close()
        }
        canvas.drawPath(hull, fill(fg))
        val wave = Path().apply {
            moveTo(15f, 55f)
            quadTo(19.5f, 52f, 24f, 55f)
            quadTo(28.5f, 58f, 33f, 55f)
            quadTo(37.5f, 52f, 42f, 55f)
            quadTo(46.5f, 58f, 51f, 55f)
            quadTo(54f, 53f, 57f, 55f)
        }
        canvas.drawPath(wave, stroke(fg, 3.2f))
    }

    private fun drawClapper(canvas: Canvas, fg: Int, bg: Int) {
        canvas.drawRoundRect(RectF(15f, 20f, 57f, 29f), 2.2f, 2.2f, fill(fg))
        for (x in listOf(19.5f, 30.5f, 41.5f)) {
            val stripe = Path().apply {
                moveTo(x, 29f)
                lineTo(x + 4.6f, 29f)
                lineTo(x + 8.6f, 20f)
                lineTo(x + 4f, 20f)
                close()
            }
            canvas.drawPath(stripe, fill(bg))
        }
        canvas.drawRoundRect(RectF(15f, 33f, 57f, 56f), 3.4f, 3.4f, fill(fg))
        val play = Path().apply {
            moveTo(31f, 39f)
            lineTo(31f, 50f)
            lineTo(41.5f, 44.5f)
            close()
        }
        canvas.drawPath(play, fill(bg))
    }

    private fun drawMasks(canvas: Canvas, fg: Int, bg: Int) {
        canvas.drawOval(RectF(12f, 15f, 34f, 49f), fill(fg))
        canvas.drawOval(RectF(38f, 23f, 60f, 57f), fill(fg))
        val eye = fill(bg)
        canvas.drawCircle(19f, 27f, 2.4f, eye)
        canvas.drawCircle(27f, 27f, 2.4f, eye)
        canvas.drawCircle(45f, 35f, 2.4f, eye)
        canvas.drawCircle(53f, 35f, 2.4f, eye)
        val mouth = stroke(bg, 2.9f)
        val smile = Path().apply {
            moveTo(17.5f, 34.5f)
            quadTo(23f, 41.5f, 28.5f, 34.5f)
        }
        canvas.drawPath(smile, mouth)
        val frown = Path().apply {
            moveTo(43.5f, 47f)
            quadTo(49f, 40f, 54.5f, 47f)
        }
        canvas.drawPath(frown, mouth)
    }

    private fun drawShoe(canvas: Canvas, fg: Int, bg: Int) {
        val upper = Path().apply {
            moveTo(14f, 45f)
            lineTo(14f, 27f)
            quadTo(14f, 21f, 20f, 21f)
            lineTo(26f, 21f)
            quadTo(31f, 21f, 33f, 27f)
            lineTo(38f, 37f)
            quadTo(45f, 33f, 53f, 39f)
            quadTo(59f, 42f, 59f, 45f)
            close()
        }
        canvas.drawPath(upper, fill(fg))
        canvas.drawRoundRect(RectF(12f, 44f, 60f, 54f), 4.5f, 4.5f, fill(fg))
        val stripe = Path().apply {
            moveTo(19f, 36f)
            quadTo(31f, 42f, 44f, 39f)
        }
        canvas.drawPath(stripe, stroke(bg, 3.2f))
    }

    private fun drawPhone(canvas: Canvas, fg: Int, bg: Int) {
        canvas.drawRoundRect(RectF(21f, 12f, 51f, 60f), 6f, 6f, fill(fg))
        canvas.drawRoundRect(RectF(25f, 18f, 47f, 50f), 2.4f, 2.4f, fill(bg))
        canvas.drawLine(32.5f, 15f, 39.5f, 15f, stroke(bg, 2.2f))
        canvas.drawCircle(36f, 55f, 2.4f, fill(bg))
    }

    // endregion

    // region Special pictograms

    private fun drawParkingLetter(canvas: Canvas, fg: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            textSize = 52f
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val metrics = paint.fontMetrics
        val baseline = 36f - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText("P", 36f, baseline, paint)
    }

    private fun drawBanknote(canvas: Canvas, fg: Int) {
        canvas.drawRoundRect(
            RectF(14f, 23f, 58f, 49f),
            3.5f,
            3.5f,
            stroke(fg, 4f, join = Paint.Join.ROUND),
        )
        canvas.drawCircle(36f, 36f, 6.2f, stroke(fg, 3.6f))
        canvas.drawCircle(22.5f, 36f, 2.4f, fill(fg))
        canvas.drawCircle(49.5f, 36f, 2.4f, fill(fg))
    }

    private fun drawDumbbell(canvas: Canvas, fg: Int) {
        val paint = fill(fg)
        canvas.drawRoundRect(RectF(13f, 24f, 21f, 48f), 3f, 3f, paint)
        canvas.drawRoundRect(RectF(22f, 28f, 28f, 44f), 2.5f, 2.5f, paint)
        canvas.drawRoundRect(RectF(27f, 33.5f, 45f, 38.5f), 2.5f, 2.5f, paint)
        canvas.drawRoundRect(RectF(44f, 28f, 50f, 44f), 2.5f, 2.5f, paint)
        canvas.drawRoundRect(RectF(51f, 24f, 59f, 48f), 3f, 3f, paint)
    }

    private fun drawMedicalCross(canvas: Canvas, fg: Int) {
        canvas.drawRoundRect(RectF(19.5f, 31.5f, 52.5f, 40.5f), 2.8f, 2.8f, fill(fg))
        canvas.drawRoundRect(RectF(31.5f, 19.5f, 40.5f, 52.5f), 2.8f, 2.8f, fill(fg))
    }

    private fun drawPoliceShield(canvas: Canvas, fg: Int, starColor: Int) {
        val shield = Path().apply {
            moveTo(36f, 13.5f)
            lineTo(53f, 19.5f)
            lineTo(53f, 33f)
            cubicTo(53f, 44f, 46.5f, 52f, 36f, 57.5f)
            cubicTo(25.5f, 52f, 19f, 44f, 19f, 33f)
            lineTo(19f, 19.5f)
            close()
        }
        canvas.drawPath(shield, fill(fg))
        canvas.drawPath(starPath(36f, 33.5f, 10.5f, 4.5f), fill(starColor))
    }

    private fun starPath(cx: Float, cy: Float, outer: Float, inner: Float): Path {
        val path = Path()
        for (i in 0 until 10) {
            val radius = if (i % 2 == 0) outer else inner
            val angle = Math.toRadians((-90 + i * 36).toDouble())
            val x = cx + (radius * cos(angle)).toFloat()
            val y = cy + (radius * sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        return path
    }

    // endregion

    private fun fill(color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = color
    }

    private fun stroke(
        color: Int,
        width: Float,
        cap: Paint.Cap = Paint.Cap.ROUND,
        join: Paint.Join = Paint.Join.ROUND,
    ): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        this.color = color
        strokeWidth = width
        strokeCap = cap
        strokeJoin = join
    }
}
