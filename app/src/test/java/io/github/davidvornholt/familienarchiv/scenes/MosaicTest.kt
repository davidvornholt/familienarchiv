package io.github.davidvornholt.familienarchiv.scenes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MosaicTest {
    private val aspects = List(60) { listOf(1.5f, 1.33f, 0.75f, 0.56f, 4f, 1.78f, 0.2f)[it % 7] }

    private fun arrange(chapterAt: (Int) -> Pair<String, String>? = { null }) = Mosaic.arrange(aspects, chapterAt, 100f, 1700f, 300f, 14f)

    @Test
    fun `every picture has one place, and rows never overlap`() {
        val mosaic = arrange()
        assertEquals(aspects.indices.toList(), mosaic.rows.flatten())
        mosaic.rows.zipWithNext { above, below ->
            assertTrue(mosaic.spots[above.first].bottom <= mosaic.spots[below.first].top)
        }
        assertTrue(mosaic.spots.last().bottom <= mosaic.height)
    }

    @Test
    fun `full rows end flush and no picture leaves the page`() {
        val mosaic = arrange()
        for (row in mosaic.rows.dropLast(1)) assertEquals(1800f, mosaic.spots[row.last].run { left + width }, 0.5f)
        assertTrue(mosaic.spots.all { it.left >= 100f && it.left + it.width <= 1800.5f })
    }

    @Test
    fun `a chapter starts a new row below its heading`() {
        val mosaic = arrange { if (it % 10 == 0) "Tag $it" to "" else null }
        assertEquals(6, mosaic.chapters.size)
        for (chapter in mosaic.chapters) {
            val spot = mosaic.spots[chapter.first]
            assertEquals(100f, spot.left, 0f)
            assertEquals(chapter.top + Mosaic.CHAPTER, spot.top, 0.01f)
        }
    }

    @Test
    fun `up and down go to the nearest picture and stop at the ends`() {
        val mosaic = arrange()
        val below = mosaic.neighbour(0, 1, mosaic.spots[0].middle)!!
        assertEquals(1, mosaic.spots[below].row)
        assertEquals(0, mosaic.spots[mosaic.neighbour(below, -1, mosaic.spots[0].middle)!!].row)
        assertNull(mosaic.neighbour(0, -1, 0f))
        assertNull(mosaic.neighbour(aspects.size - 1, 1, 0f))
    }
}
