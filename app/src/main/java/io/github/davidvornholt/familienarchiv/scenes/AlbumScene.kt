package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import android.graphics.RectF
import io.github.davidvornholt.familienarchiv.archive.Album
import io.github.davidvornholt.familienarchiv.archive.Counts
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import io.github.davidvornholt.familienarchiv.engine.ButtonRow
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Ease
import io.github.davidvornholt.familienarchiv.engine.Flight
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Signs
import io.github.davidvornholt.familienarchiv.engine.Spring
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.engine.Wish
import io.github.davidvornholt.familienarchiv.engine.alpha
import io.github.davidvornholt.familienarchiv.engine.approach
import io.github.davidvornholt.familienarchiv.engine.phase

/** One album: a title page that fills the screen, and below it every picture. */
class AlbumScene(
    stage: Stage,
    private var folio: Folio,
    /** Puts the page together again after the family may have changed what is on it. Null when nothing is left. */
    private val renew: () -> Folio? = { folio },
) : Scene(stage) {
    constructor(stage: Stage, album: Album) : this(stage, Folio.of(album))

    private val items get() = folio.items
    private val cover = folio.album
    private val onlyFilms get() = items.all { it.kind == Kind.FILM }

    /** An album with one picture is only its title page. */
    private val single = cover != null && items.size == 1
    private val head = if (cover != null) 1080f + 60f else 330f
    private var arranged = stage.turns
    private var mosaic = arrange()
        get() {
            if (arranged != stage.turns) {
                arranged = stage.turns
                field = arrange()
            }
            return field
        }
    private val height get() = head + mosaic.height + 110

    private fun resumeAt() =
        cover?.let { stage.notebook.lastItem(it) }?.let { path -> items.indexOfFirst { it.path == path } }?.takeIf {
            it > 3 &&
                it < items.size - 1
        }

    /** Set when nothing is left to show here. */
    private var empty = false

    private class Choice(
        val label: String,
        val run: () -> Unit,
    )

    private var choices = offer()

    private fun offer(): List<Choice> =
        listOfNotNull(
            Choice(if (onlyFilms) "Alle Filme abspielen" else "Diashow ansehen") { play(null) }.takeIf { items.count { it.visual } > 1 },
            resumeAt()?.let { at -> Choice("Weiter bei Bild ${at + 1}") { view(at) } },
            Choice(
                if (items.size ==
                    1
                ) {
                    "Ansehen"
                } else if (onlyFilms) {
                    "Einen aussuchen"
                } else {
                    "Einzeln ansehen"
                },
            ) { if (onlyFilms && !single) choose(0) else view(0) }.takeIf {
                cover !=
                    null
            },
            cover?.place?.takeIf { stage.archive.destinations.size > 1 }?.let {
                Choice(
                    "Auf der Weltkarte",
                ) { stage.open(MapScene(stage, it)) }
            },
        )

    private val buttons = ButtonRow(choices.map { it.label })

    /** -1 while the buttons have the focus. */
    private var chosen = if (cover == null) 0 else -1
    private var anchor = 0f
    private val scroll = Spring(0f, 11f)
    private var lift = FloatArray(items.size)
    private val rect = RectF()

    override val spoken: String
        get() {
            val item = items.getOrNull(chosen) ?: return "${folio.title}. ${choices.getOrNull(buttons.chosen)?.label.orEmpty()}"
            return "${chosen + 1} von ${items.size}. ${item.caption}"
        }

    private fun arrange() =
        Mosaic.arrange(
            items.map { if (it.visual || it.kind == Kind.DOCUMENT) it.aspect else 1.5f },
            { i ->
                val title = folio.chapterOf(items[i])
                if (title.isNotEmpty() && (i == 0 || folio.chapterOf(items[i - 1]) != title)) title to folio.subtitleOf(items[i]) else null
            },
            Stage.MARGIN,
            1920 - 2 * Stage.MARGIN,
            ROW,
            GAP,
        )

    override fun shown() {
        cover?.let { stage.notebook.lastAlbum = it.folder }
        if (empty) stage.post { if (stage.top === this) stage.back() }
    }

    override fun uncovered() {
        val before = items
        val new = renew()
        empty = new == null
        if (new != null && new.items != before) {
            folio = new
            // The chosen picture, or the next one that is left.
            if (chosen >= 0) {
                chosen = before.drop(chosen).map(new.items::indexOf).firstOrNull { it >= 0 } ?: new.items.lastIndex
            }
            lift = FloatArray(items.size)
            mosaic = arrange()
            if (chosen >= 0) anchor = mosaic.spots[chosen].middle
        }
        val label = choices.getOrNull(buttons.chosen)?.label
        choices = offer()
        buttons.labels = choices.map { it.label }
        // A choice whose words changed keeps its place.
        buttons.chosen = buttons.labels.indexOf(label).takeIf { it >= 0 } ?: buttons.chosen.coerceIn(0, choices.lastIndex.coerceAtLeast(0))
        // One favourite alone has no slideshow, and without that button the picture is all there is to select.
        if (chosen < 0 && choices.isEmpty()) choose(0)
        scroll.snap(wantedScroll())
    }

    private fun wantedScroll(): Float {
        if (chosen < 0) return 0f
        val spot = mosaic.spots[chosen]
        val chapter = mosaic.chapters.lastOrNull { it.first <= chosen }
        // The first row of a day shows its heading as well.
        val top = if (chapter != null && spot.top - chapter.top < Mosaic.CHAPTER + 2) chapter.top - 110 else spot.top - 330
        return (head + top).coerceIn(if (cover != null) 0f else 0f, (height - 1080f).coerceAtLeast(0f))
    }

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        scroll.target = wantedScroll()
        val y = scroll.step(dt)
        var busy = scroll.moving || age < 1.4f
        if (y < 1080 && cover != null) {
            drawCover(canvas, cover, y, dt)
            busy = true
        }
        if (cover == null) {
            ink.line(canvas, folio.title, Stage.MARGIN, 172 - y, 88f, Colours.paper, 650, 92f)
            ink.line(canvas, folio.line, Stage.MARGIN, 232 - y, 34f, Colours.quiet, 450)
            if (choices.isNotEmpty()) {
                buttons.draw(
                    canvas,
                    ink,
                    1824f - ink.measure(choices[0].label, 34f, 600) - 58,
                    110 - y,
                    dt,
                    active =
                        chosen < 0,
                )
            }
        }
        busy = drawPictures(canvas, y, dt) || busy
        if (y > head - 300 || (cover == null && y > 200)) drawStatus(canvas, y)
        return busy || buttons.moving || !pictures.idle
    }

    private fun drawCover(
        canvas: Canvas,
        album: Album,
        y: Float,
        dt: Float,
    ) {
        val leave = phase(y, 0f, 900f)
        rect.set(0f, -y * 0.55f, 1920f, 1080 - y * 0.55f)
        canvas.save()
        canvas.clipRect(0f, 0f, 1920f, (1080 - y + 60).coerceAtLeast(0f))
        stage.drawHero(canvas, album, rect)
        val text = Ease.inOut(phase(age, 0f, 0.5f))
        ink.shadeUp(canvas, 760f, 0.94f * text)
        ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.night.alpha(Ease.inOut(leave)))
        // The picture's lower edge melts into the page while it leaves.
        canvas.translate(0f, 60 - y)
        ink.shadeUp(canvas, 420f, phase(y, 0f, 160f))
        canvas.restore()
        val shift = 26 * (1 - text)
        val alpha = text * (1 - phase(y, 0f, 420f))
        if (alpha <= 0) return
        val size = if (folio.title.length > 34) 76f else 112f
        val high = ink.block(null, folio.title, 0f, 0f, 1500f, size, Colours.paper, 650, 92f, 2, 0.98f)
        ink.block(canvas, folio.title, Stage.MARGIN, 772 - high - y + shift, 1500f, size, Colours.paper.alpha(alpha), 650, 92f, 2, 0.98f)
        ink.line(canvas, folio.line, Stage.MARGIN, 830 - y + shift, 36f, Colours.paper.alpha(alpha), 450, room = 1700f)
        buttons.draw(canvas, ink, Stage.MARGIN, 876 - y + shift, dt, active = chosen < 0, alpha = alpha)
        if (items.size > 1) {
            val nod = kotlin.math.sin(age * 2.4f) * 4
            Signs.arrow(canvas, Stage.MARGIN + 13, 1014 + nod - y, 22f, 2, Colours.film.alpha(alpha))
            ink.line(
                canvas,
                if (onlyFilms) {
                    "Alle Filme"
                } else if (items.all { it.kind == Kind.DOCUMENT }) {
                    "Alle Dokumente"
                } else {
                    "Alle Bilder"
                },
                Stage.MARGIN + 44,
                1025 - y,
                30f,
                Colours.paper.alpha(alpha * 0.9f),
                500,
            )
        }
    }

    private fun drawPictures(
        canvas: Canvas,
        y: Float,
        dt: Float,
    ): Boolean {
        val top = head - y
        for (chapter in mosaic.chapters) {
            val at = top + chapter.top
            if (at < -160 || at > 1090) continue
            ink.line(canvas, chapter.title, Stage.MARGIN, at + 56, 42f, Colours.paper, 600, room = 1700f)
            ink.line(canvas, chapter.subtitle, Stage.MARGIN, at + 98, 30f, Colours.quiet, 450, room = 1700f)
        }
        var busy = false
        val from = mosaic.rows.indexOfFirst { mosaic.spots[it.first].bottom + top > -80 }
        if (from < 0) return false
        for (pass in 0..1) {
            for (row in from until mosaic.rows.size) {
                if (mosaic.spots[mosaic.rows[row].first].top + top > 1140) {
                    if (pass == 0) mosaic.rows[row].forEach { pictures.prepare(Wish.Thumb(items[it])) }
                    break
                }
                for (i in mosaic.rows[row]) {
                    if ((pass == 1) != (i == chosen)) continue
                    val target = if (i == chosen) 1f else 0f
                    lift[i] = approach(lift[i], target, 14f, dt)
                    busy = drawPicture(canvas, i, top) || lift[i] != target || busy
                }
            }
        }
        return busy
    }

    private fun drawPicture(
        canvas: Canvas,
        i: Int,
        top: Float,
    ): Boolean {
        val item = items[i]
        val lift = lift[i]
        place(i, top, lift)
        if (lift > 0) {
            ink.box(canvas, rect.left - 16 * lift, rect.top - 16 * lift, rect.right + 16 * lift, rect.bottom + 16 * lift, Colours.night)
            ink.box(canvas, rect.left - 9 * lift, rect.top - 9 * lift, rect.right + 9 * lift, rect.bottom + 9 * lift, Colours.paper)
        }
        if (item.kind == Kind.SOUND) {
            ink.box(canvas, rect, 0xFF24262A.toInt())
            SoundPrint.draw(canvas, ink, item, RectF(rect.left + 30, rect.top + 40, rect.right - 30, rect.bottom - 100), 0f)
            ink.line(canvas, item.title, rect.left + 30, rect.bottom - 34, 28f, Colours.paper, 550, room = rect.width() - 60)
            return false
        }
        val busy = stage.drawItem(canvas, item, rect, sharp = false)
        val label =
            when (item.kind) {
                Kind.FILM -> if (item.seconds > 0) Counts.clock(item.seconds) else "Film"
                Kind.DOCUMENT -> Counts.plural(item.pages, "Seite", "Seiten")
                else -> null
            }
        if (label != null) {
            val film = item.kind == Kind.FILM
            val wide = ink.measure(label, 28f, 600) + if (film) 74 else 36
            ink.box(canvas, rect.left, rect.bottom - 52, rect.left + wide, rect.bottom, Colours.night.alpha(0.78f))
            if (film) Signs.play(canvas, rect.left + 28, rect.bottom - 26, 22f, Colours.film)
            ink.line(canvas, label, rect.left + if (film) 52 else 18, rect.bottom - 16, 28f, Colours.paper, 600)
        }
        if (stage.notebook.isFavourite(item)) Signs.heart(canvas, rect.right - 32, rect.top + 34, 32f, Colours.paper)
        return busy
    }

    private fun place(
        i: Int,
        top: Float,
        lift: Float,
    ) {
        mosaic.spot(i, rect)
        rect.offset(0f, top)
        rect.inset(-rect.width() * 0.035f * lift, -rect.height() * 0.035f * lift)
        // A print at the edge of the screen grows inwards.
        val out = maxOf(0f, 44 - rect.left) - maxOf(0f, rect.right - 1876)
        if (lift > 0) rect.offset(out * lift, 0f)
    }

    /** Where you are, once the title page is out of sight. */
    private fun drawStatus(
        canvas: Canvas,
        y: Float,
    ) {
        if (chosen < 0) return
        val alpha = if (cover != null) phase(y, head - 300, head - 120) else phase(y, 200f, 330f)
        ink.shadeDown(canvas, 170f, 0.95f * alpha)
        ink.line(canvas, folio.title, Stage.MARGIN, 72f, 32f, Colours.paper.alpha(alpha), 600, room = 1100f)
        ink.line(canvas, "${chosen + 1} von ${Counts.number(items.size)}", 1824f, 72f, 32f, Colours.quiet.alpha(alpha), 500, align = 1f)
        ink.box(canvas, 0f, 0f, 1920f * (chosen + 1) / items.size, 6f, Colours.film.alpha(alpha))
    }

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        when (key) {
            Key.BACK -> if (chosen >= 0 && cover != null) chosen = -1 else stage.back(cover?.hero)
            Key.PLAY -> return play(items.getOrNull(chosen))
            else -> return if (chosen < 0) buttonKey(key) else pictureKey(key)
        }
        return true
    }

    private fun buttonKey(key: Key): Boolean {
        when (key) {
            Key.LEFT, Key.RIGHT -> return buttons.move(key)
            Key.OK -> choices[buttons.chosen].run()
            Key.DOWN -> if (single) return false else choose(0)
            else -> return false
        }
        return true
    }

    private fun pictureKey(key: Key): Boolean {
        val spot = mosaic.spots[chosen]
        when (key) {
            Key.LEFT -> {
                if (chosen > 0) choose(chosen - 1) else return false
            }

            Key.RIGHT -> {
                if (chosen < items.size - 1) choose(chosen + 1) else return false
            }

            Key.UP -> {
                val next = mosaic.neighbour(chosen, -1, anchor)
                if (next != null) {
                    chosen = next
                } else if (choices.isNotEmpty() && spot.row == 0) {
                    chosen = -1
                } else {
                    return false
                }
            }

            Key.DOWN -> {
                chosen = mosaic.neighbour(chosen, 1, anchor) ?: return false
            }

            Key.OK -> {
                view(chosen)
            }

            else -> {
                return false
            }
        }
        return true
    }

    private fun choose(index: Int) {
        chosen = index
        anchor = mosaic.spots[index].middle
    }

    private fun view(index: Int) {
        val from = if (chosen == index) spotOf(items[index])?.let(::RectF) else null
        // Back leads to where the viewer came from: the picture's place below, or the title page and its buttons.
        val viewer = ViewerScene(stage, items, items[index]) { if (chosen >= 0) choose(it) }
        stage.open(viewer, from?.let { Flight(items[index], it, ViewerScene.fit(items[index])) }.takeIf { items[index].kind != Kind.SOUND })
    }

    private fun play(from: Item?): Boolean {
        if (from?.visual == false || items.none { it.visual }) return false
        // A slideshow would leave out a long film.
        if (from?.kind == Kind.FILM && !onlyFilms) return true.also { stage.open(FilmScene(stage, from)) }
        stage.open(SlideshowScene(stage, Programmes.album(folio, from), titled = cover == null))
        return true
    }

    override fun spotOf(item: Item): RectF? {
        if (cover != null && chosen < 0) return Stage.screen.takeIf { item === cover.hero }
        val index = items.indexOf(item).takeIf { it >= 0 && item.kind != Kind.SOUND } ?: return null
        scroll.snap(wantedScroll())
        place(index, head - scroll.value, 1f)
        return rect
    }

    private companion object {
        const val ROW = 306f
        const val GAP = 14f
    }
}
