package io.github.davidvornholt.familienarchiv.engine

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.withClip
import androidx.core.graphics.withRotation
import kotlin.math.floor

/** A year that rolls to its next value like the counter of a tape recorder. */
class Roller(
    start: Int,
) {
    private val spring = Spring(start.toFloat(), 9f)
    private val window = RectF()

    fun turnTo(value: Int) {
        // From far away only the last stretch rolls, or the digits would blur for seconds.
        if (kotlin.math.abs(value - spring.value) > 12) spring.snap(value + if (spring.value < value) -6f else 6f)
        spring.target = value.toFloat()
    }

    fun draw(
        canvas: Canvas,
        ink: Ink,
        x: Float,
        y: Float,
        size: Float,
        width: Float,
        colour: Int,
        dt: Float,
    ): Float {
        val value = spring.step(dt)
        val cell = ink.measure("0", size, 650, width)
        val lineHeight = size * 1.05f
        window.set(x - 10, y - size * 0.86f, x + cell * 4 + 10, y + size * 0.16f)
        canvas.withClip(window) {
            var unit = 1
            var turn = value - floor(value)
            for (place in 0 until 4) {
                val digit = (floor(value).toInt() / unit) % 10
                val left = x + cell * (3 - place)
                ink.line(canvas, digit.toString(), left, y - turn * lineHeight, size, colour, 650, width)
                if (turn > 0) ink.line(canvas, ((digit + 1) % 10).toString(), left, y + (1 - turn) * lineHeight, size, colour, 650, width)
                // The next digit only moves along while this one goes from 9 to 0.
                if (digit != 9) turn = 0f
                unit *= 10
            }
        }
        return cell * 4
    }

    val moving get() = spring.moving
}

/** A row of buttons. The chosen one is paper white with dark type, which reads well from across the room. */
class ButtonRow(
    var labels: List<String>,
) {
    var chosen = 0
    private val glow = HashMap<Int, Float>()

    /** While the highlight is on its way to the chosen button. */
    var moving = false
        private set
    private val rect = RectF()

    fun draw(
        canvas: Canvas,
        ink: Ink,
        x: Float,
        y: Float,
        dt: Float,
        active: Boolean = true,
        alpha: Float = 1f,
        size: Float = 34f,
        solid: Boolean = true,
        gap: Float = 16f,
    ) {
        var left = x
        moving = false
        labels.forEachIndexed { index, label ->
            val target = if (active && index == chosen) 1f else 0f
            val lit = approach(glow[index] ?: target, target, 18f, dt).also { glow[index] = it }
            moving = moving || lit != target
            val width = ink.measure(label, size, 600) + size * 1.7f
            rect.set(left, y, left + width, y + size * 2.1f)
            if (solid) ink.box(canvas, rect, Colours.night.alpha(0.62f * alpha * (1 - lit)))
            ink.box(canvas, rect, Colours.paper.alpha(lit * alpha))
            val colour = if (lit > 0.5f) Colours.ink else Colours.paper
            ink.line(canvas, label, left + size * 0.85f, y + size * 1.4f, size, colour.alpha(alpha), 600)
            left += width + gap
        }
    }

    fun move(key: Key): Boolean {
        val next = chosen + if (key == Key.RIGHT) 1 else -1
        if (next !in labels.indices) return false
        chosen = next
        return true
    }
}

fun approach(
    value: Float,
    target: Float,
    speed: Float,
    dt: Float,
) = if (kotlin.math.abs(target - value) < 0.004f) target else lerp(value, target, 1 - kotlin.math.exp(-speed * dt))

object Signs {
    private val path = Path()
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    fun play(
        canvas: Canvas,
        x: Float,
        y: Float,
        size: Float,
        colour: Int,
    ) = shape(canvas, colour) {
        moveTo(x - size * 0.36f, y - size * 0.5f)
        lineTo(x + size * 0.54f, y)
        lineTo(x - size * 0.36f, y + size * 0.5f)
    }

    fun pause(
        canvas: Canvas,
        ink: Ink,
        x: Float,
        y: Float,
        size: Float,
        colour: Int,
    ) {
        ink.box(canvas, x - size * 0.4f, y - size * 0.5f, x - size * 0.12f, y + size * 0.5f, colour)
        ink.box(canvas, x + size * 0.12f, y - size * 0.5f, x + size * 0.4f, y + size * 0.5f, colour)
    }

    /** A small triangle that points where the arrow key leads: 0 up, 1 right, 2 down, 3 left. */
    fun arrow(
        canvas: Canvas,
        x: Float,
        y: Float,
        size: Float,
        direction: Int,
        colour: Int,
    ) {
        canvas.withRotation(direction * 90f, x, y) {
            shape(canvas, colour) {
                moveTo(x, y - size * 0.45f)
                lineTo(x + size * 0.6f, y + size * 0.4f)
                lineTo(x - size * 0.6f, y + size * 0.4f)
            }
        }
    }

    fun heart(
        canvas: Canvas,
        x: Float,
        y: Float,
        size: Float,
        colour: Int,
    ) = shape(canvas, colour) {
        moveTo(x, y + size * 0.46f)
        cubicTo(x - size * 0.9f, y - size * 0.1f, x - size * 0.45f, y - size * 0.72f, x, y - size * 0.22f)
        cubicTo(x + size * 0.45f, y - size * 0.72f, x + size * 0.9f, y - size * 0.1f, x, y + size * 0.46f)
    }

    private inline fun shape(
        canvas: Canvas,
        colour: Int,
        build: Path.() -> Unit,
    ) {
        path.rewind()
        path.build()
        path.close()
        paint.color = colour
        canvas.drawPath(path, paint)
    }
}
