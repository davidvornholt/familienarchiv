package io.github.davidvornholt.familienarchiv.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import io.github.davidvornholt.familienarchiv.archive.Album
import io.github.davidvornholt.familienarchiv.archive.Archive
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import io.github.davidvornholt.familienarchiv.archive.Notebook
import java.io.RandomAccessFile
import kotlin.math.min

enum class Key { LEFT, RIGHT, UP, DOWN, OK, BACK, PLAY, REWIND, FORWARD }

/** One full screen of the app. It draws itself in every frame and gets the keys while it is on top. */
abstract class Scene(
    protected val stage: Stage,
) {
    protected val ink get() = stage.ink
    protected val pictures get() = stage.pictures

    /** Seconds since the scene came to the top. */
    var age = 0f

    /** True while a film shows through from below. */
    open val transparent get() = false

    /** Draws the scene and returns whether something still moves. */
    abstract fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean

    /** Returns false for a key that does nothing here. [repeat] counts up while the key is held. */
    abstract fun key(
        key: Key,
        repeat: Int,
    ): Boolean

    /** The scene comes to the top, for the first time or again. */
    open fun shown() = Unit

    /** What covers this scene is about to leave, and may have changed what belongs here. */
    open fun uncovered() = Unit

    /** Another scene covers this one, or it is gone. */
    open fun hidden() = Unit

    /** The whole app goes to the background, from where Android may end it without another word. */
    open fun left() = Unit

    /** The app is back in front, maybe on another day. */
    open fun returned() = Unit

    /** Where a picture sits on the screen, so that it can fly there. */
    open fun spotOf(item: Item): RectF? = null

    /** True while a film plays, which the sounds of the remote would disturb. */
    open val quiet get() = false

    /** What a screen reader says about the current position. */
    open val spoken: String get() = ""
}

/** A picture on its way from one scene to its place in the next. */
class Flight(
    val item: Item,
    val from: RectF,
    val to: RectF,
    val hero: Album? = null,
)

