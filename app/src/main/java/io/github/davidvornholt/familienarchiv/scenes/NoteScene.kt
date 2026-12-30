package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import io.github.davidvornholt.familienarchiv.engine.ButtonRow
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Stage
import kotlin.math.cos

/** One message, and what one can do about it. */
class NoteScene(
    stage: Stage,
    val title: String,
    private val text: String,
    private val waiting: Boolean = false,
    private val choices: List<Pair<String, () -> Unit>> = listOf("Zurück" to { stage.back() }),
) : Scene(stage) {
    private val buttons = ButtonRow(choices.map { it.first })

    override val spoken get() = "$title. $text"

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        val high = ink.block(canvas, title, Stage.MARGIN, 330f, 1400f, 96f, Colours.paper, 650, 92f, 2, 1f)
        val more = ink.block(canvas, text, Stage.MARGIN, 366 + high, 1180f, 40f, Colours.quiet, 450, spacing = 1.3f)
        buttons.draw(canvas, ink, Stage.MARGIN, 426 + high + more, dt)
        if (waiting) {
            // Swings to and fro and slows down at both ends, so it never jumps.
            val at = (1 - cos(age * 2.2f)) / 2
            ink.box(canvas, Stage.MARGIN, 300f, Stage.MARGIN + 240, 304f, Colours.faint)
            ink.box(canvas, Stage.MARGIN + 180 * at, 300f, Stage.MARGIN + 180 * at + 60, 304f, Colours.film)
        }
        return waiting || buttons.moving || age < 0.6f
    }

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        when (key) {
            Key.OK -> choices.getOrNull(buttons.chosen)?.second?.invoke()
            Key.LEFT, Key.RIGHT -> return buttons.move(key)
            Key.BACK -> stage.back()
            else -> return false
        }
        return true
    }
}
