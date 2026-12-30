package io.github.davidvornholt.familienarchiv.scenes

import io.github.davidvornholt.familienarchiv.archive.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MapTest {
    private val places =
        listOf(
            Place("Hamburg", 10.0, 53.55),
            Place("Berlin", 13.4, 52.52),
            Place("Kassel", 9.5, 51.31),
            Place("Prag", 14.42, 50.09),
            Place("München", 11.58, 48.14),
            Place("Rom", 12.5, 41.9),
        )

    private fun from(
        name: String,
        up: Boolean,
    ) = neighbour(places, places.indexOfFirst { it.name == name }, up)?.let { places[it].name }

    @Test
    fun `up and down lead to the place one sees there`() {
        assertEquals("Kassel", from("Hamburg", up = false))
        assertEquals("Prag", from("Berlin", up = false))
        assertEquals("Rom", from("München", up = false))
        assertEquals("München", from("Rom", up = true))
    }

    @Test
    fun `a place almost beside is better than none, but not than one straight ahead`() {
        val beside = listOf(Place("Hier", 10.0, 50.0), Place("Daneben", 11.0, 50.05))
        assertEquals(1, neighbour(beside, 0, up = true))
        assertEquals(2, neighbour(beside + Place("Darüber", 10.1, 51.0), 0, up = true))
    }

    @Test
    fun `nothing lies beyond the last place`() {
        assertNull(from("Hamburg", up = true))
        assertNull(from("Rom", up = false))
        assertNull(neighbour(listOf(places[0], Place("Altona", 10.0, 53.55)), 0, up = true))
    }
}
