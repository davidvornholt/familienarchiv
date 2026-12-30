package io.github.davidvornholt.familienarchiv.archive

import android.media.MediaMetadataRetriever
import java.io.File
import java.time.LocalDate

/**
 * Finds pictures and films that somebody copied onto the drive after it was
 * prepared, so that a new folder such as `2027/2027-05-01-wanderung` just shows up.
 * Going through all folders of a stick takes a TV seconds, so this runs after the start.
 */
object NewFiles {
    private val photos = setOf("jpg", "jpeg", "png", "webp", "heic")
    private val films = setOf("mp4", "mkv", "mov", "m4v")
    private val dated = Regex("""^(\d{4}(?:-\d{2}){0,2})(?:[-_ ]+(.*))?$""")

    /** Files the app doesn't pick by itself. Keep this like `QUIET` in tools/prepare_archive.py. */
    private val solemn =
        Regex(
            "goodbye|abschied|friedhof|grabst|grabpflege|trauer|todes|beerdigung|beisetzung" +
                "|planschbecken|badewanne|verkäufe|verkaeufe|quoka|abrechnung",
            RegexOption.IGNORE_CASE,
        )

    /** Phones and cameras put the moment into the name, such as `IMG_20270501_143000.jpg` or `2027-05-01 14.30.00.jpg`. */
    private val moment = Regex("""(?<!\d)(\d{4})([-_.]?)(\d{2})\2(\d{2})(?!\d)(?:[-_ T]+([01]\d|2[0-3])[-_.:]?([0-5]\d))?""")

    fun complete(
        archive: Archive,
        lengthOf: (File) -> Double = ::measure,
    ): Archive {
        val known = archive.items.mapTo(HashSet()) { it.path.lowercase() }
        val years = archive.root.list { _, name -> name.matches(Regex("""\d{4}""")) }.orEmpty()
        val before = archive.albums.associateBy { it.folder.lowercase() }
        val grown = HashMap<Album, Album>()
        val added = ArrayList<Album>()
        for (year in years) {
            val folder = File(archive.root, year)
            for (name in folder.list().orEmpty()) {
                val old = before["$year/$name".lowercase()]
                val new = album(year, File(folder, name), known, old?.quiet == true, lengthOf) ?: continue
                if (old == null) added += new else grown[old] = merge(old, new)
            }
        }
        if (added.isEmpty() && grown.isEmpty()) return archive
        val order = compareBy<Album>({ it.year ?: Int.MAX_VALUE }, { it.start.ifEmpty { "9999" } }, { it.title })
        // Families know albums by where they stand, so the prepared ones keep their order among themselves.
        val merged = archive.albums.mapTo(ArrayList()) { grown[it] ?: it }
        for (album in added.sortedWith(order)) {
            val at = merged.indexOfFirst { order.compare(it, album) > 0 }
            merged.add(if (at < 0) merged.size else at, album)
        }
        return Archive(archive.root, archive.family, merged)
    }

    /** Puts the new files where their day belongs, and leaves the rest of the album as it was. */
    private fun merge(
        old: Album,
        new: Album,
    ): Album {
        val items = old.items.toMutableList()
        for (item in new.items) {
            val later = items.indexOfFirst { it.date.length == 10 && it.date > item.date }
            items.add(if (item.date.length == 10 && later >= 0) later else items.size, item)
        }
        val days = new.items.map { it.date }.filter { it.length == 10 }
        return Album(
            old.folder,
            old.year,
            old.title,
            if (old.start.isEmpty()) "" else (days + old.start).min(),
            if (old.start.isEmpty()) "" else (days + old.end).max(),
            old.place,
            items.indexOf(old.hero),
            old.heroSlice,
            items,
        ).also { album -> new.items.forEach { it.album = album } }
    }

    private fun album(
        year: String,
        folder: File,
        known: Set<String>,
        quiet: Boolean,
        lengthOf: (File) -> Double,
    ): Album? {
        val path = "$year/${folder.name}"
        val files =
            folder
                .list { _, name -> !name.startsWith(".") && name.substringAfterLast('.').lowercase() in photos + films }
                .orEmpty()
                .filter { "$path/$it".lowercase() !in known }
                .sorted()
                .map { File(folder, it) }
                // A TV takes long to look at a file on the stick, so it only looks at those that are new.
                .filter { it.isFile }
        if (files.isEmpty()) return null
        val (date, name) = dated.matchEntire(folder.name)?.destructured?.let { (d, n) -> d to n } ?: (year to folder.name)
        val items =
            files.map { file ->
                val film = file.extension.lowercase() in films
                val (day, time) = taken(file.name, year)
                Item(
                    if (film) Kind.FILM else Kind.PHOTO,
                    "$path/${file.name}",
                    "",
                    day.ifEmpty { date },
                    time,
                    false,
                    "",
                    "",
                    "",
                    quiet || solemn.containsMatchIn("$path/${file.name}"),
                    0,
                    0,
                    0,
                    0xFF141414.toInt(),
                    0.5f,
                    0.45f,
                    1f,
                    0f,
                    0,
                    0,
                    null,
                    if (film) lengthOf(file) else 0.0,
                    null,
                    null,
                    0,
                    emptyList(),
                    null,
                )
            }
        val inOrder = items.sortedWith(compareBy({ it.date }, { it.time }))
        val days = items.map { it.date }.filter { it.length == 10 }
        val start = if (date.length == 10) date else days.minOrNull() ?: date
        val title = readable(name).ifEmpty { "Neue Bilder" }
        val cover = inOrder.indexOfFirst { !it.quiet }.coerceAtLeast(0)
        return Album(path, year.toInt(), title, start, days.maxOrNull()?.coerceAtLeast(start) ?: start, null, cover, null, inOrder)
    }

    /** The day and time in a file's name. Scans carry the day of the scan, so a day from another year doesn't count. */
    fun taken(
        name: String,
        year: String,
    ): Pair<String, String> {
        for (match in moment.findAll(name)) {
            val (y, _, month, day, hour, minute) = match.destructured
            if (y != year || runCatching { LocalDate.of(y.toInt(), month.toInt(), day.toInt()) }.isFailure) continue
            return "$y-$month-$day" to if (hour.isEmpty()) "" else "$hour:$minute"
        }
        return "" to ""
    }

    /** How long a film is, or 0 if it doesn't say. */
    private fun measure(film: File): Double =
        try {
            MediaMetadataRetriever().use {
                it.setDataSource(film.path)
                (it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0) / 1000.0
            }
        } catch (_: RuntimeException) {
            0.0
        }

    /** Folder names have no umlauts or capitals, which only a person can put back, so this changes just the obvious. */
    private fun readable(name: String) =
        name
            .split('-', '_', ' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replaceFirstChar { it.titlecase() }
}
