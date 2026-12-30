package io.github.davidvornholt.familienarchiv.archive

import io.github.davidvornholt.familienarchiv.item
import org.junit.Assert.assertEquals
import org.junit.Test

class TurnTest {
    private val photo = item(width = 1600, height = 1200, focusX = 0.2f, focusY = 0.1f)

    private fun view(turned: Int) =
        photo.run {
            this.turned = turned
            listOf(width, height, (focusX * 10).toInt(), (focusY * 10).toInt())
        }

    @Test
    fun `a face at the top left moves clockwise with the picture`() {
        assertEquals(listOf(1600, 1200, 2, 1), view(0))
        assertEquals(listOf(1200, 1600, 9, 2), view(90))
        assertEquals(listOf(1600, 1200, 8, 9), view(180))
        assertEquals(listOf(1200, 1600, 1, 8), view(270))
    }
}
