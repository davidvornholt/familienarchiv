package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import android.graphics.RectF
import io.github.davidvornholt.familienarchiv.archive.Album
import io.github.davidvornholt.familienarchiv.archive.Archive
import io.github.davidvornholt.familienarchiv.archive.Counts
import io.github.davidvornholt.familienarchiv.archive.Dates
import io.github.davidvornholt.familienarchiv.archive.Destination
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Flight
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Roller
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Signs
import io.github.davidvornholt.familienarchiv.engine.Spring
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.engine.Wish
import io.github.davidvornholt.familienarchiv.engine.alpha
import io.github.davidvornholt.familienarchiv.engine.approach
import kotlin.math.abs

/** A print on the shelf: an album, or a single film. */
class Print(
    val item: Item,
    val album: Album?,
    val title: String,
    val line: String,
)

class Section(
    val year: Int?,
    val label: String,
    val lines: List<String>,
    val prints: List<Print>,
)

object Shelves {
    fun print(album: Album) = Print(album.hero, album, album.title, album.period)

    fun years(archive: Archive) =
        archive.years.map { group -> Section(group.year, group.label, group.summary.split(" · "), group.albums.map(::print)) }

    fun films(archive: Archive) =
        archive.films.groupBy { it.album.year }.toSortedMap(compareBy { it ?: Int.MAX_VALUE }).map { (year, films) ->
            val lines = listOf(Counts.of(films), length(films))
            Section(
                year,
                year?.toString() ?: "Ohne Jahr",
                lines,
                films.map {
                    Print(it, null, it.caption.ifEmpty { it.album.title }, Dates.long(it.date))
                },
            )
        }

    private fun length(films: List<Item>): String {
        val minutes = (films.sumOf { it.seconds } / 60).toInt().coerceAtLeast(1)
        return if (minutes < 90) Counts.plural(minutes, "Minute", "Minuten") else Counts.plural((minutes + 30) / 60, "Stunde", "Stunden")
    }

    fun place(destination: Destination): List<Section> {
        val prints =
            destination.albums.map(::print) +
                destination.films.map { Print(it, null, it.caption.ifEmpty { it.album.title }, Dates.long(it.date)) }
        return listOf(
            Section(null, destination.place.name, destination.summary.split(" · "), prints.sortedBy { it.album?.start ?: it.item.date }),
        )
    }
}

