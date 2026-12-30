package io.github.davidvornholt.familienarchiv.scenes

import io.github.davidvornholt.familienarchiv.archive.Album
import io.github.davidvornholt.familienarchiv.archive.Archive
import io.github.davidvornholt.familienarchiv.archive.Counts
import io.github.davidvornholt.familienarchiv.archive.Dates
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import io.github.davidvornholt.familienarchiv.archive.Notebook
import io.github.davidvornholt.familienarchiv.archive.YearGroup
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.roundToInt

/** Pictures laid out on one page: an album, all films, or the favourites. */
class Folio(
    val title: String,
    val line: String,
    val items: List<Item>,
    /** Set when the page is one real album, whose large picture then opens it. */
    val album: Album? = null,
    val chapterOf: (Item) -> String,
    val subtitleOf: (Item) -> String = { "" },
) {
    companion object {
        fun of(album: Album): Folio {
            val days =
                album.items
                    .map { it.date }
                    .filter { it.length == 10 }
                    .distinct()
                    .size
            val split = days > 1 && album.items.size > 14
            return Folio(
                album.title,
                listOf(album.period, Counts.of(album.items)).filter { it.isNotEmpty() }.joinToString(" · "),
                album.items,
                album,
                chapterOf = { if (split) Dates.withWeekday(it.date).ifEmpty { "Ohne Datum" } else "" },
                subtitleOf = { it.topic },
            )
        }
    }
}

/** What a slideshow plays. */
class Programme(
    val title: String,
    val line: String,
    val items: List<Item>,
    val withFilms: Boolean = false,
    /** Shows the year as a counter that rolls on, for journeys through time. */
    val rollsYears: Boolean = false,
    /** The caption for a picture. It appears whenever it changes. */
    val captionOf: (Item) -> Pair<String, String>,
)

/** Puts together what the app offers on its own. */
object Programmes {
    private fun Item.presentable() = kind == Kind.PHOTO && !quiet && !album.quiet

    fun album(
        folio: Folio,
        from: Item? = null,
    ): Programme {
        val items = folio.items.filter { it.visual }
        val start = from?.let(items::indexOf)?.coerceAtLeast(0) ?: 0
        return Programme(folio.title, folio.line, items.drop(start) + items.take(start), withFilms = true) {
            if (folio.album == null) it.album.title to Dates.long(it.date) else it.topic to folio.chapterOf(it)
        }
    }

    fun year(group: YearGroup) =
        Programme(group.label, group.summary, group.albums.filterNot { it.quiet }.flatMap { best(it.items, 14) }) {
            it.album.title to it.album.period
        }

    /** The best picture or two of every album, from the first year to the last. */
    fun journey(archive: Archive): Programme? {
        val items =
            archive.albums
                .filter { it.year != null }
                .sortedWith(compareBy({ it.year }, { it.start }))
                .flatMap { album ->
                    best(
                        album.items,
                        if (album.items.size > 100) {
                            3
                        } else if (album.items.size > 20) {
                            2
                        } else {
                            1
                        },
                    )
                }
        val years = items.mapNotNull { it.album.year }
        if (years.isEmpty()) return null
        return Programme("Zeitreise", "${years.min()} bis ${years.max()}", items, rollsYears = true) {
            it.album.title to it.album.period
        }
    }

    /** Pictures from around today's day in earlier years. */
    fun lookBack(
        archive: Archive,
        today: LocalDate,
    ): Programme? {
        val dated = archive.items.filter { it.presentable() && !it.dateIsGuess && it.date.length == 10 }
        for (reach in listOf(1, 3, 7, 14)) {
            val near =
                dated
                    .filter { item -> Dates.parse(item.date)?.let { anniversary(it, today) > 0 && distance(it, today) <= reach } == true }
                    .groupBy { it.date.take(4) }
            if (near.values.sumOf { it.size } < 12) continue
            val items = near.toSortedMap().flatMap { (_, items) -> best(items, 12) }
            return Programme("Rückblick", "Rund um den ${Dates.dayAndMonth(today)}", items) {
                val years = Dates.parse(it.date)?.let { date -> anniversary(date, today) } ?: 0
                "Vor ${Counts.plural(years, "Jahr", "Jahren")}" to "${it.album.title} · ${Dates.long(it.date)}"
            }
        }
        return null
    }

    /** How many years ago something was, counted to the nearest anniversary: New Year's Day 2003 was 24 years ago on 30 December 2026. */
    fun anniversary(
        date: LocalDate,
        today: LocalDate,
    ) = (ChronoUnit.DAYS.between(date, today) / 365.2425).roundToInt()

    /** Days between two dates when only day and month count, across New Year too. */
    fun distance(
        date: LocalDate,
        today: LocalDate,
    ): Long =
        (-1L..1L).minOf { shift ->
            abs(ChronoUnit.DAYS.between(date.withYear(2000).plusYears(shift), today.withYear(2000)))
        }

    /** The best pictures in their original order, without several of the same moment. */
    fun best(
        items: List<Item>,
        count: Int,
    ): List<Item> {
        val candidates = items.filter { it.presentable() }
        if (candidates.size <= count) return candidates
        // One from each stretch of the album, so that the choice tells the whole story.
        val size = candidates.size
        return (0 until count).map { part ->
            candidates.subList(part * size / count, (part + 1) * size / count).maxBy { it.score }
        }
    }

    fun favourites(
        archive: Archive,
        notebook: Notebook,
    ): Folio? {
        val items = notebook.favourites(archive)
        if (items.isEmpty()) return null
        return Folio("Lieblingsbilder", Counts.of(items), items, chapterOf = { it.album.year?.toString() ?: "Ohne Jahr" })
    }

    fun surprise(
        archive: Archive,
        except: Album?,
    ): Album? {
        val fitting = archive.albums.filter { it.items.size >= 8 && it.hero.presentable() }
        return fitting.filter { it !== except }.ifEmpty { fitting }.randomOrNull()
    }

    /** For the screensaver: a new mixture every time, in little stories of a few pictures each. */
    fun mixture(archive: Archive): Programme {
        val items =
            archive.albums
                .filter { !it.quiet && it.items.size > 2 }
                .shuffled()
                .flatMap { best(it.items, 5) }
        return Programme("", "", items) { it.album.title to it.album.period }
    }
}
