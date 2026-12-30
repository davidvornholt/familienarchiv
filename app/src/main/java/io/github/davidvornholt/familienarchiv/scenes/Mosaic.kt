package io.github.davidvornholt.familienarchiv.scenes

import android.graphics.RectF
import kotlin.math.abs

/** Pictures of all shapes in rows that end flush, like bricks. Pure arithmetic, so that it can be tested. */
class Mosaic(
    val rows: List<IntRange>,
    val spots: List<Spot>,
    val chapters: List<Chapter>,
    val height: Float,
) {
    class Spot(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float,
        val row: Int,
    ) {
        val middle get() = left + width / 2
        val bottom get() = top + height
    }

    class Chapter(
        val title: String,
        val subtitle: String,
        val top: Float,
        val first: Int,
    )

    /** What lies above or below [index], measured from [anchor], or null at the end. */
    fun neighbour(
        index: Int,
        rowsAway: Int,
        anchor: Float,
    ): Int? {
        val row = rows.getOrNull(spots[index].row + rowsAway) ?: return null
        return row.minByOrNull { abs(spots[it].middle - anchor) }
    }

    fun spot(
        index: Int,
        into: RectF,
    ) = spots[index].let { into.set(it.left, it.top, it.left + it.width, it.top + it.height) }

    companion object {
        const val CHAPTER = 140f

        fun arrange(
            aspects: List<Float>,
            /** Title and subtitle for every item that starts a chapter. */
            chapterAt: (Int) -> Pair<String, String>?,
            left: Float,
            width: Float,
            rowHeight: Float,
            gap: Float,
        ): Mosaic {
            val rows = ArrayList<IntRange>()
            val spots = ArrayList<Spot>()
            val chapters = ArrayList<Chapter>()
            var y = 0f
            var start = 0
            while (start < aspects.size) {
                chapterAt(start)?.let { (title, subtitle) ->
                    if (start > 0) y += 36f
                    chapters += Chapter(title, subtitle, y, start)
                    y += CHAPTER
                }
                var end = start
                var sum = 0f
                while (end < aspects.size && (end == start || chapterAt(end) == null)) {
                    val shape = aspects[end].coerceIn(0.5f, 3.2f)
                    val gaps = gap * (end - start)
                    val before = if (sum > 0) (width - gaps + gap) / sum else Float.MAX_VALUE
                    val after = (width - gaps) / (sum + shape)
                    if (after < rowHeight && before - rowHeight < rowHeight - after) break
                    sum += shape
                    end++
                    if (after <= rowHeight) break
                }
                val gaps = gap * (end - start - 1)
                // A last row that isn't full keeps the usual height instead of blowing up its pictures.
                val height = minOf((width - gaps) / sum, rowHeight * 1.22f)
                var x = left
                for (index in start until end) {
                    val w = aspects[index].coerceIn(0.5f, 3.2f) * height
                    spots += Spot(x, y, w, height, rows.size)
                    x += w + gap
                }
                rows += start until end
                y += height + gap
                start = end
            }
            return Mosaic(rows, spots, chapters, y)
        }
    }
}
