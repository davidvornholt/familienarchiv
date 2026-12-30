package io.github.davidvornholt.familienarchiv.scenes

import io.github.davidvornholt.familienarchiv.album
import io.github.davidvornholt.familienarchiv.archive
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import io.github.davidvornholt.familienarchiv.item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ProgrammesTest {
    private val today = LocalDate.of(2026, 12, 30)

    @Test
    fun `distance counts across New Year and leap days`() {
        assertEquals(2, Programmes.distance(LocalDate.of(2003, 1, 1), today))
        assertEquals(2, Programmes.distance(LocalDate.of(2005, 12, 28), today))
        assertEquals(1, Programmes.distance(LocalDate.of(2004, 2, 29), LocalDate.of(2026, 2, 28)))
    }

    @Test
    fun `anniversaries go by the nearest one`() {
        assertEquals(24, Programmes.anniversary(LocalDate.of(2003, 1, 1), today))
        assertEquals(21, Programmes.anniversary(LocalDate.of(2005, 12, 28), today))
    }

    @Test
    fun `looking back needs exact dates and enough pictures`() {
        val real = album(*Array(12) { item("2005-12-30", score = it) })
        assertEquals(12, Programmes.lookBack(archive(real), today)!!.items.size)
        assertNull(Programmes.lookBack(archive(album(*Array(12) { item("2005-12-30", guess = true) })), today))
        assertNull(Programmes.lookBack(archive(album(item("2005-12-30"))), today))
        assertNull(Programmes.lookBack(archive(album(*Array(12) { item("2026-12-30") })), today))
        assertNotNull(Programmes.lookBack(archive(album(*Array(12) { item("2006-01-04") })), today))
    }

    @Test
    fun `the best pictures keep their order and leave quiet ones out`() {
        val items = List(20) { item(score = if (it % 5 == 2) 90 else 10) } + item(score = 100, quiet = true)
        album(*items.toTypedArray())
        val best = Programmes.best(items, 4)
        assertEquals(listOf(2, 7, 12, 17), best.map(items::indexOf))
    }

    private fun plan(
        vararg items: Item,
        films: Boolean = true,
    ) = Slides.plan(Programme("", "", items.toList(), films) { "" to "" }).map { it.size }

    @Test
    fun `two upright pictures of a day share the screen`() {
        val upright = { date: String -> item(date, width = 1200, height = 1600) }
        val items =
            arrayOf(
                upright("2005-03-25"),
                upright("2005-03-25"),
                upright("2005-03-25"),
                item(),
                upright("2005-03-26"),
                upright("2005-03-27"),
            )
        album(*items)
        assertEquals(listOf(2, 1, 1, 1, 1), plan(*items))
        val slides = Array(2) { item(width = 1200, height = 1600, slide = it + 1) }
        album(*slides)
        assertEquals(listOf(1, 1), plan(*slides))
    }

    @Test
    fun `long films only play when there is nothing else`() {
        val long = item(kind = Kind.FILM, seconds = 900.0)
        val short = item(kind = Kind.FILM, seconds = 20.0)
        val photo = item()
        album(long, short, photo)
        assertEquals(2, plan(long, short, photo).size)
        assertEquals(2, plan(long, short).size)
        assertEquals(1, plan(long, short, photo, films = false).size)
    }
}
