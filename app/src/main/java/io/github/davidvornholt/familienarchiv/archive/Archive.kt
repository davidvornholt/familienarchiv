package io.github.davidvornholt.familienarchiv.archive

import java.io.File

enum class Kind { PHOTO, FILM, SOUND, DOCUMENT }

/** A piece of `bilder.bin`. */
data class Slice(
    val at: Long,
    val length: Int,
)

/** Small pictures taken from a film at regular intervals, for finding a spot in it. */
class FilmStrip(
    val step: Double,
    val frames: List<Slice>,
) {
    fun indexAt(seconds: Double) = (seconds / step).toInt().coerceIn(0, frames.size - 1)
}

class Item(
    val kind: Kind,
    /** Relative to the archive's folder. */
    val path: String,
    /** Empty when the album's title already says it all. */
    val title: String,
    /** `2005`, `2005-03` or `2005-03-25`; empty when nobody knows. */
    val date: String,
    val time: String,
    val dateIsGuess: Boolean,
    /** What the pictures of that day show. */
    val topic: String,
    val text: String,
    val camera: String,
    /** True when the app must not pick this by itself. */
    val quiet: Boolean,
    /** The number on the slide mount, or 0. */
    val slide: Int,
    private val wide: Int,
    private val high: Int,
    val ambient: Int,
    private val lookX: Float,
    private val lookY: Float,
    private val facesFrom: Float,
    private val facesTo: Float,
    val faces: Int,
    val score: Int,
    val thumb: Slice?,
    val seconds: Double,
    val strip: FilmStrip?,
    val levels: IntArray?,
    val pages: Int,
    val pageTexts: List<String>,
    /** Only for a film whose album covers more than one place. */
    val place: Place?,
    /** Degrees clockwise by which the file has to be turned. The prepared previews already are. */
    val lies: Int = 0,
) {
    lateinit var album: Album
    val free get() = !::album.isInitialized

    /** Degrees clockwise by which the family turned the picture on the TV, on top of [lies]. */
    @Volatile var turned = 0

    val width get() = if (turned % 180 == 0) wide else high
    val height get() = if (turned % 180 == 0) high else wide

    /** The point to keep in view when a picture is cropped. */
    val focusX get() = listOf(lookX, 1 - lookY, 1 - lookX, lookY)[turned / 90]
    val focusY get() = listOf(lookY, lookX, 1 - lookY, 1 - lookX)[turned / 90]

    /** The part of the height that faces take up, which nobody knows for a picture turned on the TV. */
    val faceTop get() = if (turned == 0) facesFrom else 1f
    val faceBottom get() = if (turned == 0) facesTo else 0f

    val aspect get() = if (width > 0 && height > 0) width.toFloat() / height else 1.4f
    val portrait get() = aspect < 0.95f
    val visual get() = kind == Kind.PHOTO || kind == Kind.FILM
    val caption get() = title.ifEmpty { topic }
}

class Album(
    val folder: String,
    val year: Int?,
    val title: String,
    val start: String,
    val end: String,
    val place: Place?,
    heroIndex: Int,
    val heroSlice: Slice?,
    val items: List<Item>,
) {
    init {
        items.forEach { if (it.free) it.album = this }
    }

    /** Takes over the items of the album that this one replaces, which may be on the screen until then. */
    fun claim() = items.forEach { it.album = this }

    val hero = items[heroIndex.coerceIn(items.indices)]
    val quiet = items.count { it.quiet } > items.size / 2
    val period = Dates.range(start, end, items.any { it.dateIsGuess })
}

data class Place(
    val name: String,
    val lon: Double,
    val lat: Double,
    /** The part of the world it belongs to, such as `Italien`. Empty in catalogs from before there were any. */
    val region: String = "",
    /** Its turn on the map. */
    val rank: Int = 0,
)

/** A place on the map, with what the family brought home from there. */
class Destination(
    val place: Place,
    val albums: List<Album>,
    val films: List<Item>,
) {
    val years = (albums.mapNotNull { it.year } + films.mapNotNull { it.date.take(4).toIntOrNull() }).distinct().sorted()
    val coverAlbum = albums.maxWithOrNull(compareBy({ !it.hero.quiet }, { it.hero.score }))
    val cover: Item = coverAlbum?.hero ?: films.first()
    val summary = Counts.of(albums.flatMap { it.items } + films)
}

class YearGroup(
    val year: Int?,
    val albums: List<Album>,
) {
    val label = year?.toString() ?: "Ohne Jahr"
    val summary = Counts.of(albums.flatMap { it.items }, albums.size)
    val size = albums.sumOf { it.items.size }

    /** The albums whose picture may stand for the year, the best first. */
    val covers =
        (albums.filterNot { it.quiet || it.hero.quiet }.ifEmpty { albums })
            .sortedByDescending { it.hero.score + if (it.hero.portrait) 0 else 30 }
}

class Archive(
    val root: File,
    val family: String,
    val albums: List<Album>,
) {
    val years =
        albums
            .groupBy { it.year }
            .map { (year, albums) -> YearGroup(year, albums) }
            .sortedBy { it.year ?: Int.MAX_VALUE }
    val items = albums.flatMap { it.items }
    val films = items.filter { it.kind == Kind.FILM }

    /** Every place, region by region from home to far away. */
    val destinations: List<Destination> =
        (albums.mapNotNull { it.place } + films.mapNotNull { it.place })
            .distinct()
            .map { place -> Destination(place, albums.filter { it.place == place }, films.filter { it.place == place }) }
            .sortedBy { it.place.rank }

    /** Whether the drive is still there. */
    val present get() = catalog(root).canRead()

    fun claim() = albums.forEach { it.claim() }

    fun file(item: Item) = File(root, item.path)

    companion object {
        const val FOLDER = "fernseher"

        fun catalog(root: File) = File(root, "$FOLDER/katalog.json")

        fun pictures(root: File) = File(root, "$FOLDER/bilder.bin")
    }
}
