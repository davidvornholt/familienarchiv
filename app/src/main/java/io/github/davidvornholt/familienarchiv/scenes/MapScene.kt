package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import io.github.davidvornholt.familienarchiv.archive.Dates
import io.github.davidvornholt.familienarchiv.archive.Destination
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Place
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Ease
import io.github.davidvornholt.familienarchiv.engine.Flight
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Spring
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.engine.Wish
import io.github.davidvornholt.familienarchiv.engine.alpha
import io.github.davidvornholt.familienarchiv.engine.lerp
import io.github.davidvornholt.familienarchiv.engine.phase
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** One drawing of the world, or of a part of it in more detail. tools/build_map.py makes them. */
private class Sheet(
    val name: String,
    val west: Double,
    val east: Double,
    south: Double,
    north: Double,
    /** The scale from which the sheet is needed, and from which it is fully there. */
    val from: Float,
    val full: Float,
) {
    val top = mercator(north)
    val bottom = mercator(south)

    fun holds(place: Place) = place.lon in west + 1..east - 1 && mercator(place.lat) in bottom + 1..top - 1
}

private fun mercator(lat: Double) = Math.toDegrees(ln(tan(PI / 4 + Math.toRadians(lat) / 2)))

/** The place one would point to when asked for the next one above or below. Near is good, and straight up or down is better. */
internal fun neighbour(
    places: List<Place>,
    from: Int,
    up: Boolean,
): Int? {
    fun effort(place: Place): Double? {
        val aside = place.lon - places[from].lon
        val ahead = (mercator(place.lat) - mercator(places[from].lat)) * if (up) 1 else -1
        val way = hypot(aside, ahead)
        return if (ahead > 0) way * way / ahead else null
    }
    return places.indices.filter { effort(places[it]) != null }.minByOrNull { effort(places[it])!! }
}

