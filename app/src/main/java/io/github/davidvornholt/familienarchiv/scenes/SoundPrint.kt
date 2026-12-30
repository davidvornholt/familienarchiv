package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import android.graphics.RectF
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Ink
import io.github.davidvornholt.familienarchiv.engine.lerp
import io.github.davidvornholt.familienarchiv.engine.phase

/** The shape of a recording. What has been heard is yellow. */
object SoundPrint {
    fun draw(
        canvas: Canvas,
        ink: Ink,
        item: Item,
        area: RectF,
        heard: Float,
    ) {
        val levels = item.levels ?: return
        val bars = minOf(levels.size, (area.width() / 7).toInt()).coerceAtLeast(1)
        val step = area.width() / bars
        // Old recorders hum, so the quietest moment counts as silence, or every bar would be full.
        val hum = levels.sorted()[levels.size / 12]
        val loudest = maxOf(levels.max(), hum + 1)
        for (bar in 0 until bars) {
            val part = levels.slice(bar * levels.size / bars until maxOf((bar + 1) * levels.size / bars, bar * levels.size / bars + 1))
            val high = maxOf(3f, area.height() / 2 * lerp(0.08f, 1f, phase(part.max().toFloat(), hum.toFloat(), loudest.toFloat())))
            val x = area.left + bar * step
            val colour = if (bar < heard * bars) Colours.film else Colours.paper
            ink.box(canvas, x, area.centerY() - high, x + step * 0.58f, area.centerY() + high, colour)
        }
    }
}
