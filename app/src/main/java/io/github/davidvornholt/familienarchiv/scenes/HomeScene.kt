package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.Canvas
import android.graphics.RectF
import androidx.core.graphics.withClip
import androidx.core.graphics.withScale
import io.github.davidvornholt.familienarchiv.archive.Album
import io.github.davidvornholt.familienarchiv.archive.Archive
import io.github.davidvornholt.familienarchiv.archive.Dates
import io.github.davidvornholt.familienarchiv.engine.Backdrop
import io.github.davidvornholt.familienarchiv.engine.ButtonRow
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Ease
import io.github.davidvornholt.familienarchiv.engine.Flight
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Scene
import io.github.davidvornholt.familienarchiv.engine.Spring
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.engine.Tone
import io.github.davidvornholt.familienarchiv.engine.Wish
import io.github.davidvornholt.familienarchiv.engine.alpha
import io.github.davidvornholt.familienarchiv.engine.approach
import io.github.davidvornholt.familienarchiv.engine.lerp
import io.github.davidvornholt.familienarchiv.engine.phase
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * The family's years as one long line. The year in front swells to full size,
 * its pictures fill the screen, and left and right travel through time.
 */
class HomeScene(
    stage: Stage,
    /** At the start of the app, the logo opens and the years rush by before the scene settles. */
    private var carousel: Carousel? = null,
    /** Given when the scene is built before the stage goes on with a new state of the archive. */
    private val archive: Archive = stage.archive,
) : Scene(stage) {
    private class Offer(
        val label: String,
        val promise: String,
        val run: () -> Unit,
    )

    private val years = archive.years
    private var lastAlbum = rememberedAlbum()
    private var index =
        (lastAlbum?.let { album -> years.indexOfFirst { album in it.albums } } ?: -1).takeIf { it >= 0 }
            ?: years
                .indexOfLast {
                    it.year != null && !it.covers[0].hero.quiet && it.covers[0].items.size > 3
                }.coerceAtLeast(0)
    private val position = Spring(if (carousel != null) 0f else index.toFloat(), 10f)
    private var turn = 0
    private var sinceMove = 0f
    private var inMenu = false
    private var menuGlow = 0f
    private var backdrop = Backdrop(stage)
    private var captionAlbum: Album? = null
    private var captionAlpha = 0f

    private var spin: Spin? = null

    /** The sound of the current spin, or 0. */
    private var voice = 0

    /** Seconds since the opening ended, and how fast it runs. A key hurries it along. */
    private var landed = 9f
    private var pace = 1f
    private var opens = false
    private val slides =
        years
            .map { it.covers[0] }
            .filterNot { it.quiet || it.hero.quiet }
            .map { it.hero }
            .let { all -> if (all.isEmpty()) all else List(14) { all[it * all.size / 14] } }
    private val line = RectF()

    /** A run through the years that ends at [album]. */
    private class Spin(
        val from: Float,
        val to: Int,
        val seconds: Float,
        val album: Album?,
    ) {
        var time = 0f
        val tone get() = if (album == null) Tone.OVERTURE else Tone.SURPRISE
    }

    private var today = LocalDate.now()
    private var looksBack = Programmes.lookBack(archive, today)
    private val journey = Programmes.journey(archive)
    private var offers = buildOffers()
    private val menu = ButtonRow(offers.map { it.label })

    /** Whether nothing runs that an exchange of the scene would interrupt. */
    val resting get() = spin == null && !inMenu && !position.moving && landed > 2f && sinceMove > 1f

    /** Goes on where [before] stands, so that nobody notices the exchange. */
    fun follow(before: HomeScene) {
        val year = before.years[before.index].year
        index = years.indexOfFirst { it.year == year }.coerceAtLeast(0)
        position.snap(index.toFloat())
        backdrop = before.backdrop
        lastAlbum = rememberedAlbum()
        renew(before.offers[before.menu.chosen].label)
        sinceMove = before.sinceMove
        age = before.age
    }

    override val spoken get() = if (inMenu) offers[menu.chosen].run { "$label. $promise" } else years[index].run { "$label. $summary" }

    private fun rememberedAlbum() = stage.notebook.lastAlbum?.let { folder -> archive.albums.find { it.folder == folder } }

    private fun buildOffers(): List<Offer> =
        listOfNotNull(
            looksBack?.let {
                Offer(
                    "Rückblick",
                    "Was rund um den ${Dates.dayAndMonth(today)} in früheren Jahren geschah",
                ) { stage.open(SlideshowScene(stage, it)) }
            },
            journey?.let {
                Offer("Zeitreise", "Von ${it.line.take(4)} bis heute, mit den schönsten Bildern aus jedem Album") {
                    stage.open(SlideshowScene(stage, it))
                }
            },
            Offer("Weltkarte", "Alle Orte, an denen die Familie war") { stage.open(MapScene(stage)) }
                .takeIf { archive.destinations.size > 1 },
            Offer("Filme", "Alle Filme nach Jahren") { stage.open(ShelfScene(stage, Shelves.films(stage.archive))) }
                .takeIf { archive.films.isNotEmpty() },
            Offer("Lieblingsbilder", "Alles, was ihr mit einem Herz gemerkt habt") { openFavourites() },
            Offer("Überraschung", "Die Jahre drehen sich, und irgendwo bleibt die Zeit stehen") { surprise() }
                .takeIf { Programmes.surprise(archive, except = null) != null },
            if (stage.notebook.sounds) {
                Offer("Töne aus", "Macht die App still, nur Filme behalten ihren Ton") { switchSounds() }
            } else {
                Offer("Töne an", "Lässt die App wieder klingen") { switchSounds() }
            },
        )

    private fun switchSounds() {
        stage.notebook.sounds = !stage.notebook.sounds
        stage.sounds?.on = stage.notebook.sounds
        renew()
        menu.chosen = offers.lastIndex
    }

    /** The TV may have slept since yesterday, and the look back belongs to a day. */
    override fun returned() {
        if (LocalDate.now() == today) return
        today = LocalDate.now()
        looksBack = Programmes.lookBack(archive, today)
        renew()
    }

    /** Builds the menu again and keeps [chosen] chosen, wherever it now stands. */
    private fun renew(chosen: String = offers[menu.chosen].label) {
        offers = buildOffers()
        menu.labels = offers.map { it.label }
        menu.chosen = menu.labels.indexOf(chosen).coerceAtLeast(0)
    }

    private fun openFavourites() {
        val found = Programmes.favourites(stage.archive, stage.notebook)
        if (found != null) {
            stage.open(AlbumScene(stage, found) { Programmes.favourites(stage.archive, stage.notebook) })
        } else {
            stage.open(
                NoteScene(
                    stage,
                    "Noch keine Lieblingsbilder",
                    "Drücke bei einem Bild auf OK und wähle „Merken“. Dann findest du es hier wieder.",
                ),
            )
        }
    }

    private fun surprise() {
        val album = Programmes.surprise(archive, except = backdrop.album) ?: return
        inMenu = false
        val target = years.indexOfFirst { album in it.albums }
        val far = if (target < years.size / 2) years.size - 1f else 0f
        spin = Spin(far, target, 2.6f, album)
        voice = stage.sounds?.play(Tone.SURPRISE) ?: 0
    }

    /** Without this, a search for a surprise would open its album over whatever came in between. */
    override fun hidden() {
        if (spin?.album != null) cancel()
    }

    override fun shown() {
        sinceMove = 0f
        returned()
        years.forEach { stage.pictures.prepare(Wish.Thumb(it.covers[0].hero)) }
        if (carousel != null) spin = Spin(0f, index, OVERTURE, null)
    }

    override fun draw(
        canvas: Canvas,
        dt: Float,
    ): Boolean {
        sinceMove += dt
        runSpin(dt)
        val at = if (spin != null) position.value else position.step(dt)
        chooseBackdrop(at)
        val carousel = carousel
        landed += dt
        // The picture leans in and settles as the golden line lands.
        val lean = if (carousel != null) 1f else 1 - Ease.out(phase(landed, 0f, 1.1f))
        // Only what shows through the logo is drawn, which spares the TV most of the work.
        canvas.withClip(carousel?.opening(spin?.time ?: 0f) ?: Stage.screen) {
            withScale(1 + 0.035f * lean, 1 + 0.035f * lean, 960f, 540f) { backdrop.draw(this, dt) }
        }
        menuGlow = approach(menuGlow, if (inMenu) 1f else 0f, 12f, dt)
        ink.shadeDown(canvas, 330f, 0.75f)
        ink.shadeUp(canvas, 760f, 0.92f)
        ink.shadeRight(canvas, 1100f, 0.28f)
        val time = spin?.time ?: 0f
        if (carousel != null) {
            carousel.turn(dt)
            carousel.cover(canvas, time)
            carousel.draw(canvas, time, slides)
        }
        val calm = 1 - Ease.inOut(phase(if (spin != null) 1f else 0f, 0f, 1f))
        drawMenu(canvas, dt, calm)
        drawYears(canvas, at, dt)
        if (carousel != null) {
            val name = Ease.inOut(phase(age, 0f, 0.4f)) * (1 - phase(time, 0.6f, 1f))
            ink.line(canvas, stage.archive.family, 960f, 830f, 60f, Colours.paper.alpha(name), 650, 96f, align = 0.5f)
            carousel.drawGold(
                canvas,
                time,
                line.apply { set(LEFT, BASE + 34, LEFT + yearSize(index(), index().toFloat()).second, BASE + 42) },
            )
        } else if (landed < 1f) {
            drawGlow(canvas)
        }
        return true
    }

    /** Where the opening will end. */
    private fun index() = spin?.to ?: index

    /** The golden line runs out to both edges as it lands. */
    private fun drawGlow(canvas: Canvas) {
        val t = Ease.out(phase(landed, 0f, 0.8f))
        val fade = 1 - Ease.inOut(phase(landed, 0.1f, 1f))
        ink.box(canvas, 0f, 0f, 1920f, 1080f, Colours.film.alpha(0.09f * fade))
        ink.box(canvas, lerp(line.left, 0f, t), line.top + 3, lerp(line.right, 1920f, t), line.bottom - 3, Colours.film.alpha(fade * 0.8f))
    }

    private fun runSpin(dt: Float) {
        val spin = spin ?: return
        if (carousel != null && !opens) {
            // The logo turns on until its photos are there.
            opens = age > 0.9f || slides.all { pictures.ready(Wish.Thumb(it)) }
            return
        }
        // Right after the start the sound may still be loading.
        if (voice == 0 && spin.time < 0.2f) voice = stage.sounds?.play(spin.tone) ?: 0
        spin.time += dt * pace
        val t = spin.time / spin.seconds
        position.snap(lerp(spin.from, spin.to.toFloat(), Ease.settle(t)))
        index = position.value.roundToInt()
        if (t < 1) return
        index = spin.to
        position.snap(index.toFloat())
        sinceMove = 0f
        val album = spin.album
        if (album == null) {
            this.spin = null
            carousel = null
            pace = 1f
            landed = 0f
        } else if (backdrop.album === album && spin.time > spin.seconds + 0.9f) {
            this.spin = null
            stage.open(AlbumScene(stage, album), Flight(album.hero, Stage.screen, Stage.screen, album))
        } else if (spin.time > spin.seconds + PATIENCE) {
            // Its picture won't load, but the album is there.
            this.spin = null
            stage.open(AlbumScene(stage, album))
        }
    }

    /** Stops the search for a surprise at the year that is just passing. */
    private fun cancel() {
        spin = null
        stage.sounds?.fade(voice)
        position.target = index.toFloat()
        sinceMove = 0f
    }

    private fun chooseBackdrop(at: Float) {
        val near = years[at.roundToInt().coerceIn(years.indices)]
        val rushing = spin?.let { it.time < it.seconds * 0.8f } == true || abs(position.target - at) > 0.6f
        val surprise = spin?.album?.takeIf { spin!!.time > spin!!.seconds * 0.8f }
        val covers = near.covers
        turn = if (sinceMove < PAUSE) 0 else ((sinceMove - PAUSE) / EACH).toInt() + 1
        val preferred = lastAlbum?.takeIf { turn == 0 && it in covers }
        val wanted = surprise ?: preferred ?: covers[turn % covers.size]
        backdrop.show(
            wanted,
            if (rushing) {
                0.12f
            } else if (turn == 0) {
                0.45f
            } else {
                1.6f
            },
        )
        if (!rushing) {
            covers.getOrNull((turn + 1) % covers.size)?.let { stage.pictures.prepare(Wish.Hero(it)) }
            for (step in listOf(1, -1)) {
                years.getOrNull(index + step)?.let { stage.pictures.prepare(Wish.Hero(it.covers[0])) }
            }
        }
    }

    private fun drawMenu(
        canvas: Canvas,
        dt: Float,
        calm: Float,
    ) {
        val alpha = (if (carousel != null) 0f else phase(landed, 0.2f, 0.9f)) * calm.coerceAtLeast(0f)
        if (alpha <= 0) return
        menu.draw(canvas, ink, Stage.MARGIN, 60f, dt, active = inMenu, alpha = alpha * lerp(0.8f, 1f, menuGlow), size = 32f, gap = 14f)
        ink.line(canvas, offers[menu.chosen].promise, Stage.MARGIN, 186f, 34f, Colours.paper.alpha(menuGlow * alpha), 450)
    }

    private fun drawYears(
        canvas: Canvas,
        at: Float,
        dt: Float,
    ) {
        val strength = lerp(1f, 0.45f, menuGlow) * if (carousel == null) 1f else phase(spin?.time ?: 0f, 1f, 1.8f)
        val base = floor(at).toInt()
        val part = at - base
        val seen = (base - 5)..(base + 22)
        val sizes = seen.associateWith { yearSize(it, at) }

        // The front year's left edge stays on the page's left line while the line glides past.
        var x = LEFT - part * (sizes.getValue(base).second + GAP)
        for (i in base - 1 downTo seen.first) x -= sizes.getValue(i).second + GAP
        for (i in seen) {
            val (grown, width) = sizes.getValue(i)
            if (i in years.indices && x < 1920 && x + width > 0) {
                val fade = strength * lerp(0.72f, 1f, grown) * (1 - phase(x, 1560f, 1900f) * 0.8f)
                yearText(canvas, i, x, grown, Colours.paper.alpha(fade))
                ink.box(
                    canvas,
                    x,
                    BASE + 34,
                    x + width,
                    BASE + lerp(36f, 42f, grown),
                    blend(Colours.faint, Colours.film, if (carousel == null) grown else 0f).alpha(fade),
                )
            }
            x += width + GAP
        }

        val year = years[index]
        val rest = spin == null && abs(position.target - at) < 0.35f
        val summary =
            ink.line(
                canvas,
                year.summary,
                LEFT,
                BASE + 98,
                34f,
                Colours.paper.alpha(
                    strength *
                        if (spin ==
                            null
                        ) {
                            1f
                        } else {
                            0f
                        },
                ),
                450,
            )

        val album = backdrop.album?.takeIf { rest && it in year.albums }
        if (album !== captionAlbum) {
            captionAlpha = approach(captionAlpha, 0f, 14f, dt)
            if (captionAlpha == 0f) captionAlbum = album
        } else {
            captionAlpha = approach(captionAlpha, if (album == null) 0f else 1f, 5f, dt)
        }
        captionAlbum?.let {
            ink.line(canvas, it.title, LEFT, BASE - 318, 54f, Colours.paper.alpha(captionAlpha * strength), 600, room = 1500f)
            ink.line(canvas, it.period, LEFT, BASE - 266, 34f, Colours.paper.alpha(captionAlpha * strength * 0.85f), 450, room = 1500f)
        }
        if (carousel != null || stage.notebook.lastAlbum != null) return
        val hint = phase(age, 5f, 6f) * strength * (1 - menuGlow)
        val room = 1824 - LEFT - summary - 70
        val words = HINTS.firstOrNull { ink.measure(it, 30f, 450) < room } ?: return
        ink.line(canvas, words, 1824f, BASE + 98, 30f, Colours.quiet.alpha(hint), 450, align = 1f)
    }

    /** How far a year has grown, from 0 to 1, and how wide that makes it. */
    private fun yearSize(
        i: Int,
        at: Float,
    ): Pair<Float, Float> {
        val distance = i - at
        val grown = exp(-distance * distance * 3.4f)
        val label = years.getOrNull(i)?.label ?: "0000"
        return grown to ink.measure(label, size(label, grown), 640, lerp(66f, 118f, grown))
    }

    private fun yearText(
        canvas: Canvas,
        i: Int,
        x: Float,
        grown: Float,
        colour: Int,
    ) {
        val label = years[i].label
        ink.line(canvas, label, x, BASE, size(label, grown), colour, 640, lerp(66f, 118f, grown))
    }

    private fun size(
        label: String,
        grown: Float,
    ) = lerp(50f, if (label.length > 4) 150f else 290f, grown)

    override fun key(
        key: Key,
        repeat: Int,
    ): Boolean {
        spin?.let {
            if (it.album == null) {
                pace = HURRY
                stage.sounds?.fade(voice)
            }
            if (it.album != null && key == Key.BACK) cancel()
            return key != Key.BACK || it.album != null
        }
        if (inMenu) return menuKey(key)
        when (key) {
            Key.LEFT, Key.RIGHT -> {
                val next = index + if (key == Key.RIGHT) 1 else -1
                if (next !in years.indices) return false
                index = next
                position.target = next.toFloat()
                sinceMove = 0f
            }

            Key.UP -> {
                inMenu = true
            }

            Key.OK, Key.DOWN -> {
                enter()
            }

            Key.PLAY -> {
                val programme = Programmes.year(years[index])
                if (programme.items.isEmpty()) return false
                stage.open(SlideshowScene(stage, programme))
            }

            Key.BACK -> {
                stage.leave()
            }

            else -> {
                return false
            }
        }
        return true
    }

    private fun menuKey(key: Key): Boolean {
        when (key) {
            Key.LEFT, Key.RIGHT -> return menu.move(key)
            Key.DOWN, Key.BACK -> inMenu = false
            Key.OK, Key.PLAY -> offers[menu.chosen].run()
            else -> return false
        }
        return true
    }

    private fun enter() {
        val album = backdrop.album?.takeIf { it in years[index].albums } ?: years[index].covers.first()
        val next = ShelfScene(stage, Shelves.years(stage.archive), album)
        stage.open(next, next.spotOf(album.hero)?.let { Flight(album.hero, Stage.screen, it, album) })
    }

    companion object {
        /** How long the opening takes. The sound lands at the same time. */
        const val OVERTURE = 2.4f
        private const val HURRY = 6f

        /** How many seconds a surprise waits for its picture. */
        private const val PATIENCE = 4f
        private val HINTS = listOf("Links und rechts durch die Jahre, OK öffnet das Jahr", "OK öffnet das Jahr")
        private const val LEFT = 264f
        private const val BASE = 926f
        private const val GAP = 44f
        private const val PAUSE = 7f
        private const val EACH = 9f
    }
}

fun blend(
    from: Int,
    to: Int,
    t: Float,
) = androidx.core.graphics.ColorUtils
    .blendARGB(from, to, t.coerceIn(0f, 1f))
