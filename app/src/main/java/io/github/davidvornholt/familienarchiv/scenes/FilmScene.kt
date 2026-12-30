package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import android.graphics.RectF
import io.github.davidvornholt.familienarchiv.archive.Counts
import io.github.davidvornholt.familienarchiv.archive.Dates
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Signs
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.engine.Wish
import io.github.davidvornholt.familienarchiv.engine.alpha
import io.github.davidvornholt.familienarchiv.engine.approach
import io.github.davidvornholt.familienarchiv.engine.phase
import kotlin.math.abs

/** Plays one film. Left and right run along a strip of its pictures. */
class FilmScene(
    stage: Stage,
    private val item: Item,
    private val fromStart: Boolean = false,
) : Scene(stage) {
    private val cinema = stage.cinema!!
    private var still = 1f
    private var words = 1f
    private var sinceKey = 0f
    private var target: Double? = null
    private var stripGlow = 0f
    private val rect = RectF()
    private var started = false
    private var missing = false

    override val quiet get() = true

    override val transparent get() = cinema.rolling

    override val spoken get() = "${item.caption.ifEmpty { item.album.title }} ${if (cinema.playing) "läuft" else "angehalten"}"

    override fun shown() {
        stage.keepScreenOn = true
        missing = !stage.archive.file(item).exists()
        cinema.play(stage.archive.file(item), if (fromStart) 0.0 else stage.notebook.filmPosition(item).toDouble())
        started = true
    }

    override fun hidden() {
        remember()
        cinema.stop()
        stage.keepScreenOn = false
    }

    override fun left() = remember()

    private fun remember() {
        // Nobody knows the length of a film that was added later and never began.
        val known = cinema.duration.takeIf { it > 0 } ?: item.seconds
        if (started && known > 0) stage.notebook.rememberFilm(item, if (cinema.ended) 0.0 else cinema.position, known)
    }

    private val length get() = cinema.duration.takeIf { it > 0 } ?: item.seconds.coerceAtLeast(1.0)

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        sinceKey += dt
        still = approach(still, if (cinema.rolling) 0f else 1f, 9f, dt)
        if (still > 0) {
            ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.night.alpha(still))
            stage.drawItem(canvas, item, ViewerScene.fit(item), still)
        }
        target?.let {
            if (sinceKey > 0.55f) {
                cinema.seek(it)
                target = null
            }
        }
        if (cinema.failed) {
            ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.night.alpha(0.8f))
            val reason = if (missing) "Dieser Film fehlt auf dem Stick." else "Dieser Film lässt sich auf dem Fernseher nicht abspielen."
            ink.line(canvas, reason, 960f, 540f, 44f, Colours.paper, 600, align = 0.5f)
            return false
        }
        if (cinema.ended && target == null && !stage.changing) stage.back(item)
        words = approach(words, if (sinceKey < 3.2f || !cinema.playing) 1f else 0f, 8f, dt)
        stripGlow = approach(stripGlow, if (target != null) 1f else 0f, 14f, dt)
        if (words > 0) drawWords(canvas)
        return true
    }

    private fun drawWords(canvas: Canvas) {
        val at = target ?: cinema.position
        ink.shadeUp(canvas, 400f + 160 * stripGlow, 0.92f * words)
        val part = (at / length).toFloat().coerceIn(0f, 1f)
        val x = Stage.MARGIN + 1728 * part
        ink.box(canvas, Stage.MARGIN, 956f, 1824f, 964f, Colours.paper.alpha(0.32f * words))
        ink.box(canvas, Stage.MARGIN, 956f, x, 964f, Colours.film.alpha(words))
        ink.box(canvas, x - 5, 942f, x + 5, 978f, Colours.film.alpha(words))
        ink.line(canvas, Counts.clock(at), Stage.MARGIN, 1026f, 34f, Colours.paper.alpha(words), 600)
        ink.line(canvas, Counts.clock(length), 1824f, 1026f, 34f, Colours.quiet.alpha(words), 500, align = 1f)
        val calm = words * (1 - stripGlow)
        ink.line(canvas, item.caption.ifEmpty { item.album.title }, Stage.MARGIN, 862f, 48f, Colours.paper.alpha(calm), 600, room = 1500f)
        ink.line(
            canvas,
            listOf(item.album.title, Dates.long(item.date))
                .filter {
                    it.isNotEmpty() && it != item.caption
                }.joinToString(" · "),
            Stage.MARGIN,
            912f,
            34f,
            Colours.paper.alpha(calm * 0.85f),
            450,
        )
        if (!cinema.playing && cinema.rolling) Signs.pause(canvas, ink, 1792f, 90f, 52f, Colours.paper.alpha(words))
        if (stripGlow > 0) drawStrip(canvas, at, part)
    }

    /** The film's own pictures around the chosen moment, the middle one large. */
    private fun drawStrip(
        canvas: Canvas,
        at: Double,
        part: Float,
    ) {
        val strip = item.strip ?: return
        val middle = strip.indexAt(at)
        val high = 190f
        val wide = high * item.aspect.coerceIn(0.5f, 2f)
        val centre = (Stage.MARGIN + 1728 * part).coerceIn(Stage.MARGIN + wide * 0.65f, 1824 - wide * 0.65f)
        for (offset in listOf(-4, 4, -3, 3, -2, 2, -1, 1, 0)) {
            val index = middle + offset
            if (index !in strip.frames.indices) continue
            val grow = if (offset == 0) 1.3f else 1f
            val x =
                centre + offset * (wide + 10) +
                    when {
                        offset > 0 -> wide * 0.15f
                        offset < 0 -> -wide * 0.15f
                        else -> 0f
                    }
            rect.set(x - wide * grow / 2, 916 - high * grow, x + wide * grow / 2, 916f)
            if (rect.right < 0 || rect.left > 1920) continue
            val alpha = stripGlow * if (offset == 0) 1f else 1 - abs(offset) * 0.17f
            if (offset == 0) ink.box(canvas, rect.left - 7, rect.top - 7, rect.right + 7, rect.bottom + 7, Colours.paper.alpha(alpha))
            val frame = pictures[Wish.Frame(item, index)]
            if (frame !=
                null
            ) {
                ink.cover(canvas, frame.bitmap, rect, alpha = alpha)
            } else {
                ink.box(canvas, rect, 0xFF24262A.toInt().alpha(alpha))
            }
        }
    }

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        val quiet = words < 0.3f
        sinceKey = 0f
        when (key) {
            Key.BACK -> stage.back(item)
            Key.OK, Key.PLAY -> if (cinema.playing) cinema.pause() else cinema.resume()
            Key.LEFT, Key.REWIND -> run(-1, repeat)
            Key.RIGHT, Key.FORWARD -> run(1, repeat)
            Key.UP, Key.DOWN -> if (!quiet) sinceKey = 9f
        }
        return true
    }

    private fun run(
        direction: Int,
        repeat: Int,
    ) {
        // Ten seconds at a time, less in a short film, and in longer strides the longer the key is held.
        val stride = (length / 12).coerceIn(1.0, 10.0) * phase(repeat.toFloat(), 6f, 30f).let { 1 + it * (length / 400).coerceIn(0.0, 8.0) }
        target = ((target ?: cinema.position) + direction * stride).coerceIn(0.0, (length - 1).coerceAtLeast(0.0))
    }

    override fun spotOf(item: Item) = ViewerScene.fit(item)
}