/** All albums, year after year. The year stays in view on the left and rolls on with the albums. */
class ShelfScene(
    stage: Stage,
    private val sections: List<Section>,
    start: Album? = null,
) : Scene(stage) {
    private class Place(
        val print: Print,
        val section: Int,
        val left: Float,
        val top: Float,
        val row: Int,
        val column: Int,
    )

    private val places = ArrayList<Place>()
    private val tops = FloatArray(sections.size)
    private val firsts = arrayOfNulls<Place>(sections.size)
    private val height: Float
    private val labels = FloatArray(sections.size)
    private var chosen = 0
    private var anchor = 0
    private val scroll: Spring
    private val lift: FloatArray
    private var onYears = false
    private var yearGlow = 0f
    private val roller: Roller
    private val rect = RectF()

    init {
        val rows = ArrayList<MutableList<Pair<Int, Print>>>()
        sections.forEachIndexed { s, section ->
            // A year stays together: it shares a row with others only if all of it fits.
            if (rows.isEmpty() || rows.last().size + section.prints.size > COLUMNS) rows += ArrayList<Pair<Int, Print>>()
            for (print in section.prints) {
                if (rows.last().size == COLUMNS) rows += ArrayList<Pair<Int, Print>>()
                rows.last() += s to print
            }
        }
        var y = TOP
        rows.forEachIndexed { row, prints ->
            if (row > 0) y += ROW + if (prints.any { (s, _) -> firsts[s] == null }) LABEL else 0f
            prints.forEachIndexed { column, (s, print) ->
                val place = Place(print, s, LEFT + column * (WIDE + GAP), y, row, column)
                if (firsts[s] == null) {
                    firsts[s] = place
                    tops[s] = y
                }
                places += place
            }
        }
        height = y + ROW + 40
        chosen = places.indexOfFirst { it.print.album === start }.coerceAtLeast(0)
        anchor = places[chosen].column
        scroll = Spring(wantedScroll(), 11f)
        lift = FloatArray(places.size) { if (it == chosen) 1f else 0f }
        roller = Roller(sections[places[chosen].section].year ?: 0)
    }

    private val current get() = places[chosen]

    override val spoken get() = current.print.run { "$title. $line" }

    override fun shown() {
        current.print.album?.let { stage.notebook.lastAlbum = it.folder }
    }

    private fun wantedScroll() = (places[chosen].top - 300f).coerceIn(0f, (height - 1080f).coerceAtLeast(0f))

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        scroll.target = wantedScroll()
        val y = scroll.step(dt)
        yearGlow = approach(yearGlow, if (onYears) 1f else 0f, 14f, dt)
        var busy = scroll.moving || roller.moving || (yearGlow > 0 && yearGlow < 1)
        for (pass in 0..1) {
            places.forEachIndexed { i, place ->
                val top = place.top - y
                if (top > 1130 || top < -ROW - 80) return@forEachIndexed
                // The chosen print lies on top of its neighbours, so it comes last.
                if ((pass == 1) != (i == chosen)) return@forEachIndexed
                val target = if (i == chosen && !onYears) 1f else 0f
                lift[i] = approach(lift[i], target, 13f, dt)
                busy = drawPrint(canvas, place, top, lift[i]) || lift[i] != target || busy
            }
        }
        if (sections.size > 1) drawLabels(canvas, y, dt)
        drawMargin(canvas, y, dt)
        for (ahead in 1..COLUMNS * 2) {
            places.getOrNull(chosen + ahead)?.let { pictures.prepare(Wish.Thumb(it.print.item)) }
        }
        current.print.album?.let { if (age > 0.4f) pictures.prepare(Wish.Hero(it)) }
        return busy || !pictures.idle || age < 1f
    }

    private fun drawLabels(
        canvas: Canvas,
        y: Float,
        dt: Float,
    ) = firsts.forEachIndexed { s, place ->
        val top = (place ?: return@forEachIndexed).top - y - 26 - 8 * lift[places.indexOf(place)]
        if (top < -10 || top > 1120) return@forEachIndexed
        // At the start of a row, the large year in the margin already says it.
        val said = s == current.section && place.column == 0
        labels[s] = approach(labels[s], if (said) 0f else 1f, 10f, dt)
        ink.line(
            canvas,
            sections[s].label,
            place.left,
            top,
            36f,
            (
                if (s ==
                    current.section
                ) {
                    Colours.paper
                } else {
                    Colours.quiet
                }
            ).alpha(labels[s]),
            650,
            92f,
        )
    }

    private fun drawPrint(
        canvas: Canvas,
        place: Place,
        top: Float,
        lift: Float,
    ): Boolean {
        val print = place.print
        frame(place, top, lift)
        if (lift > 0) {
            ink.box(canvas, rect.left - 16 * lift, rect.top - 16 * lift, rect.right + 16 * lift, rect.bottom + 16 * lift, Colours.night)
            ink.box(canvas, rect.left - 9 * lift, rect.top - 9 * lift, rect.right + 9 * lift, rect.bottom + 9 * lift, Colours.paper)
        }
        val busy =
            print.album?.takeIf { lift > 0.9f && pictures.ready(Wish.Hero(it)) }?.let { stage.drawHero(canvas, it, rect) }
                ?: stage.drawItem(canvas, print.item, rect, sharp = false)
        if (print.item.kind == Kind.FILM && print.album == null) drawLength(canvas, print.item)
        val text = rect.bottom + 16 + 14 * lift
        val dim = if (lift > 0) 1f else 0.82f
        val used = ink.block(canvas, print.title, place.left, text, WIDE, 32f, Colours.paper.alpha(dim), 600, lines = 2)
        ink.line(canvas, print.line, place.left, text + used + 30, 27f, Colours.quiet, 450, room = WIDE)
        return busy
    }

    private fun drawLength(
        canvas: Canvas,
        film: Item,
    ) {
        val label = if (film.seconds > 0) Counts.clock(film.seconds) else "Film"
        ink.box(canvas, rect.left, rect.bottom - 52, rect.left + ink.measure(label, 28f, 600) + 74, rect.bottom, Colours.night.alpha(0.78f))
        Signs.play(canvas, rect.left + 28, rect.bottom - 26, 22f, Colours.film)
        ink.line(canvas, label, rect.left + 52, rect.bottom - 16, 28f, Colours.paper, 600)
    }

    private fun frame(
        place: Place,
        top: Float,
        lift: Float,
    ) {
        val grow = 0.045f * lift
        rect.set(place.left - WIDE * grow, top - TALL * grow, place.left + WIDE * (1 + grow), top + TALL * (1 + grow))
    }

    private fun drawMargin(
        canvas: Canvas,
        y: Float,
        dt: Float,
    ) {
        val s = current.section
        val section = sections[s]
        val rise = (tops[s] - y).coerceIn(150f, 300f)
        val base = rise + 86f
        if (section.year != null) {
            roller.turnTo(section.year)
            val used = roller.draw(canvas, ink, Stage.MARGIN, base, 118f, 82f, Colours.paper, dt)
            ink.box(canvas, Stage.MARGIN, base + 24, Stage.MARGIN + used, base + 30, Colours.film.alpha(yearGlow))
            drawArrows(canvas, Stage.MARGIN + used / 2, base - 132, base + 66)
        }
        val lines =
            if (section.year == null) {
                val end = base - 66 + ink.block(canvas, section.label, Stage.MARGIN, base - 66, 310f, 52f, Colours.paper, 650, 90f)
                ink.box(canvas, Stage.MARGIN, end + 12, Stage.MARGIN + 240, end + 18, Colours.film.alpha(yearGlow))
                drawArrows(canvas, Stage.MARGIN + 120, base - 100, end + 54)
                end + 46 + 78 * yearGlow
            } else {
                base + 90 + 34 * yearGlow
            }
        section.lines.forEachIndexed { i, line -> ink.line(canvas, line, Stage.MARGIN, lines + i * 40, 30f, Colours.quiet, 450) }
    }

    /** Shows that up and down now change the year. */
    private fun drawArrows(
        canvas: Canvas,
        x: Float,
        above: Float,
        below: Float,
    ) {
        if (yearGlow <= 0) return
        val far = 20 * (1 - yearGlow)
        if (current.section > 0) Signs.arrow(canvas, x, above + far, 26f, 0, Colours.film.alpha(yearGlow))
        if (current.section < sections.size - 1) Signs.arrow(canvas, x, below - far, 26f, 2, Colours.film.alpha(yearGlow))
    }

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        if (onYears) return yearKey(key)
        val place = current
        val next =
            when (key) {
                Key.LEFT -> if (place.column > 0) chosen - 1 else null
                Key.RIGHT -> places.getOrNull(chosen + 1)?.takeIf { it.row == place.row }?.let { chosen + 1 }
                Key.UP -> inRow(place.row - 1)
                Key.DOWN -> inRow(place.row + 1)
                Key.OK -> return open()
                Key.PLAY -> return play()
                Key.BACK -> return true.also { stage.back() }
                else -> null
            }
        if (next == null) {
            if (key == Key.LEFT && sections.size > 1) {
                onYears = true
                return true
            }
            return false
        }
        chosen = next
        if (key == Key.LEFT || key == Key.RIGHT) anchor = places[next].column
        current.print.album?.let { stage.notebook.lastAlbum = it.folder }
        return true
    }

    private fun inRow(row: Int) = places.indices.filter { places[it].row == row }.minByOrNull { abs(places[it].column - anchor) }

    private fun yearKey(key: Key): Boolean {
        when (key) {
            Key.UP, Key.DOWN -> {
                val section = current.section + if (key == Key.DOWN) 1 else -1
                if (section !in sections.indices) return false
                chosen = places.indexOfFirst { it.section == section }
                anchor = 0
                current.print.album?.let { stage.notebook.lastAlbum = it.folder }
            }

            Key.RIGHT, Key.OK -> {
                onYears = false
            }

            Key.LEFT -> {
                return false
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

    private fun open(): Boolean {
        val print = current.print
        frame(current, current.top - scroll.value, 1f)
        val from = RectF(rect)
        if (print.album != null) {
            stage.open(AlbumScene(stage, print.album), Flight(print.item, from, Stage.screen, print.album))
        } else {
            val films = sections.flatMap { it.prints }.filter { it.album == null }.map { it.item }
            stage.open(
                ViewerScene(stage, films, print.item) { turned -> chosen = places.indexOfFirst { it.print.item === films[turned] } },
                Flight(print.item, from, ViewerScene.fit(print.item)),
            )
        }
        return true
    }

    private fun play(): Boolean {
        val album = current.print.album ?: return open()
        if (album.items.none { it.visual }) return false
        stage.open(SlideshowScene(stage, Programmes.album(Folio.of(album))))
        return true
    }

    override fun spotOf(item: Item): RectF? {
        val index = places.indexOfFirst { it.print.item === item }.takeIf { it >= 0 } ?: return null
        if (index == chosen) scroll.snap(wantedScroll())
        frame(places[index], places[index].top - scroll.value, if (index == chosen) 1f else 0f)
        return rect
    }

    private companion object {
        const val LEFT = 440f
        const val COLUMNS = 3
        const val WIDE = 436f
        const val TALL = 291f
        const val GAP = 46f
        const val ROW = 476f
        const val LABEL = 92f
        const val TOP = 180f
    }
}
