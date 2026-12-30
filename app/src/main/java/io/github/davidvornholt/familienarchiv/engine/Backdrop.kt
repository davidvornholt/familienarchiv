package io.github.davidvornholt.familienarchiv.engine

import android.graphics.Canvas
import android.graphics.RectF
import io.github.davidvornholt.familienarchiv.archive.Album

/** Full-screen album pictures that dissolve into one another and never leave a gap. */
class Backdrop(
    private val stage: Stage,
) {
    private class Layer(
        val album: Album,
        val seconds: Float,
    ) {
        var age = 0f
    }

    private val layers = ArrayDeque<Layer>()
    private val rect = RectF(0f, 0f, 1920f, 1080f)

    val album get() = layers.lastOrNull()?.album

    /** Moves on to [album] as soon as there is something to show of it. */
    fun show(
        album: Album,
        seconds: Float,
    ) {
        if (layers.lastOrNull()?.album === album) return
        val pictures = stage.pictures
        val ready = pictures[Wish.Hero(album)] != null || pictures[Wish.Thumb(album.hero)] != null
        if (ready) layers.addLast(Layer(album, seconds))
    }

    fun draw(
        canvas: Canvas,
        dt: Float,
        drift: Boolean = true,
    ) {
        val covered = layers.indexOfLast { it.age >= it.seconds }
        repeat(covered) { layers.removeFirst() }
        for (layer in layers) {
            layer.age += dt
            val zoom = if (drift) 1.02f + 0.07f * Ease.inOut(phase(layer.age, 0f, 22f)) else 1.02f
            stage.drawHero(canvas, layer.album, rect, Ease.inOut(phase(layer.age, 0f, layer.seconds)), zoom)
        }
    }
}
