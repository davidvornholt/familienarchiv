package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import androidx.core.graphics.withRotation
import io.github.davidvornholt.familienarchiv.archive.Counts
import io.github.davidvornholt.familienarchiv.archive.Dates
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import io.github.davidvornholt.familienarchiv.engine.ButtonRow
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Ease
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Pictures
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Signs
import io.github.davidvornholt.familienarchiv.engine.Spring
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.engine.Tone
import io.github.davidvornholt.familienarchiv.engine.Wish
import io.github.davidvornholt.familienarchiv.engine.alpha
import io.github.davidvornholt.familienarchiv.engine.approach
import io.github.davidvornholt.familienarchiv.engine.phase
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sin

/** One picture on the whole screen. Left and right turn the pages, OK shows what else one can do. */
class ViewerScene(
    stage: Stage,
    private val items: List<Item>,
    start: Item,
    private val onTurn: (Int) -> Unit = {},
) : Scene(stage) {
    private var index = items.indexOf(start).coerceAtLeast(0)
    private val position = Spring(index.toFloat(), 13f)
    private var bar = false
    private var barGlow = 0f

    /** Films, recordings and documents keep their button in sight, because OK starts them. */
    private val starts get() = item.kind != Kind.PHOTO
    private var startGlow = 0f
    private val startButton = ButtonRow(listOf(""))
    private var info = false
    private var infoGlow = 0f
    private var sinceTurn = 0f
    private var heartAge = 9f

    private val zoom = Spring(1f, 9f)
    private val panX = Spring(0.5f, 9f)
    private val panY = Spring(0.5f, 9f)
    private val rect = RectF()

    /** The picture as it lay before somebody turned it, while it swings round. */
    private class Swing(
        val bitmap: Bitmap,
    ) {
        val angle = Spring(0f, 14f)
    }

    private var swing: Swing? = null

    private var actions = emptyList<Pair<String, () -> Unit>>()
    private val buttons = ButtonRow(emptyList())

    /** Set while a document is open for reading: how far down, in screen heights of its pages. */
    private var reading: Spring? = null

    private val item get() = items[index]
    private val zoomed get() = zoom.target > 1f

    override val quiet get() = item.kind == Kind.SOUND && stage.cinema?.playing == true

    override val spoken get() =
        if (bar) {
            actions[buttons.chosen].first
        } else {
            "${index + 1} von ${items.size}. ${item.caption} ${Dates.long(
                item.date,
            )}"
        }

    override fun hidden() {
        if (item.kind == Kind.SOUND) stage.cinema?.stop()
    }

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        sinceTurn += dt
        heartAge += dt
        val reading = reading
        if (reading != null) return drawDocument(canvas, reading, dt)

        val at = position.step(dt)
        zoom.step(dt)
        panX.step(dt)
        panY.step(dt)
        val first = floor(at).toInt()
        var busy = false
        for (i in first..first + 1) {
            val shown = items.getOrNull(i) ?: continue
            val shift = (i - at) * SPREAD
            if (abs(shift) >= SPREAD) continue
            busy = drawPage(canvas, i, shown, shift, dt) || busy
        }
        for (step in listOf(1, -1, 2)) items.getOrNull(index + step)?.let(::prepare)

        barGlow = approach(barGlow, if (bar) 1f else 0f, 13f, dt)
        startGlow = approach(startGlow, if (starts) 1f else 0f, 13f, dt)
        infoGlow = approach(infoGlow, if (info) 1f else 0f, 13f, dt)
        drawWords(canvas, dt)
        drawHeart(canvas)
        val soundPlays = item.kind == Kind.SOUND && stage.cinema?.playing == true
        return busy || position.moving || zoom.moving || panX.moving || panY.moving || sinceTurn < 5f || heartAge < 2f ||
            (barGlow > 0 && barGlow < 1) || (startGlow > 0 && startGlow < 1) || (infoGlow > 0 && infoGlow < 1) || soundPlays ||
            !pictures.idle ||
            age < 1 ||
            bar
    }

    private fun prepare(item: Item) {
        pictures.prepare(Wish.Thumb(item))
        if (item.kind == Kind.PHOTO) pictures.prepare(Wish.Full(item))
    }

    private fun drawPage(
        canvas: Canvas,
        i: Int,
        shown: Item,
        shift: Float,
        dt: Float,
    ): Boolean {
        if (shown.kind == Kind.SOUND) {
            drawSound(canvas, shown, shift)
            return false
        }
        if (i == index && swing != null && drawSwing(canvas, shown, shift, dt)) return true
        val full = if (shown.kind == Kind.PHOTO && pictures.ready(Wish.Full(shown))) pictures[Wish.Full(shown)]?.bitmap else null
        rect.set(fit(shown, full?.let { it.width.toFloat() / it.height }))
        val growth = if (i == index) zoom.value else 1f
        if (growth > 1.001f) {
            val wide = rect.width() * growth
            val high = rect.height() * growth
            // The page moves only as far as there is picture left to see.
            val spareX = maxOf(0f, wide - 1920)
            val spareY = maxOf(0f, high - 1080)
            val left = if (spareX > 0) -spareX * panX.value else 960 - wide / 2
            val top = if (spareY > 0) -spareY * panY.value else 540 - high / 2
            rect.set(left, top, left + wide, top + high)
        }
        rect.offset(shift, 0f)
        val large = zoomed && i == index && zoom.target > 1.5f
        var busy = stage.drawItem(canvas, shown, rect, sharp = true, focusX = 0.5f, focusY = 0.5f)
        if (large && pictures.ready(Wish.Full(shown, LARGE))) {
            busy = stage.drawItem(canvas, shown, rect, focusX = 0.5f, focusY = 0.5f, edge = LARGE) || busy
        } else if (large) {
            pictures[Wish.Full(shown, LARGE)]
        }
        return busy
    }

    /** Swings the old picture round until the turned one is there. Returns false once that is so. */
    private fun drawSwing(
        canvas: Canvas,
        shown: Item,
        shift: Float,
        dt: Float,
    ): Boolean {
        val swing = swing ?: return false
        val angle = swing.angle.step(dt)
        val sharp = Wish.Full(shown)
        val there = pictures[sharp] != null || pictures.hasFailed(sharp)
        if (there && !swing.angle.moving) {
            this.swing = null
            return false
        }
        val shape = swing.bitmap.width.toFloat() / swing.bitmap.height
        val sides = listOf(shown.width, shown.height)
        val lying = min(1080f, 1920 / shape)
        val standing = min(1920f, 1080 / shape)
        val share = sin(angle / 180 * PI.toFloat()).let { it * it }
        var high = lying + (standing - lying) * share
        if (shown.width > 0) high = min(high, 3f * if (shape > 1) sides.min() else sides.max())
        rect.set(960 - high * shape / 2, 540 - high / 2, 960 + high * shape / 2, 540 + high / 2)
        rect.offset(shift, 0f)
        canvas.withRotation(angle, 960 + shift, 540f) { ink.stretch(this, swing.bitmap, rect) }
        return true
    }

    private fun quarterTurn() {
        val now = swing ?: (pictures[Wish.Full(item)] ?: pictures[Wish.Thumb(item)])?.let { Swing(it.bitmap) }
        stage.turn(item)
        swing = now?.apply { angle.target += 90 }
        // The bar stays, because a picture may need more than one turn.
        bar = true
        sinceTurn = 0f
    }

    /** What OK does with something that has to be started first. */
    private fun startLabel() =
        when {
            item.kind == Kind.DOCUMENT -> "Lesen"
            item.kind == Kind.SOUND -> soundLabel()
            stage.notebook.filmPosition(item) > 0 -> "Weiterschauen ab ${Counts.clock(stage.notebook.filmPosition(item).toDouble())}"
            else -> "Abspielen"
        }

    private fun soundLabel(): String {
        val cinema = stage.cinema?.takeIf { it.active } ?: return "Anhören"
        return if (cinema.failed) {
            "Noch einmal versuchen"
        } else if (cinema.playing) {
            "Anhalten"
        } else {
            "Weiter"
        }
    }

    private fun drawSound(
        canvas: Canvas,
        shown: Item,
        shift: Float,
    ) {
        val cinema = stage.cinema
        val live = cinema?.active == true && shown === item
        val heard = if (live && cinema.duration > 0) (cinema.position / cinema.duration).toFloat() else 0f
        ink.block(canvas, shown.title, Stage.MARGIN + shift, 200f, 1700f, 76f, Colours.paper, 650, 92f, 2, 1.02f)
        SoundPrint.draw(canvas, ink, shown, RectF(Stage.MARGIN + shift, 390f, 1824 + shift, 660f), heard)
        if (live && cinema.failed) {
            ink.line(canvas, "Diese Aufnahme lässt sich nicht abspielen.", Stage.MARGIN + shift, 736f, 38f, Colours.paper, 500)
            return
        }
        val time = if (live) "${Counts.clock(cinema.position)} von ${Counts.clock(shown.seconds)}" else Counts.clock(shown.seconds)
        ink.line(canvas, time, Stage.MARGIN + shift, 736f, 38f, Colours.paper, 500)
    }

    private fun drawWords(
        canvas: Canvas,
        dt: Float,
    ) {
        if (zoom.value > 1.01f) {
            val alpha = phase(sinceTurn, 5f, 4f) * phase(zoom.value, 1f, 1.5f)
            ink.shadeUp(canvas, 190f, 0.8f * alpha)
            val hint = "Pfeiltasten verschieben das Bild · OK geht näher heran · Zurück beendet"
            ink.line(canvas, hint, 960f, 1022f, 32f, Colours.paper.alpha(alpha), 500, align = 0.5f)
            return
        }
        val caption = maxOf(phase(sinceTurn, 4.4f, 3.6f) * phase(age, 0.1f, 0.5f), barGlow, startGlow, infoGlow)
        if (caption <= 0) return
        val rise = 130 * maxOf(barGlow, startGlow)
        ink.shadeUp(canvas, 300 + rise * 2.6f, 0.92f * caption)
        val date =
            listOf(
                Dates.withWeekday(item.date),
                item.time.takeIf { it.isNotEmpty() }?.let { "$it Uhr" },
            ).filterNot { it.isNullOrEmpty() }
        val guess = if (item.dateIsGuess && item.date.isNotEmpty()) "Etwa " else ""
        val under = guess + date.joinToString(", ")
        val base = 1024 - rise
        val title = if (item.kind == Kind.SOUND) "" else item.caption.ifEmpty { item.album.title }
        ink.line(
            canvas,
            title,
            Stage.MARGIN,
            if (under.isEmpty()) base else base - 48,
            42f,
            Colours.paper.alpha(caption),
            600,
            room = 1400f,
        )
        ink.line(canvas, under, Stage.MARGIN, base, 32f, Colours.paper.alpha(caption * 0.85f), 450)
        if (items.size >
            1
        ) {
            ink.line(
                canvas,
                "${index + 1} von ${Counts.number(items.size)}",
                1824f,
                base,
                32f,
                Colours.paper.alpha(caption * 0.85f),
                500,
                align = 1f,
            )
        }
        if (startGlow > 0 && starts) {
            startButton.labels = listOf(startLabel())
            startButton.draw(canvas, ink, Stage.MARGIN, 956f, dt, alpha = startGlow * (1 - barGlow))
        }
        if (barGlow > 0) buttons.draw(canvas, ink, Stage.MARGIN, 956f + if (starts) 0f else 40 * (1 - barGlow), dt, alpha = barGlow)
        if (infoGlow > 0) drawInfo(canvas)
    }

    private fun drawInfo(canvas: Canvas) {
        val left = 1920 - 640 * Ease.out(infoGlow)
        ink.box(canvas, left, 0f, 1920f, 1080f, Colours.night.alpha(0.94f))
        var y = 120f
        val facts =
            listOf(
                "Album" to item.album.title,
                "Aufgenommen" to
                    (if (item.dateIsGuess) "Etwa " else "") + Dates.withWeekday(item.date) +
                    if (item.time.isEmpty()) "" else ", ${item.time} Uhr",
                "Dia" to if (item.slide > 0) "Nummer ${item.slide}" else "",
                "Zu sehen" to item.caption,
                "Hinweise" to item.text,
                "Kamera" to item.camera,
                "Größe" to if (item.width > 0) "${item.width} × ${item.height} Bildpunkte" else "",
                "Datei" to item.path.replace("/", " / "),
            )
        for ((name, value) in facts) {
            if (value.isBlank() || y > 960) continue
            ink.line(canvas, name, left + 56, y, 26f, Colours.quiet, 500)
            y += 12 + ink.block(canvas, value, left + 56, y + 12, 528f, 32f, Colours.paper, 500, lines = 6, spacing = 1.2f)
            y += 60
        }
    }

    private fun drawHeart(canvas: Canvas) {
        if (heartAge > 1.5f) return
        val pop = Ease.out(phase(heartAge, 0f, 0.35f))
        val alpha = pop * (1 - phase(heartAge, 0.9f, 1.5f))
        if (stage.notebook.isFavourite(item)) Signs.heart(canvas, 960f, 540f, 120 + 120 * pop, Colours.paper.alpha(alpha))
    }

    private fun drawDocument(
        canvas: Canvas,
        place: Spring,
        dt: Float,
    ): Boolean {
        val y = place.step(dt)
        val notes = item.pageTexts.isNotEmpty()
        val wide = Pictures.PAGE_WIDTH * 0.92f
        var fading = false
        val left = if (notes) Stage.MARGIN else (1920 - wide) / 2
        val high = wide / item.aspect
        for (page in 0 until item.pages) {
            val top = 60 + page * (high + 48) - y
            if (top > 1080 || top + high < 0) continue
            rect.set(left, top, left + wide, top + high)
            val picture = pictures[Wish.Page(item, page)]
            val shown = picture?.let { stage.appear(it, 200f) } ?: 0f
            if (shown < 1) ink.box(canvas, rect, 0xFF2A2B2D.toInt())
            if (picture != null) {
                fading = fading || shown < 1
                ink.stretch(canvas, picture.bitmap, rect, shown)
            } else if (pictures.hasFailed(Wish.Page(item, page))) {
                val middle = (maxOf(top, 0f) + minOf(top + high, 1080f)) / 2
                ink.line(canvas, "Diese Seite lässt sich nicht lesen.", rect.centerX(), middle, 38f, Colours.paper, 500, align = 0.5f)
            }
        }
        val page = ((y + 480) / (high + 48)).toInt().coerceIn(0, item.pages - 1)
        pictures.prepare(Wish.Page(item, min(page + 1, item.pages - 1)))
        if (notes) {
            val x = left + wide + 56
            ink.line(canvas, "Seite ${page + 1} von ${item.pages}", x, 130f, 34f, Colours.quiet, 500)
            ink.block(canvas, item.pageTexts.getOrElse(page) { "" }, x, 170f, 1824 - x, 36f, Colours.paper, 500, spacing = 1.3f)
        } else {
            ink.line(canvas, "${page + 1} von ${item.pages}", 1824f, 1020f, 32f, Colours.quiet, 500, align = 1f)
        }
        return place.moving || fading || !pictures.idle || age < 1
    }

    private fun documentKey(
        key: Key,
        place: Spring,
    ): Boolean {
        val high = Pictures.PAGE_WIDTH * 0.92f / item.aspect + 48
        val end = maxOf(0f, high * item.pages - 48 + 120 - 1080)
        when (key) {
            Key.DOWN -> place.target = min(end, place.target + 520)
            Key.UP -> place.target = maxOf(0f, place.target - 520)
            Key.RIGHT -> place.target = min(end, (floor(place.target / high + 0.02f) + 1) * high)
            Key.LEFT -> place.target = maxOf(0f, (kotlin.math.ceil(place.target / high - 0.02f) - 1) * high)
            Key.BACK, Key.OK -> reading = null
            else -> return false
        }
        return true
    }

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        reading?.let { return documentKey(key, it) }
        if (zoomed) return zoomKey(key)
        // A held key would open and close the bar over and over.
        if (repeat > 0 && (key == Key.UP || key == Key.DOWN)) return true
        if (info) {
            info = false
            if (key != Key.LEFT && key != Key.RIGHT) return true
        }
        if (bar) return barKey(key)
        when (key) {
            Key.LEFT, Key.RIGHT -> return turn(if (key == Key.RIGHT) 1 else -1)
            Key.OK -> if (item.kind == Kind.PHOTO) openBar() else start()
            Key.DOWN, Key.UP -> openBar()
            Key.PLAY -> if (item.kind == Kind.PHOTO) slideshow() else start()
            Key.BACK -> leave()
            else -> return false
        }
        return true
    }

    private fun leave() {
        if (item.kind == Kind.PHOTO || item.kind == Kind.FILM) stage.notebook.rememberItem(item)
        stage.back(item)
    }

    private fun turn(step: Int): Boolean {
        if (index + step !in items.indices) {
            // The line gives a little, which says "that was the last one" without a word.
            position.snap(position.value + step * 0.03f)
            position.target = index.toFloat()
            return false
        }
        if (item.kind == Kind.SOUND) stage.cinema?.stop()
        swing = null
        index += step
        position.target = index.toFloat()
        // Holding the key down moves faster than the eye can follow the pages, so the line keeps up.
        if (abs(position.target - position.value) > 2.5f) position.snap(position.target - step * 1.2f)
        sinceTurn = 0f
        onTurn(index)
        return true
    }

    private fun openBar() {
        val favourite = stage.notebook.isFavourite(item)
        actions =
            listOfNotNull(
                (startLabel() to ::start).takeIf { starts },
                ("Von vorn" to { stage.open(FilmScene(stage, item, fromStart = true)) })
                    .takeIf { item.kind == Kind.FILM && stage.notebook.filmPosition(item) > 0 },
                ("Diashow ab hier" to ::slideshow).takeIf { items.count { it.visual } > 1 && item.kind == Kind.PHOTO },
                ("Näher heran" to ::closer).takeIf { item.kind == Kind.PHOTO },
                ("Drehen" to ::quarterTurn).takeIf { item.kind == Kind.PHOTO },
                (if (favourite) "Nicht mehr merken" else "Merken") to ::favour,
                "Mehr darüber" to { info = true },
            )
        buttons.labels = actions.map { it.first }
        buttons.chosen = 0
        bar = true
    }

    private fun barKey(key: Key): Boolean {
        when (key) {
            Key.LEFT, Key.RIGHT -> {
                return buttons.move(key)
            }

            Key.OK -> {
                bar = false
                sinceTurn = 0f
                actions[buttons.chosen].second()
            }

            Key.UP, Key.DOWN, Key.BACK -> {
                bar = false
                sinceTurn = 9f
            }

            Key.PLAY -> {
                bar = false
                if (item.kind == Kind.PHOTO) slideshow() else start()
            }

            else -> {
                return false
            }
        }
        return true
    }

    private fun favour() {
        if (stage.notebook.toggleFavourite(item)) {
            heartAge = 0f
            stage.sounds?.play(Tone.HEART)
        }
    }

    private fun slideshow() {
        bar = false
        val folio =
            Folio(
                item.album.title,
                item.album.period,
                items,
                item.album.takeIf { album ->
                    items.all { it.album === album }
                },
                { Dates.withWeekday(it.date) },
            )
        stage.open(SlideshowScene(stage, Programmes.album(folio, item), titled = false))
    }

    private fun start() {
        when (item.kind) {
            Kind.FILM -> {
                stage.open(FilmScene(stage, item))
            }

            Kind.DOCUMENT -> {
                reading = Spring(0f, 9f)
                age = 0f
            }

            Kind.SOUND -> {
                stage.cinema?.run {
                    if (!active) {
                        play(stage.archive.file(item), picture = false)
                    } else if (playing) {
                        pause()
                    } else {
                        resume()
                    }
                }
            }

            Kind.PHOTO -> {
                Unit
            }
        }
    }

    private fun closer() {
        zoom.target = 2.2f
        panX.snap(item.focusX)
        panY.snap(item.focusY)
        sinceTurn = 0f
    }

    private fun zoomKey(key: Key): Boolean {
        val step = 0.28f / (zoom.target - 0.6f)
        when (key) {
            Key.LEFT -> panX.target = (panX.target - step).coerceIn(0f, 1f)
            Key.RIGHT -> panX.target = (panX.target + step).coerceIn(0f, 1f)
            Key.UP -> panY.target = (panY.target - step).coerceIn(0f, 1f)
            Key.DOWN -> panY.target = (panY.target + step).coerceIn(0f, 1f)
            Key.OK -> zoom.target = if (zoom.target < 3f) 4f else 1f
            Key.BACK -> zoom.target = 1f
            else -> return false
        }
        if (!zoomed) sinceTurn = 9f
        return true
    }

    override fun spotOf(item: Item): RectF? = if (item.kind == Kind.SOUND || reading != null) null else fit(item)

    companion object {
        private const val SPREAD = 1980f
        private const val LARGE = 4096

        /** The whole picture, as large as the screen allows, but small scans don't grow beyond three times their size. */
        fun fit(
            item: Item,
            shape: Float? = null,
        ): RectF {
            val aspect = shape ?: item.aspect
            var high = min(1080f, 1920 / aspect)
            if (item.height > 0 && item.kind != Kind.FILM) high = min(high, item.height * 3f)
            val wide = high * aspect
            return RectF(960 - wide / 2, 540 - high / 2, 960 + wide / 2, 540 + high / 2)
        }
    }
}
