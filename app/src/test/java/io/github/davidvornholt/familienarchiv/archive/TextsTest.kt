package io.github.davidvornholt.familienarchiv.archive

import io.github.davidvornholt.familienarchiv.item
import org.junit.Assert.assertEquals
import org.junit.Test

class TextsTest {
    @Test
    fun `years in a row are drawn together`() {
        assertEquals("1998, 2004 bis 2009, 2012, 2013", Dates.years(listOf(1998, 2004, 2005, 2006, 2007, 2008, 2009, 2012, 2013)))
        assertEquals("2006", Dates.years(listOf(2006)))
        assertEquals("1970 bis 2000", Dates.years((1970..2000 step 2).toList()))
    }

    @Test
    fun `dates are as exact as what is known`() {
        assertEquals("1952", Dates.long("1952"))
        assertEquals("März 1934", Dates.long("1934-03"))
        assertEquals("8. Juli 2021", Dates.long("2021-07-08"))
        assertEquals("Donnerstag, 8. Juli 2021", Dates.withWeekday("2021-07-08"))
        assertEquals("März 1934", Dates.withWeekday("1934-03"))
        assertEquals("", Dates.long(""))
    }

    @Test
    fun `a range names shared months and years once`() {
        assertEquals("8. bis 31. Juli 2021", Dates.range("2021-07-08", "2021-07-31"))
        assertEquals("17. Januar bis 24. Dezember 2020", Dates.range("2020-01-17", "2020-12-24"))
        assertEquals("28. Dezember 2004 bis 2. Januar 2005", Dates.range("2004-12-28", "2005-01-02"))
        assertEquals("8. Juli 2021", Dates.range("2021-07-08", "2021-07-08"))
        assertEquals("Oktober bis Dezember 2006", Dates.range("2006-10", "2006-12"))
        assertEquals("Etwa 1976", Dates.range("1976", "1976-12", guess = true))
        assertEquals("", Dates.range("", "", guess = true))
    }

    @Test
    fun `counts read like German`() {
        assertEquals("17.536", Counts.number(17536))
        assertEquals("536", Counts.number(536))
        assertEquals("1 Album · 2 Fotos · 1 Film", Counts.of(listOf(item(), item(), item(kind = Kind.FILM)), albums = 1))
    }

    @Test
    fun `clock times grow with the film`() {
        assertEquals("0:09", Counts.clock(9.7))
        assertEquals("27:16", Counts.clock(1636.0))
        assertEquals("1:02:05", Counts.clock(3725.0))
        assertEquals("0:00", Counts.clock(-1.0))
    }
}
