package io.github.davidvornholt.familienarchiv.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/** A value that follows its target like something with weight, and that may be redirected at any time. */
class Spring(
    start: Float = 0f,
    /** Higher is quicker: about 5 / speed seconds until it rests. */
    private val speed: Float = 12f,
) {
    var value = start
        private set
    var target = start
    private var velocity = 0f

    val moving get() = abs(target - value) > REST || abs(velocity) > REST

    fun snap(to: Float) {
        value = to
        target = to
        velocity = 0f
    }

    /** Critically damped, solved exactly, so a dropped frame never makes it overshoot. */
    fun step(dt: Float): Float {
        if (!moving) {
            snap(target)
            return value
        }
        val offset = value - target
        val decay = exp(-speed * dt)
        val pull = (velocity + speed * offset) * dt
        value = target + (offset + pull) * decay
        velocity = (velocity - speed * pull) * decay
        return value
    }

    private companion object {
        const val REST = 0.0005f
    }
}

object Ease {
    fun out(t: Float) = 1 - (1 - t.coerceIn(0f, 1f)).pow(3)

    fun inOut(t: Float) = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** Long run-out, for something that spins and settles. */
    fun settle(t: Float) = 1 - (1 - t.coerceIn(0f, 1f)).pow(4)
}

fun lerp(
    from: Float,
    to: Float,
    t: Float,
) = from + (to - from) * t

/** How far the time has come between two moments, from 0 to 1. */
fun phase(
    time: Float,
    from: Float,
    to: Float,
) = ((time - from) / (to - from)).coerceIn(0f, 1f)
