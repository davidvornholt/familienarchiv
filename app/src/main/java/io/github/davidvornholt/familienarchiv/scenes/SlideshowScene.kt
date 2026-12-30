package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import android.graphics.RectF
import androidx.core.graphics.withTranslation
import io.github.davidvornholt.familienarchiv.archive.Dates
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import io.github.davidvornholt.familienarchiv.engine.ButtonRow
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Ease
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Roller
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Signs
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.engine.Tone
import io.github.davidvornholt.familienarchiv.engine.Wish
import io.github.davidvornholt.familienarchiv.engine.alpha
import io.github.davidvornholt.familienarchiv.engine.approach
import io.github.davidvornholt.familienarchiv.engine.lerp
import io.github.davidvornholt.familienarchiv.engine.phase

/** Splits a programme into what is on the screen at one time. */
object Slides {
    private const val LONGEST_FILM = 180.0

    fun plan(programme: Programme): List<List<Item>> {
        val onlyFilms = programme.items.all { it.kind == Kind.FILM }
        val items =
            programme.items.filter {
                it.kind == Kind.PHOTO || (programme.withFilms && it.kind == Kind.FILM && (onlyFilms || it.seconds in 0.1..LONGEST_FILM))
            }
        val slides = ArrayList<List<Item>>()
        var i = 0
        while (i < items.size) {
            val one = items[i]
            val two = items.getOrNull(i + 1)
            // Two upright pictures of the same day share the wide screen.
            val pair = two != null && upright(one) && upright(two) && one.album === two.album && one.date == two.date
            slides += if (pair) listOf(one, two) else listOf(one)
            i += if (pair) 2 else 1
        }
        return slides
    }

    /**
     * The first slide from [from] on, going by [step], of which something can be shown.
     * Null when none is left. With [around] the last slide is followed by the first.
     */
    fun next(
        from: Int,
        step: Int,
        size: Int,
        around: Boolean = false,
        usable: (Int) -> Boolean,
    ): Int? {
        var at = from
        repeat(size) {
            if (around) {
                at = at.mod(size)
            } else if (at !in 0 until size) {
                return null
            }
            if (usable(at)) return at
            at += step
        }
        return null
    }

    private fun upright(item: Item) =
        item.kind == Kind.PHOTO && item.slide == 0 && item.portrait && item.aspect > 0.55f && item.height >= 700
}

