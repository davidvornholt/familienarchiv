package io.github.davidvornholt.familienarchiv.archive

import io.github.davidvornholt.familienarchiv.item
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class NewFilesTest {
    @get:Rule
    val stick = TemporaryFolder()

    private val prepared = listOf("2005-03-25", "2005-03-27").map { item(it) }
    private val album =
        Album("2005/2005-03-ostern", 2005, "Ostern", "2005-03-25", "2005-03-27", null, 1, null, prepared)
    private val archive get() = Archive(stick.root, "Muster", listOf(album))

    private fun copy(path: String) = File(stick.root, path).apply { parentFile!!.mkdirs() }.writeText("")

    private fun complete() = NewFiles.complete(archive) { 12.0 }

    @Test
    fun `without new files the archive stays`() {
        copy("2005/2005-03-ostern/notiz.txt")
        val before = archive
        assertSame(before, NewFiles.complete(before) { 0.0 })
    }

    @Test
    fun `a new folder becomes an album with dates from the file names`() {
        copy("2027/2027-05-01-wanderung/PXL_20270502_091500.jpg")
        copy("2027/2027-05-01-wanderung/gipfel.jpg")
        copy("2027/2027-05-01-wanderung/film.mp4")
        val new = complete().albums.last()
        assertEquals("Wanderung", new.title)
        assertEquals("1. bis 2. Mai 2027", new.period)
        assertEquals(listOf("2027-05-01", "2027-05-01", "2027-05-02"), new.items.map { it.date })
        assertEquals("09:15", new.items.last().time)
        assertEquals(12.0, new.items.single { it.kind == Kind.FILM }.seconds, 0.0)
    }

    @Test
    fun `new files join their album on their day`() {
        copy("2005/2005-03-ostern/IMG_20050326_120000.jpg")
        copy("2005/2005-03-ostern/scan-2019-01-01.jpg")
        val complete = complete()
        val grown = complete.albums.single()
        assertEquals("Ostern", grown.title)
        assertEquals(listOf("2005-03-25", "2005-03-26", "2005-03-27", "2005-03"), grown.items.map { it.date })
        assertSame(prepared[1], grown.hero)
        assertSame("still on the screen", album, prepared[0].album)
        assertSame(grown, grown.items[1].album)
        complete.claim()
        assertSame(grown, prepared[0].album)
    }

    @Test
    fun `a quiet picture never becomes the cover of a new album`() {
        copy("2027/2027-05-01-garten/01-badewanne.jpg")
        copy("2027/2027-05-01-garten/02.jpg")
        copy("2027/2027-06-01-verkaeufe/01.jpg")
        val (garden, sales) = complete().albums.drop(1)
        assertEquals("2027/2027-05-01-garten/02.jpg", garden.hero.path)
        assertEquals(true, sales.quiet)
    }

    @Test
    fun `days in file names are read in the usual forms`() {
        assertEquals("2027-05-01" to "14:30", NewFiles.taken("2027-05-01 14.30.00.jpg", "2027"))
        assertEquals("2027-05-01" to "", NewFiles.taken("IMG-20270501-WA0001.jpg", "2027"))
        assertEquals("" to "", NewFiles.taken("20271301_120000.jpg", "2027"))
        assertEquals("" to "", NewFiles.taken("DSC_20270.jpg", "2027"))
    }
}