/** Every place the family brought pictures from. Left and right go through the list below, up and down across the map. */
class MapScene(
    stage: Stage,
    start: Place? = null,
) : Scene(stage) {
    private class View(
        val x: Double,
        val y: Double,
        /** Pixels per degree. */
        val scale: Double,
    )

    private val sheets =
        listOf(
            Sheet("welt", -170.0, 180.0, -56.0, 74.0, 0f, 0f),
            Sheet("europa", -28.0, 44.0, 27.0, 68.0, 14f, 22f),
            Sheet("mitte", 4.0, 16.5, 45.5, 55.5, 60f, 90f),
        )
    private val stops = stage.archive.destinations
    private var chosen = stops.indexOfFirst { it.place == start }.coerceAtLeast(0)
    private var before: Destination? = null

    /** The last step up or down, so that the opposite key undoes it. */
    private var step: Pair<Key, Int>? = null
    private var climbed = false
    private val hinting get() = !climbed && stops.size > 2
    private var from = View(20.0, 25.0, 5.6)
    private var to = viewOf(stops[chosen])
    private var now = from
    private var flown = 0f
    private var flightSeconds = 2.4f
    private var dip = 0.0
    private val groups = stops.indices.groupBy { stops[it].place.region }
    private val groupOf = stops.indices.map { i -> groups.keys.indexOf(stops[i].place.region) }
    private val strip = Spring(chosen.toFloat(), 11f)
    private val rect = RectF()
    private val route = Path()
    private val line =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f
            color = Colours.film
        }
    private val taken = ArrayList<RectF>()

    override val spoken get() = stops[chosen].run { "${place.name}. $summary" }

    private fun viewOf(stop: Destination): View {
        val scale =
            when {
                sheets[2].holds(stop.place) -> 190.0
                sheets[1].holds(stop.place) -> 52.0
                else -> 19.0
            }
        return View(stop.place.lon, mercator(stop.place.lat), scale)
    }

    private fun flyTo(index: Int) {
        before = stops[chosen]
        chosen = index
        strip.target = index.toFloat()
        from = now
        to = viewOf(stops[index])
        flown = 0f
        val way = hypot(to.x - from.x, to.y - from.y)
        // Far away places need a view from higher up, as on a real flight.
        dip = max(0.0, ln(way * min(from.scale, to.scale) / 700))
        flightSeconds = (1.1 + dip * 0.55 + abs(ln(to.scale / from.scale)) * 0.25).coerceAtMost(3.2).toFloat()
    }

    private fun screenX(lon: Double) = (CENTRE_X + (lon - now.x) * now.scale).toFloat()

    private fun screenY(mercator: Double) = (CENTRE_Y - (mercator - now.y) * now.scale).toFloat()

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        flown = min(1f, flown + dt / flightSeconds)
        val t = Ease.inOut(flown).toDouble()
        now =
            View(
                from.x + (to.x - from.x) * t,
                from.y + (to.y - from.y) * t,
                exp(ln(from.scale) + (ln(to.scale) - ln(from.scale)) * t - dip * sin(PI * t)),
            )
        canvas.drawColor(SEA)
        for (sheet in sheets) {
            val alpha = if (sheet.full == 0f) 1f else phase(now.scale.toFloat(), sheet.from, sheet.full)
            if (alpha <= 0 && to.scale < sheet.from) continue
            val picture = pictures[Wish.Sheet(sheet.name)] ?: continue
            rect.set(screenX(sheet.west), screenY(sheet.top), screenX(sheet.east), screenY(sheet.bottom))
            if (rect.intersects(0f, 0f, 1920f, 1080f)) ink.stretch(canvas, picture.bitmap, rect, alpha * stage.appear(picture, 300f))
        }
        drawRoute(canvas, t.toFloat())
        drawPins(canvas)
        drawWords(canvas)
        drawStrip(canvas, dt)
        return true
    }

    private fun drawRoute(
        canvas: Canvas,
        t: Float,
    ) {
        val start = before?.place ?: return
        val alpha = 1 - phase(flown, 0.86f, 1f)
        if (alpha <= 0) return
        val end = stops[chosen].place
        val x0 = screenX(start.lon)
        val y0 = screenY(mercator(start.lat))
        val x1 = screenX(end.lon)
        val y1 = screenY(mercator(end.lat))
        val bend = hypot(x1 - x0, y1 - y0) * 0.18f
        route.rewind()
        val steps = 40
        for (i in 0..(steps * t).toInt()) {
            val s = i / steps.toFloat()
            val lift = 4 * s * (1 - s) * bend
            val x = lerp(x0, x1, s)
            val y = lerp(y0, y1, s) - lift
            if (i == 0) route.moveTo(x, y) else route.lineTo(x, y)
        }
        line.alpha = (alpha * 255).toInt()
        canvas.drawPath(route, line)
    }

    private var headline = 0f

    private fun drawPins(canvas: Canvas) {
        taken.clear()
        // Nothing may lie under the words at the top left.
        taken += RectF(0f, 0f, Stage.MARGIN + max(headline, 560f) + 40, 310f)
        if (hinting) taken += RectF(1804 - ink.measure(HINT, 30f, 450), 36f, 1920f, 92f)
        val pins =
            stops.indices.map { it to PointF(screenX(stops[it].place.lon), screenY(mercator(stops[it].place.lat))) }.filter { (i, at) ->
                at.x in -50f..1970f && at.y in -50f..860f && (i == chosen || !taken[0].contains(at.x, at.y))
            }
        for ((i, at) in pins) {
            if (i == chosen) continue
            ink.dot(canvas, at.x, at.y, 10f, Colours.night.alpha(0.7f))
            ink.dot(canvas, at.x, at.y, 7f, Colours.paper)
            taken += RectF(at.x - 10, at.y - 10, at.x + 10, at.y + 10)
        }
        val here = pins.firstOrNull { it.first == chosen }?.second
        if (here != null) {
            val beat = (age * 0.6f) % 1
            ink.dot(canvas, here.x, here.y, 14 + 46 * Ease.out(beat), Colours.film.alpha(0.35f * (1 - beat)))
            ink.dot(canvas, here.x, here.y, 15f, Colours.film)
            taken += RectF(here.x - 46, here.y - 30, here.x + 46, here.y + 30)
        }
        if (flown < 1f) return
        for ((i, at) in pins) {
            if (i == chosen) continue
            val name = stops[i].place.name
            val wide = ink.measure(name, 27f, 500)
            val label =
                listOf(at.x + 20, at.x - 20 - wide)
                    .map { RectF(it - 4, at.y - 18, it + wide + 4, at.y + 18) }
                    .firstOrNull { spot -> taken.none { RectF.intersects(it, spot) } } ?: continue
            taken += label
            ink.line(canvas, name, label.left + 4, at.y + 9, 27f, Colours.paper.alpha(0.9f), 500)
        }
    }

    private fun drawWords(canvas: Canvas) {
        val stop = stops[chosen]
        ink.shadeDown(canvas, 420f, 0.85f)
        val alpha = Ease.inOut(phase(flown, 0.35f, 0.75f))
        ink.line(canvas, stop.place.name, Stage.MARGIN, 168f, 104f, Colours.paper.alpha(alpha), 650, 92f, room = 1700f)
        val years = Dates.years(stop.years)
        headline = max(ink.measure(stop.place.name, 104f, 650, 92f), ink.measure(years, 38f, 550))
        ink.line(canvas, years, Stage.MARGIN, 230f, 38f, Colours.paper.alpha(alpha), 550)
        ink.line(canvas, stop.summary, Stage.MARGIN, 280f, 34f, Colours.quiet.alpha(alpha), 450)
        if (!hinting) return
        val hint = Ease.inOut(phase(age, 2.5f, 3.5f))
        ink.line(canvas, HINT, 1824f, 72f, 30f, Colours.quiet.alpha(hint), 450, align = 1f)
    }

    private fun drawStrip(
        canvas: Canvas,
        dt: Float,
    ) {
        val at = strip.step(dt)
        ink.shadeUp(canvas, 460f, 0.95f)
        drawRegions(canvas, at)
        for (i in stops.indices) {
            val lift = 1 - min(1f, abs(i - at))
            card(i, at, lift)
            if (rect.right < -20 || rect.left > 1960) continue
            if (lift >
                0
            ) {
                ink.box(canvas, rect.left - 8 * lift, rect.top - 8 * lift, rect.right + 8 * lift, rect.bottom + 8 * lift, Colours.paper)
            }
            stage.drawItem(canvas, stops[i].cover, rect, sharp = false)
            ink.line(
                canvas,
                stops[i].place.name,
                rect.left,
                1046f,
                28f,
                blend(Colours.quiet, Colours.paper, lift),
                550,
                room =
                    rect.width() + 12,
            )
        }
    }

    /** The heading of the current region stays in view while its cards pass below. */
    private fun drawRegions(
        canvas: Canvas,
        at: Float,
    ) {
        for ((region, cards) in groups) {
            card(cards.last(), at, 1 - min(1f, abs(cards.last() - at)))
            val end = rect.right
            card(cards.first(), at, 1 - min(1f, abs(cards.first() - at)))
            if (end < 0 || rect.left > 1920) continue
            val near = 1 - max(cards.first() - at, at - cards.last()).coerceIn(0f, 1f)
            val x = max(rect.left, min(Stage.MARGIN, end - ink.measure(region, 30f, 600)))
            // Above the large card, or right above the small ones.
            ink.line(canvas, region, x, lerp(838f, 752f, near), 30f, blend(Colours.quiet, Colours.film, near), 600)
        }
    }

    /** Where a card would stand if none was large. */
    private fun start(i: Int) = i * (SMALL + 26) + GAP * groupOf[i]

    private fun card(
        i: Int,
        at: Float,
        lift: Float,
    ) {
        // Cards behind the large one move over to make room for it.
        val extra = if (i > at) min(1f, i - at) * (LARGE - SMALL) else 0f
        val here = floor(at).toInt().coerceIn(stops.indices)
        val seen = lerp(start(here), start((here + 1).coerceAtMost(stops.size - 1)), at - here)
        val left = Stage.MARGIN + start(i) - seen + extra
        val wide = lerp(SMALL, LARGE, lift)
        rect.set(left, 1000 - wide * 0.667f, left + wide, 1000f)
    }

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        when (key) {
            Key.LEFT, Key.RIGHT -> {
                val next = chosen + if (key == Key.RIGHT) 1 else -1
                if (next !in stops.indices) return false
                step = null
                flyTo(next)
            }

            Key.UP, Key.DOWN -> {
                val back = step?.takeIf { it.first != key }?.second
                val next = back ?: neighbour(stops.map { it.place }, chosen, up = key == Key.UP) ?: return false
                step = if (back == null) key to chosen else null
                climbed = true
                flyTo(next)
            }

            Key.OK -> {
                open()
            }

            Key.BACK -> {
                stage.back()
            }

            else -> {
                return false
            }
        }
        return true
    }

    private fun open() {
        val stop = stops[chosen]
        val album = stop.albums.singleOrNull()
        card(chosen, strip.value, 1f)
        when {
            album != null && stop.films.isEmpty() -> {
                stage.open(
                    AlbumScene(stage, album),
                    // Right after a long way the card may still be on its way in.
                    Flight(album.hero, RectF(rect), Stage.screen, album).takeIf { rect.left >= 0 && rect.right <= 1920 },
                )
            }

            stop.albums.isEmpty() && stop.films.size == 1 -> {
                stage.open(ViewerScene(stage, stop.films, stop.films[0]))
            }

            else -> {
                stage.open(ShelfScene(stage, Shelves.place(stop)))
            }
        }
    }

    override fun spotOf(item: Item): RectF? {
        val stop = stops[chosen]
        if (stop.albums.singleOrNull()?.hero !== item) return null
        strip.snap(strip.target)
        card(chosen, strip.value, 1f)
        return rect
    }

    private companion object {
        const val CENTRE_X = 1040.0
        const val CENTRE_Y = 500.0
        const val SMALL = 210f
        const val LARGE = 330f
        const val GAP = 60f
        const val HINT = "Links und rechts durch die Liste, hoch und runter über die Karte"
        val SEA = 0xFF090C0F.toInt()
    }
}