/** The screen. Scenes lie on a stack, and pictures fly between them. */
@SuppressLint("ViewConstructor")
class Stage(
    context: Context,
    val cinema: Cinema?,
    /** Null for the screensaver, which stays silent. */
    val sounds: Sounds?,
    private val onExit: () -> Unit,
) : View(context) {
    val ink = Ink(context.assets)
    val pictures =
        Pictures(context, if (cinema == null) Pictures.SCREENSAVER_BYTES else Pictures.APP_BYTES) { postInvalidateOnAnimation() }
    lateinit var archive: Archive
        private set
    lateinit var notebook: Notebook
        private set

    private val scenes = ArrayList<Scene>()
    private var leaving: Scene? = null
    private var opening = true
    private var flight: Flight? = null
    private var change = 1f
    private var last = 0L
    private val flying = RectF()

    val top get() = scenes.lastOrNull()

    /** Changes whenever a photo was turned, and with it the space it needs. */
    var turns = 0
        private set
    val changing get() = change < 1f

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
    }

    fun use(
        archive: Archive,
        pack: RandomAccessFile?,
    ) {
        this.archive = archive
        notebook = Notebook(context, archive.family)
        notebook.turnAgain(archive.items)
        sounds?.on = notebook.sounds
        pictures.open(archive, pack)
    }

    /** Goes on with [archive], which is the one before and some new files. */
    fun extend(archive: Archive) {
        this.archive = archive
        archive.claim()
        pictures.extend(archive)
    }

    /** Turns a photo that lies on its side by a quarter, on this TV only. */
    fun turn(item: Item) {
        notebook.turn(item)
        pictures.forget(item)
        turns++
        sounds?.play(Tone.TURN)
    }

    fun open(
        scene: Scene,
        flight: Flight? = null,
    ) = switch(scene, flight, isOpening = true) { scenes += scene }

    /** Starts over with [scene], at once if it goes on where the last one stopped. */
    fun reset(
        scene: Scene,
        atOnce: Boolean = false,
    ) {
        switch(scene, null, isOpening = true) {
            scenes.clear()
            scenes += scene
        }
        if (atOnce) {
            change = 1f
            leaving = null
        }
    }

    fun back(item: Item? = null) {
        if (scenes.size < 2) return onExit()
        val scene = scenes[scenes.size - 2]
        scene.uncovered()
        val from = item?.let { scenes.last().spotOf(it) }
        val to = item?.let(scene::spotOf)
        val flight = if (from != null && to != null) Flight(item, RectF(from), RectF(to)) else null
        switch(scene, flight, isOpening = false) { scenes.removeAt(scenes.size - 1) }
    }

    private fun switch(
        next: Scene,
        flight: Flight?,
        isOpening: Boolean,
        arrange: () -> Unit,
    ) {
        leaving = top
        leaving?.hidden()
        arrange()
        this.flight = flight
        opening = isOpening
        change = 0f
        next.age = 0f
        next.shown()
        invalidate()
    }

    fun press(
        key: Key,
        repeat: Int,
    ): Boolean {
        val scene = top ?: return false
        // A press during a change would land on a scene the viewer hasn't seen yet.
        if (change < 0.6f) return true
        val quiet = scene.quiet
        val played = sounds?.played
        val done = scene.key(key, repeat)
        // A scene that made its own sound for the key needs no second one.
        if (!quiet && sounds?.played == played) answer(key, repeat, done, moved = top === scene)
        top?.spoken?.takeIf { it.isNotEmpty() && it != contentDescription }?.let { contentDescription = it }
        invalidate()
        return done
    }

    private fun answer(
        key: Key,
        repeat: Int,
        done: Boolean,
        moved: Boolean,
    ) {
        when {
            !done -> if (repeat == 0) sounds?.play(Tone.EDGE)

            key == Key.BACK -> sounds?.play(Tone.CLOSE)

            key == Key.OK || key == Key.PLAY || !moved -> sounds?.play(Tone.OPEN)

            // While a key is held, the steps follow each other fast and should stay in the background.
            else -> sounds?.play(Tone.MOVE, if (repeat == 0) 1f else 0.5f)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L || now - last > 200) 0.016f else (now - last) / 1000f
        last = now
        val scene = top ?: return
        canvas.save()
        canvas.scale(width / 1920f, height / 1080f)
        val moves = if (change < 1f) drawChange(canvas, scene, dt) else drawScene(canvas, scene, dt)
        canvas.restore()
        if (moves) postInvalidateOnAnimation() else last = 0L
    }

    private fun drawScene(
        canvas: Canvas,
        scene: Scene,
        dt: Float,
    ): Boolean {
        if (!scene.transparent) canvas.drawColor(Colours.night)
        scene.age += dt
        return scene.draw(canvas, dt)
    }

    private fun drawChange(
        canvas: Canvas,
        next: Scene,
        dt: Float,
    ): Boolean {
        change = min(1f, change + dt / if (flight == null) 0.38f else 0.46f)
        val t = Ease.inOut(change)
        val old = leaving
        val flight = flight
        if (flight == null) {
            // Through black, so that two screens full of text never show at once.
            if (t < 0.45f && old != null) {
                drawScene(canvas, old, dt)
                ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.night.alpha(t / 0.45f))
            } else {
                drawScene(canvas, next, dt)
                ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.night.alpha(1 - (t - 0.45f) / 0.55f))
            }
        } else {
            val below = if (opening) old ?: next else next
            drawScene(canvas, below, dt)
            ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.night.alpha(if (opening) t * 1.6f else 1 - t))
            flying.set(
                lerp(flight.from.left, flight.to.left, t),
                lerp(flight.from.top, flight.to.top, t),
                lerp(flight.from.right, flight.to.right, t),
                lerp(flight.from.bottom, flight.to.bottom, t),
            )
            if (flight.hero != null) drawHero(canvas, flight.hero, flying) else drawItem(canvas, flight.item, flying)
            if (opening) next.age = 0f
        }
        if (change >= 1f) {
            leaving = null
            this.flight = null
        }
        return true
    }

    /** Draws an item with the best picture at hand, and lets the sharp one fade in over the preview. */
    fun drawItem(
        canvas: Canvas,
        item: Item,
        rect: RectF,
        alpha: Float = 1f,
        sharp: Boolean = true,
        focusX: Float = item.focusX,
        focusY: Float = item.focusY,
        zoom: Float = 1f,
        edge: Int = 2200,
    ): Boolean {
        val full = if (sharp && item.kind == Kind.PHOTO) pictures[Wish.Full(item, edge)] else null
        val fullAlpha = full?.let { appear(it, 220f) } ?: 0f
        if (fullAlpha < 1f || alpha < 1f) {
            val thumb = pictures[Wish.Thumb(item)]
            if (thumb != null) {
                if (fullAlpha < 1f) {
                    ink.cover(canvas, thumb.bitmap, rect, focusX, focusY, alpha * if (full == null) appear(thumb, 160f) else 1f, zoom)
                }
            } else if (full == null) {
                ink.box(canvas, rect, item.ambient.alpha(alpha))
                return true
            }
        }
        if (full != null) ink.cover(canvas, full.bitmap, rect, focusX, focusY, alpha * fullAlpha, zoom)
        return fullAlpha < 1f
    }

    fun drawHero(
        canvas: Canvas,
        album: Album,
        rect: RectF,
        alpha: Float = 1f,
        zoom: Float = 1f,
    ): Boolean {
        val hero = album.hero
        val large = pictures[Wish.Hero(album)]
        val shown = large?.let { appear(it, 260f) } ?: 0f
        if (shown < 1f) {
            pictures[Wish.Thumb(hero)]?.let { ink.cover(canvas, it.bitmap, rect, hero.focusX, hero.focusY, alpha, zoom) }
        }
        if (large != null) ink.cover(canvas, large.bitmap, rect, hero.focusX, hero.focusY, alpha * shown, zoom)
        return shown < 1f
    }

    fun appear(
        picture: Picture,
        millis: Float,
    ) = min(1f, (SystemClock.uptimeMillis() - picture.since) / millis)

    fun leave() = onExit()

    companion object {
        val screen get() = RectF(0f, 0f, 1920f, 1080f)
        const val MARGIN = 96f
    }
}
