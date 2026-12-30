package io.github.davidvornholt.familienarchiv.archive

import android.content.Context
import androidx.core.content.edit
import java.io.File

/** What the app remembers on the TV: favourites, and where the family stopped. */
class Notebook(
    context: Context,
    family: String,
) {
    // Android takes the name for a file, so it must not contain a slash.
    private val store = context.getSharedPreferences("archiv-${family.replace('/', '-')}", Context.MODE_PRIVATE)
    private val favourites = store.getStringSet("lieblingsbilder", null).orEmpty().toMutableSet()

    fun isFavourite(item: Item) = item.path in favourites

    fun toggleFavourite(item: Item): Boolean {
        val added = favourites.add(item.path) || !favourites.remove(item.path)
        store.edit { putStringSet("lieblingsbilder", favourites.toSet()) }
        return added
    }

    fun favourites(archive: Archive) = archive.items.filter { it.path in favourites }

    /** Turns the pictures that somebody turned on this TV before. */
    fun turnAgain(items: List<Item>) {
        val turns = store.all.filterKeys { it.startsWith(TURN) }
        if (turns.isEmpty()) return
        for (item in items) (turns[TURN + item.path] as? Int)?.let { item.turned = it }
    }

    fun turn(item: Item) {
        item.turned = (item.turned + 90) % 360
        store.edit { if (item.turned == 0) remove(TURN + item.path) else putInt(TURN + item.path, item.turned) }
    }

    var lastAlbum: String?
        get() = store.getString("album", null)
        set(value) = store.edit { putString("album", value) }

    var tempo: Int
        get() = store.getInt("tempo", 1)
        set(value) = store.edit { putInt("tempo", value) }

    /** Whether the app answers the remote with sounds. */
    var sounds: Boolean
        get() = store.getBoolean("toene", true)
        set(value) = store.edit { putBoolean("toene", value) }

    fun lastItem(album: Album) = store.getString("bild-${album.folder}", null)

    fun rememberItem(item: Item) = store.edit { putString("bild-${item.album.folder}", item.path) }

    /** How far a film was watched, in seconds. */
    fun filmPosition(item: Item) = store.getFloat("film-${item.path}", 0f)

    fun rememberFilm(
        item: Item,
        seconds: Double,
        length: Double,
    ) {
        val worthwhile = seconds > 30 && seconds < length - 20
        store.edit { if (worthwhile) putFloat("film-${item.path}", seconds.toFloat()) else remove("film-${item.path}") }
    }

    companion object {
        private const val TURN = "drehung-"

        private fun general(context: Context) = context.getSharedPreferences("app", Context.MODE_PRIVATE)

        /** Remembers which archive the family opened, for the screensaver. */
        fun rememberRoot(
            context: Context,
            root: File,
        ) = general(context).edit { putString("archiv", root.path) }

        /** The archive to show without asking: the only one, or the one that was open last. */
        fun rootFor(
            context: Context,
            found: List<File>,
        ) = found.singleOrNull() ?: general(context).getString("archiv", null).let { last -> found.find { it.path == last } }
    }
}
