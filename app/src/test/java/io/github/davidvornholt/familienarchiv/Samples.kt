package io.github.davidvornholt.familienarchiv

import io.github.davidvornholt.familienarchiv.archive.Album
import io.github.davidvornholt.familienarchiv.archive.Archive
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import java.io.File

fun item(
    date: String = "2005-03-25",
    kind: Kind = Kind.PHOTO,
    width: Int = 1600,
    height: Int = 1200,
    score: Int = 50,
    slide: Int = 0,
    seconds: Double = 0.0,
    quiet: Boolean = false,
    guess: Boolean = false,
    focusX: Float = 0.5f,
    focusY: Float = 0.5f,
) = Item(
    kind,
    "$date-$score",
    "",
    date,
    "",
    guess,
    "",
    "",
    "",
    quiet,
    slide,
    width,
    height,
    0,
    focusX,
    focusY,
    0f,
    0f,
    0,
    score,
    null,
    seconds,
    null,
    null,
    0,
    emptyList(),
    null,
)

fun album(vararg items: Item) =
    items.minOf { it.date }.let { start ->
        Album("folder-$start", start.take(4).toIntOrNull(), "Album", start, items.maxOf { it.date }, null, 0, null, items.toList())
    }

fun archive(vararg albums: Album) = Archive(File("/stick"), "Muster", albums.toList())
