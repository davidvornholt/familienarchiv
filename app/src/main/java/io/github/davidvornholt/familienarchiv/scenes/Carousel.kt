package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Ease
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.engine.Wish
import io.github.davidvornholt.familienarchiv.engine.alpha
import io.github.davidvornholt.familienarchiv.engine.lerp
import io.github.davidvornholt.familienarchiv.engine.phase
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The logo, alive. It starts exactly where Android's own start screen shows it,
 * turns while the archive loads, and then opens: its slides become photos that
 * fly outwards, and the golden one becomes the line under the year.
 * The measures are those of tools/draw_logo.py.
 */
class Carousel(
    private val stage: Stage,
    /** False when no start screen came before, so that the logo has to appear first. */
    private val seen: Boolean,
) {
    private var age = 0f
    private var angle = 0f
    private var level = 0f
    private val tile = RectF()
    private val outside = Path()
    private val night = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Colours.night }

    /** One unit of the icon, which Android draws 288 dp wide. */
    private val unit get() =
        stage.resources.displayMetrics.run { 288 * density / 108 * 1920 / widthPixels }

    /** Turns on while the archive loads. */
    fun turn(dt: Float) {
        age += dt
        angle += IDLE * Ease.inOut(phase(age, 0.1f, 1f)) * dt
    }

    private fun radius(time: Float) = (MIDDLE - PHOTO_HIGH / 2) * unit * scale(time)

    /** The part of the screen that the round opening touches. */
    fun opening(time: Float) = radius(time).let { RectF(X - it - 2, Y - it - 2, X + it + 2, Y + it + 2) }

    /** Covers everything but the round opening in the middle, [time] seconds after the opening began. */
    fun cover(
        canvas: Canvas,
        time: Float,
    ) {
        val radius = radius(time)
        if (radius > CORNER) return
        val open = Ease.inOut(phase(time, 0.3f, 0.8f))
        if (open < 1) stage.ink.dot(canvas, X, Y, radius + 1, Colours.night.alpha(1 - open))
        outside.rewind()
        outside.fillType = Path.FillType.EVEN_ODD
        outside.addRect(0f, 0f, 1920f, 1080f, Path.Direction.CW)
        outside.addCircle(X, Y, radius, Path.Direction.CW)
        canvas.drawPath(outside, night)
    }

    private fun scale(time: Float) = exp(ln(LARGEST) * Ease.inOut(phase(time, 0.25f, 2.1f)))

    private fun turned(time: Float) = angle + SWING * Ease.inOut(phase(time, 0f, 2.2f))

    fun draw(
        canvas: Canvas,
        time: Float,
        photos: List<Item>,
    ) {
        val scale = unit * scale(time)
        val print = Ease.inOut(phase(time, 0.2f, 1f))
        val wide = lerp(SLOT_WIDE, PHOTO_WIDE, print) * scale
        val high = lerp(SLOT_HIGH, PHOTO_HIGH, print) * scale
        if (MIDDLE * scale - high / 2 > CORNER) return
        val alpha = if (seen) 1f else phase(age, 0f, 0.4f)
        val shown = phase(time, 0.25f, 0.8f)
        val mount = min(wide, high) * 0.06f
        for (i in 0 until COUNT) {
            if (i == CHOSEN) continue
            canvas.withRotation(turned(time) + 360f * i / COUNT, X, Y) {
                tile.set(X - wide / 2, Y - MIDDLE * scale - high / 2, X + wide / 2, Y - MIDDLE * scale + high / 2)
                stage.ink.box(this, tile, Colours.paper.alpha(alpha))
                val photo = photos.getOrNull(i % photos.size.coerceAtLeast(1))
                if (photo == null || shown == 0f) return@withRotation
                tile.inset(mount, mount)
                stage.pictures[Wish.Thumb(photo)]?.let { stage.ink.print(this, it.bitmap, tile, photo.focusX, photo.focusY, shown) }
            }
        }
    }

    /** The golden slide, on its way to its place at [line]. */
    fun drawGold(
        canvas: Canvas,
        time: Float,
        line: RectF?,
    ) {
        val scale = unit * min(scale(time), 2.4f)
        val turn = turned(time) + 360f * CHOSEN / COUNT
        // The end of the turn decides which way round the slide comes to lie flat.
        if (time <= 0) level = ((angle + SWING + IDLE * HomeScene.OVERTURE + 360f * CHOSEN / COUNT - 90) / 180).roundToInt() * 180f
        val way = Math.toRadians(turn.toDouble())
        val far = (MIDDLE + LIFT) * scale
        // It drops below the year first and then opens out, faster and faster, until it lands.
        val t = if (line == null) 0f else Ease.inOut(phase(time, 0.6f, 1.75f))
        val spread = if (line == null) 0f else phase(time, 1.1f, HomeScene.OVERTURE).let { it * it }
        val x = lerp(X + far * sin(way).toFloat(), line?.centerX() ?: 0f, t)
        val y = lerp(Y - far * cos(way).toFloat(), line?.centerY() ?: 0f, t)
        val long = lerp(SLOT_HIGH * scale, line?.width() ?: 0f, spread)
        val thick = lerp(SLOT_WIDE * scale, line?.height() ?: 0f, t)
        val alpha = if (seen) 1f else phase(age, 0f, 0.4f)
        canvas.withTranslation(x, y) {
            withRotation(lerp(turn - 90, level, t)) {
                stage.ink.box(this, -long / 2, -thick / 2, long / 2, thick / 2, Colours.film.alpha(alpha))
            }
        }
    }

    private companion object {
        const val COUNT = 14
        const val CHOSEN = 2
        const val SLOT_WIDE = 3.7f
        const val SLOT_HIGH = 13.5f
        const val MIDDLE = 19.25f
        const val LIFT = 6f
        const val PHOTO_WIDE = 7.6f
        const val PHOTO_HIGH = 5.3f
        const val LARGEST = 14f

        /** Degrees per second while it waits, and degrees of the turn that opens it. */
        const val IDLE = 40f
        const val SWING = 200f
        const val X = 954.67f
        const val Y = 545.33f
        const val CORNER = 1115f
    }
}

/** What the family sees until the archive is read. */
class LoadingScene(
    stage: Stage,
) : Scene(stage) {
    val carousel = Carousel(stage, seen = true)

    override val spoken get() = "Familienarchiv"

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        carousel.turn(dt)
        carousel.draw(canvas, 0f, emptyList())
        carousel.drawGold(canvas, 0f, null)
        return true
    }

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        if (key == Key.BACK) stage.back()
        return key == Key.BACK
    }
}
