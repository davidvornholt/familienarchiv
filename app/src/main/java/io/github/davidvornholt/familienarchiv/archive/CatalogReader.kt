package io.github.davidvornholt.familienarchiv.archive

import android.util.JsonReader
import android.util.JsonToken
import java.io.DataInputStream
import java.io.File
import java.io.Reader

/** Reads `katalog.json`, which tools/prepare_archive.py writes. Both sides must agree on the order of the fields. */
class CatalogReader private constructor(
    /** How large `bilder.bin` is, and the mark at its start. */
    private val packed: Long,
    private val mark: String,
) {
    /** False when copying stopped halfway, so that `bilder.bin` doesn't belong to this catalog. The app then shows the originals. */
    private var previews = true

    private fun read(
        root: File,
        source: Reader,
    ): Archive =
        JsonReader(source).run {
            var family = ""
            val places = HashMap<String, Place>()
            var rank = 0
            var albums = emptyList<Album>()
            beginObject()
            while (hasNext()) {
                when (nextName()) {
                    "format" -> nextInt().let { check(it == FORMAT) { "Der Stick braucht eine neuere App (Format $it)." } }
                    "familie" -> family = nextString()
                    "groesse" -> previews = (nextLong() == packed) && previews
                    "stand" -> previews = (nextString() == mark) && previews
                    "orte" -> list { place(rank++) }.associateByTo(places) { it.name }
                    "alben" -> albums = list { album(places) }
                    else -> skipValue()
                }
            }
            endObject()
            Archive(root, family, albums.filter { it.items.isNotEmpty() })
        }

    private fun <T> JsonReader.list(read: JsonReader.() -> T): List<T> {
        val result = ArrayList<T>()
        beginArray()
        while (hasNext()) result += read()
        endArray()
        return result
    }

    private fun JsonReader.place(rank: Int): Place {
        beginArray()
        return Place(nextString(), nextDouble(), nextDouble(), if (hasNext()) nextString() else "", rank).also { endArray() }
    }

    private fun JsonReader.slice() = Slice(nextLong(), nextInt()).takeIf { previews && it.length > 0 }

    private fun JsonReader.album(places: Map<String, Place>): Album {
        beginArray()
        val folder = nextString()
        return Album(
            folder = folder,
            year = nextString().toIntOrNull(),
            title = nextString(),
            start = nextString(),
            end = nextString(),
            place = places[nextString()],
            heroIndex = nextInt(),
            heroSlice = slice(),
            items = list { item(folder, places) },
        ).also { endArray() }
    }

    private fun JsonReader.item(
        folder: String,
        places: Map<String, Place>,
    ): Item {
        beginArray()
        val kind = Kind.entries[nextInt()]
        val path = nextString().let { if (it.startsWith("/")) it.drop(1) else "$folder/$it" }
        val title = nextString()
        val date = nextString()
        val time = nextString()
        val guess = nextInt() == 1
        val topic = nextString()
        val text = nextString()
        val camera = nextString()
        val quiet = nextInt() == 1
        val slide = nextInt()
        val width = nextInt()
        val height = nextInt()
        val ambient = nextInt() or (0xFF shl 24)
        val focusX = nextInt() / 100f
        val focusY = nextInt() / 100f
        val faceTop = nextInt() / 100f
        val faceBottom = nextInt() / 100f
        val faces = nextInt()
        val score = nextInt()
        val thumb = slice()
        val seconds = nextDouble()
        var step = 1.0
        var frames = emptyList<Slice>()
        var levels: IntArray? = null
        var place: Place? = null
        var pages = 0
        var lies = 0
        var pageTexts = emptyList<String>()
        if (peek() == JsonToken.BEGIN_OBJECT) {
            beginObject()
            while (hasNext()) {
                when (nextName()) {
                    "schritt" -> step = nextDouble()
                    "bilder" -> frames = frames()
                    "pegel" -> levels = list { nextInt() }.toIntArray()
                    "seiten" -> pages = nextInt()
                    "drehung" -> lies = nextInt()
                    "ort" -> place = places[nextString()]
                    "texte" -> pageTexts = list { nextString() }
                    else -> skipValue()
                }
            }
            endObject()
        }
        endArray()
        return Item(
            kind,
            path,
            title,
            date,
            time,
            guess,
            topic,
            text,
            camera,
            quiet,
            slide,
            width,
            height,
            ambient,
            focusX,
            focusY,
            faceTop,
            faceBottom,
            faces,
            score,
            thumb,
            seconds,
            FilmStrip(step, frames).takeIf { frames.isNotEmpty() },
            levels,
            pages,
            pageTexts,
            place,
            lies,
        )
    }

    private fun JsonReader.frames(): List<Slice> {
        beginArray()
        var at = nextLong()
        val frames = list { nextInt() }.map { length -> Slice(at, length).also { at += length } }
        endArray()
        return if (previews) frames else emptyList()
    }

    companion object {
        private const val FORMAT = 1

        fun read(root: File): Archive =
            Archive.catalog(root).bufferedReader().use {
                val pack = Archive.pictures(root)
                CatalogReader(pack.length(), mark(pack)).read(root, it)
            }

        /** The first bytes of `bilder.bin`, which name the catalog it belongs to. */
        private fun mark(pack: File) =
            runCatching {
                val bytes = ByteArray(MARK)
                DataInputStream(pack.inputStream()).use { it.readFully(bytes) }
                bytes.joinToString("") { "%02x".format(it) }
            }.getOrDefault("")

        private const val MARK = 16
    }
}
