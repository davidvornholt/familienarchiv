package io.github.davidvornholt.familienarchiv.archive

import java.io.File

/**
 * Finds albums that somebody copied onto the drive after it was prepared, so
 * that a new folder such as `2027/2027-05-01-wanderung` just shows up.
 * Going through all folders of a stick takes a TV seconds, so this runs after the start.
 */
object NewFiles {
    private val photos = setOf("jpg", "jpeg", "png", "webp", "heic")
    private val films = setOf("mp4", "mkv", "mov", "m4v")
    private val dated = Regex("""^(\d{4}(?:-\d{2}){0,2})(?:[-_ ]+(.*))?$""")

    fun complete(archive: Archive): Archive {
        val known = archive.items.mapTo(HashSet()) { it.path.lowercase() }
        val years = archive.root.list { _, name -> name.matches(Regex("""\d{4}""")) }.orEmpty()
        val added =
            years.flatMap { year ->
                val folder = File(archive.root, year)
                folder.list().orEmpty().mapNotNull { album(archive.root, year, File(folder, it), known) }
            }
        if (added.isEmpty()) return archive
        val order = compareBy<Album>({ it.year ?: Int.MAX_VALUE }, { it.start.ifEmpty { "9999" } }, { it.title })
        // Families know albums by where they stand, so the prepared ones keep their order among themselves.
        val merged = archive.albums.toMutableList()
        for (album in added.sortedWith(order)) {
            val at = merged.indexOfFirst { order.compare(it, album) > 0 }
            merged.add(if (at < 0) merged.size else at, album)
        }
        return Archive(archive.root, archive.family, merged)
    }

    private fun album(
        root: File,
        year: String,
        folder: File,
        known: Set<String>,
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
                Item(
                    if (film) Kind.FILM else Kind.PHOTO,
                    "$path/${file.name}",
                    "",
                    date,
                    "",
                    false,
                    "",
                    "",
                    "",
                    false,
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
                    0.0,
                    null,
                    null,
                    0,
                    emptyList(),
                    null,
                )
            }
        return Album(path, year.toInt(), readable(name).ifEmpty { "Neue Bilder" }, date, date, null, 0, null, items)
    }

    /** Folder names have no umlauts or capitals, which only a person can put back, so this changes just the obvious. */
    private fun readable(name: String) =
        name
            .split('-', '_', ' ')
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .replaceFirstChar { it.titlecase() }
}