/** Pictures and short films that play by themselves. */
class SlideshowScene(
    stage: Stage,
    private val programme: Programme,
    private val titled: Boolean = true,
    /** As a screensaver it never ends and keeps its words moving. */
    private val asScreensaver: Boolean = false,
) : Scene(stage) {
    private class Showing(
        val slide: List<Item>,
        val number: Int,
    ) {
        var age = 0f

        /** Whether the film runs, which waits until its still has faded in, so that nobody misses its beginning. */
        var started = false
        val first get() = slide[0]
        val film get() = first.kind == Kind.FILM
    }

    private val slides = Slides.plan(programme)
    private var now: Showing? = null
    private var before: Showing? = null
    private var change = 1f
    private var changeSeconds = 1.2f
    private var waited = 0f
    private var paused = false
    private var barGlow = 0f
    private val buttons = ButtonRow(emptyList())
    private var caption = "" to ""
    private var captionAge = 99f
    private var heartAge = 9f

    /** Where the film stopped when another scene covered this one. */
    private var filmAt = 0.0
    private val firstYear =
        slides
            .firstOrNull()
            ?.first()
            ?.album
            ?.year
    private val roller = Roller(firstYear ?: 0)
    private val rect = RectF()
    private val half = RectF()

    override val transparent get() = now?.film == true && stage.cinema?.rolling == true && change >= 1f

    override val quiet get() = now?.film == true && !paused

    override val spoken get() = if (paused) buttons.labels[buttons.chosen] else "${programme.title}. ${caption.first}"

    override fun shown() {
        stage.keepScreenOn = true
        if (slides.isEmpty()) stage.post { if (stage.top === this) stage.back() }
        now?.takeIf { it.started }?.let { stage.cinema?.play(stage.archive.file(it.first), filmAt) }
    }

    override fun hidden() {
        stage.keepScreenOn = false
        if (now?.film == true) filmAt = stage.cinema?.position ?: 0.0
        stage.cinema?.stop()
    }

    override fun left() {
        now?.takeIf { it.film && !paused }?.let(::pause)
    }

    private val tempo get() = TEMPI[stage.notebook.tempo.coerceIn(TEMPI.indices)]

    private fun secondsFor(showing: Showing) =
        when {
            showing.film -> Float.MAX_VALUE
            showing.first.aspect > WIDE -> 12f
            showing.first.aspect in 1.2f..1.6f -> 8f
            else -> 7f
        } * tempo.second

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        val showing = now
        captionAge += dt
        heartAge += dt
        if (showing == null) {
            drawTitle(canvas)
            prepare(0)
            if (age > (if (titled) TITLE else 0.1f)) advance(0, dt)
        } else {
            if (!paused) {
                showing.age += dt
                before?.let { it.age += dt }
            }
            change = minOf(1f, change + dt / changeSeconds)
            if (showing.film && !showing.started && !paused && change >= 1f && stage.top === this) {
                showing.started = true
                stage.cinema?.play(stage.archive.file(showing.first))
            }
            drawSlides(canvas, showing)
            if (change >= 1f) before = null
            drawWords(canvas, dt)
            val over =
                if (showing.film) {
                    showing.started && stage.cinema?.run { ended || failed } ?: true
                } else {
                    showing.age >
                        secondsFor(showing)
                }
            if (!paused && change >= 1f && over) advance(showing.number + 1, dt)
            prepare(showing.number + 1)
            prepare(showing.number + 2)
        }
        barGlow = approach(barGlow, if (paused) 1f else 0f, 13f, dt)
        if (barGlow > 0) drawBar(canvas, dt)
        return true
    }

    private fun prepare(number: Int) =
        slides.getOrNull(number)?.forEach {
            pictures.prepare(
                if (it.kind ==
                    Kind.PHOTO
                ) {
                    Wish.Full(it)
                } else {
                    Wish.Thumb(it)
                },
            )
        }

    /** What can be shown of a slide, which leaves out damaged and missing photos. */
    private fun usable(number: Int) = slides[number].filterNot { it.kind == Kind.PHOTO && pictures.hasFailed(Wish.Full(it)) }

    /** Moves on once the next picture is there. Returns false when there is none in that direction. */
    private fun advance(
        from: Int,
        dt: Float,
        quick: Boolean = false,
        step: Int = 1,
    ): Boolean {
        // While another scene fades in, this one still draws, but it must not start anything.
        if (stage.top !== this) return true
        val number = Slides.next(from, step, slides.size, around = asScreensaver) { usable(it).isNotEmpty() }
        if (number == null) {
            if (step < 0) return false
            if (asScreensaver) {
                stage.leave()
            } else if (!stage.changing) {
                stage.back()
            }
            return true
        }
        waited += dt
        val slide = usable(number)
        val ready = slide.all { it.kind != Kind.PHOTO || pictures.ready(Wish.Full(it)) }
        if (!ready) prepare(number)
        if (ready || quick || waited > 5f) show(slide, number, if (quick) 0.35f else 1.2f)
        return true
    }

    private fun show(
        slide: List<Item>,
        number: Int,
        seconds: Float,
    ) {
        waited = 0f
        if (now?.film == true) stage.cinema?.stop()
        before = now
        now = Showing(slide, number)
        change = 0f
        changeSeconds = if (projector()) 0.75f else seconds
        if (projector() && stage.top === this) stage.sounds?.play(Tone.SLIDE)
        slide[0].album.year?.let(roller::turnTo)
        val words = programme.captionOf(slide[0])
        if (words != caption || before?.let(::beside) != beside(now!!)) {
            caption = words
            captionAge = 0f
        }
    }

    /** Scanned slides change the way they did in the living room. */
    private fun projector() = before?.first?.slide ?: 0 > 0 && (now?.first?.slide ?: 0) > 0

    private fun drawTitle(canvas: Canvas) {
        if (!titled) return
        val alpha = Ease.inOut(phase(age, 0.1f, 0.7f)) * (1 - phase(age, TITLE - 0.35f, TITLE))
        val size = if (programme.title.length > 30) 84f else 128f
        val high = ink.block(null, programme.title, 0f, 0f, 1600f, size, Colours.paper, 650, 92f, 3, 1f)
        ink.block(canvas, programme.title, Stage.MARGIN, 560 - high, 1600f, size, Colours.paper.alpha(alpha), 650, 92f, 3, 1f)
        ink.line(canvas, programme.line, Stage.MARGIN, 640f, 40f, Colours.quiet.alpha(alpha), 450, room = 1700f)
        ink.box(canvas, Stage.MARGIN, 700f, Stage.MARGIN + 240 * Ease.inOut(phase(age, 0.3f, TITLE)), 706f, Colours.film.alpha(alpha))
    }

    private fun drawSlides(
        canvas: Canvas,
        showing: Showing,
    ) {
        val old = before
        if (change < 1f && old != null && projector()) {
            val away = Ease.inOut(phase(change, 0f, 0.36f))
            val fall = phase(change, 0.44f, 1f)
            if (away < 1) canvas.withTranslation(y = -1080 * away) { drawSlide(this, old, 1f) }
            if (fall > 0) {
                canvas.withTranslation(y = -1080 * (1 - Ease.out(fall * 1.5f)) + 9 * kotlin.math.sin(fall * 9f) * (1 - fall)) {
                    drawSlide(this, showing, 1f)
                }
                ink.box(canvas, 0f, 0f, 1920f, 1080f, 0xFFFFE9C4.toInt().alpha(0.16f * (1 - fall)))
            }
            return
        }
        val t = Ease.inOut(change)
        if (old != null && t < 1) drawSlide(canvas, old, 1f)
        if (old == null && t < 1 && !showing.film) canvas.drawColor(Colours.night)
        drawSlide(canvas, showing, t)
    }

    private fun drawSlide(
        canvas: Canvas,
        showing: Showing,
        alpha: Float,
    ) {
        if (showing.film) {
            // The still gives way to the film below as soon as that runs.
            val running = showing === now && stage.cinema?.rolling == true
            if (running) return
            ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.night.alpha(alpha))
            stage.drawItem(canvas, showing.first, ViewerScene.fit(showing.first), alpha)
            return
        }
        val time = showing.age / secondsFor(showing).coerceAtLeast(1f)
        val inwards = showing.number % 2 == 0
        if (showing.slide.size == 2) {
            ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.night.alpha(alpha))
            showing.slide.forEachIndexed { i, item ->
                half.set(if (i == 0) 0f else 964f, 0f, if (i == 0) 956f else 1920f, 1080f)
                stage.drawItem(canvas, item, half, alpha, zoom = glide(1f, 1.05f, if (inwards == (i == 0)) time else 1 - time))
            }
            return
        }
        val item = showing.first
        val picture = if (pictures.ready(Wish.Full(item))) pictures[Wish.Full(item)]?.bitmap else null
        val shape = picture?.let { it.width.toFloat() / it.height } ?: item.aspect
        val large = item.width == 0 || item.width >= 900
        if (item.slide == 0 && shape > 1.2f && large) {
            rect.set(0f, 0f, 1920f, 1080f)
            val seenHigh = (shape / SCREEN).coerceAtMost(1f)
            val seenWide = (SCREEN / shape).coerceAtMost(1f)
            val x = if (seenWide < 0.95f) travel(seenWide, item.focusX, time, inwards) else item.focusX
            val y = if (seenHigh < 0.98f) travel(seenHigh, item.focusY, time, true) else item.focusY
            val zoom =
                if (shape > WIDE) {
                    1f
                } else if (inwards) {
                    glide(1f, 1.06f, time)
                } else {
                    glide(1.06f, 1f, time)
                }
            stage.drawItem(canvas, item, rect, alpha, focusX = x, focusY = y, zoom = zoom)
        } else {
            ink.box(canvas, 0f, 0f, 1920f, 1080f, (if (item.slide > 0) Colours.night else item.ambient).alpha(alpha))
            rect.set(ViewerScene.fit(item, shape))
            if (beside(showing)) rect.offset(BESIDE - rect.centerX(), 0f)
            val grow = if (item.slide > 0) 0f else glide(0f, 0.015f, time)
            rect.inset(rect.width() * (0.02f - grow), rect.height() * (0.02f - grow))
            stage.drawItem(canvas, item, rect, alpha)
        }
    }

    private fun glide(
        from: Float,
        to: Float,
        time: Float,
    ) = lerp(from, to, time.coerceIn(0f, 1.15f))

    /** Slides the view across a picture that is larger than the screen, and comes to rest where the people are. */
    private fun travel(
        seen: Float,
        focus: Float,
        time: Float,
        toFocus: Boolean,
    ): Float {
        val end = focus.coerceIn(seen / 2, 1 - seen / 2)
        val start = if (end < 0.5f) 1 - seen / 2 else seen / 2
        val t = Ease.inOut(phase(time, 0.05f, 0.92f))
        return if (toFocus) lerp(start, end, t) else lerp(end, start, t)
    }

    /** In a journey through time an upright picture leaves the left side to the year. */
    private fun beside(showing: Showing) = programme.rollsYears && showing.slide.size == 1 && showing.first.aspect < 0.9f

    private fun drawWords(
        canvas: Canvas,
        dt: Float,
    ) {
        val showing = now ?: return
        if (programme.rollsYears) {
            // The words make room for the buttons.
            val lift = -140 * Ease.inOut(barGlow)
            ink.shadeUp(canvas, 420f - lift, if (beside(showing)) 0f else 0.85f)
            val wide = roller.draw(canvas, ink, Stage.MARGIN, 1000f + lift, 170f, 100f, Colours.paper, dt)
            val left = Stage.MARGIN + wide + 48
            val alpha = Ease.inOut(phase(captionAge, 0.2f, 0.9f))
            // The large number already says the year.
            val year =
                showing.first.album.year
                    ?.toString()
            val what = caption.first.removeSuffix(" $year")
            val exactly = if (caption.second == year) "" else caption.second
            if (beside(showing)) {
                val room = BESIDE - 380 - Stage.MARGIN
                val high = ink.block(null, what, 0f, 0f, room, 54f, Colours.paper, 600, lines = 4)
                ink.block(canvas, what, Stage.MARGIN, 750 + lift - high, room, 54f, Colours.paper.alpha(alpha), 600, lines = 4)
                ink.line(canvas, exactly, Stage.MARGIN, 806f + lift, 34f, Colours.paper.alpha(alpha * 0.85f), 450, room = room)
                return
            }
            ink.line(
                canvas,
                what,
                left,
                (if (exactly.isEmpty()) 975f else 946f) + lift,
                46f,
                Colours.paper.alpha(alpha),
                600,
                room =
                    1824 - left,
            )
            ink.line(canvas, exactly, left, 998f + lift, 34f, Colours.paper.alpha(alpha * 0.85f), 450, room = 1824 - left)
            return
        }
        if (caption.first.isEmpty() && caption.second.isEmpty()) return
        val alpha =
            if (asScreensaver) {
                phase(captionAge, 0.8f, 1.8f) * 0.8f
            } else {
                Ease.inOut(phase(captionAge, 0.4f, 1.2f)) *
                    (1 - phase(captionAge, 6f, 7f))
            }
        val shown = maxOf(alpha, if (asScreensaver) 0f else barGlow)
        if (shown <= 0) return
        ink.shadeUp(canvas, 320f + 160 * barGlow, 0.85f * shown)
        // On an OLED screen nothing may stand in the same place for hours.
        val shift = if (asScreensaver) (showing.number / 5 % 7) * 60f else 0f
        val base = 1016f - 130 * barGlow
        val first = caption.first.ifEmpty { caption.second }
        ink.line(
            canvas,
            first,
            Stage.MARGIN + shift,
            if (caption.first.isEmpty() ||
                caption.second.isEmpty()
            ) {
                base
            } else {
                base - 50
            },
            44f,
            Colours.paper.alpha(shown),
            600,
            room = 1500f,
        )
        if (caption.first.isNotEmpty()) {
            ink.line(
                canvas,
                caption.second,
                Stage.MARGIN + shift,
                base,
                34f,
                Colours.paper.alpha(shown * 0.85f),
                450,
                room = 1500f,
            )
        }
    }

    private fun drawBar(
        canvas: Canvas,
        dt: Float,
    ) {
        val showing = now ?: return
        ink.shadeUp(canvas, 480f, 0.6f * barGlow)
        buttons.draw(canvas, ink, Stage.MARGIN, 940f + 40 * (1 - barGlow), dt, alpha = barGlow)
        ink.box(canvas, 0f, 1074f, 1920f * (showing.number + 1) / slides.size, 1080f, Colours.film.alpha(barGlow))
        Signs.pause(canvas, ink, 1792f, 90f, 52f, Colours.paper.alpha(barGlow))
        if (heartAge < 1.5f) Signs.heart(canvas, 960f, 500f, 220f, Colours.paper.alpha(1 - phase(heartAge, 0.8f, 1.5f)))
    }

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        if (key == Key.BACK) {
            stage.back(now?.first)
            return true
        }
        val showing = now
        if (showing == null) {
            age = maxOf(age, TITLE)
            return true
        }
        if (paused) return barKey(key, showing)
        when (key) {
            Key.RIGHT -> return advance(showing.number + 1, 0f, quick = true)
            Key.LEFT -> return advance(showing.number - 1, 0f, quick = true, step = -1)
            Key.OK, Key.PLAY, Key.DOWN, Key.UP -> pause(showing)
            else -> return false
        }
        return true
    }

    private fun pause(showing: Showing) {
        paused = true
        if (showing.film) stage.cinema?.pause()
        buttons.chosen = 0
        label(showing)
    }

    private fun label(showing: Showing) {
        val favourite = stage.notebook.isFavourite(showing.first)
        buttons.labels = listOf("Weiter", "Tempo: ${tempo.first}", if (favourite) "Nicht mehr merken" else "Merken", "Zum Album")
    }

    private fun barKey(
        key: Key,
        showing: Showing,
    ): Boolean {
        when (key) {
            Key.LEFT, Key.RIGHT -> {
                return buttons.move(key)
            }

            Key.UP, Key.DOWN, Key.PLAY -> {
                resume(showing)
            }

            Key.OK -> {
                when (buttons.chosen) {
                    0 -> {
                        resume(showing)
                    }

                    1 -> {
                        stage.notebook.tempo = (stage.notebook.tempo + 1) % TEMPI.size
                        label(showing)
                    }

                    2 -> {
                        if (stage.notebook.toggleFavourite(showing.first)) {
                            heartAge = 0f
                            stage.sounds?.play(Tone.HEART)
                        }
                        label(showing)
                    }

                    else -> {
                        paused = false
                        stage.open(AlbumScene(stage, showing.first.album))
                    }
                }
            }

            else -> {
                return false
            }
        }
        return true
    }

    private fun resume(showing: Showing) {
        paused = false
        if (showing.film) stage.cinema?.resume()
    }

    override fun spotOf(item: Item): RectF? = if (now?.slide?.size == 1 && item.kind == Kind.PHOTO) ViewerScene.fit(item) else null

    private companion object {
        const val TITLE = 2.6f
        const val BESIDE = 1330f
        const val SCREEN = 1920f / 1080
        const val WIDE = 2.15f
        val TEMPI = listOf("ruhig" to 1.6f, "normal" to 1f, "flott" to 0.55f)
    }
}
