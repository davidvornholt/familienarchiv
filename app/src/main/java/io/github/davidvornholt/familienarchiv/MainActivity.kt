package io.github.davidvornholt.familienarchiv

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.FrameLayout.LayoutParams.MATCH_PARENT
import android.window.OnBackInvokedDispatcher
import androidx.core.net.toUri
import io.github.davidvornholt.familienarchiv.archive.Archive
import io.github.davidvornholt.familienarchiv.archive.ArchiveFinder
import io.github.davidvornholt.familienarchiv.archive.CatalogReader
import io.github.davidvornholt.familienarchiv.archive.NewFiles
import io.github.davidvornholt.familienarchiv.archive.Notebook
import io.github.davidvornholt.familienarchiv.engine.Cinema
import io.github.davidvornholt.familienarchiv.engine.Colours
import io.github.davidvornholt.familienarchiv.engine.Key
import io.github.davidvornholt.familienarchiv.engine.Sounds
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.scenes.Carousel
import io.github.davidvornholt.familienarchiv.scenes.HomeScene
import io.github.davidvornholt.familienarchiv.scenes.LoadingScene
import io.github.davidvornholt.familienarchiv.scenes.NoteScene
import java.io.File
import java.io.RandomAccessFile
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var stage: Stage
    private lateinit var cinema: Cinema
    private lateinit var sounds: Sounds
    private var archive: Archive? = null
    private var searching = false

    /** Set when a drive came or went during a search, whose result may then be out of date. */
    private var again = false

    /** An archive whose files are open for reading. */
    private class Opened(
        val archive: Archive,
        val pack: RandomAccessFile?,
    )

    private val drives =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                val open = archive
                if (intent.action == Intent.ACTION_MEDIA_EJECT) {
                    val drive = intent.data?.path ?: return
                    // A search may just have opened files on it.
                    if (searching) again = true
                    if (open?.root?.startsWith(drive) == true) letGo()
                } else if (open == null || !open.present) {
                    if (open != null) letGo()
                    look()
                }
            }
        }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val screen = SurfaceView(this).apply { visibility = View.GONE }
        cinema = Cinema(this, screen)
        sounds = Sounds(this)
        stage = Stage(this, cinema, sounds, ::finish)
        cinema.onChange = stage::invalidate
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Colours.night)
                addView(screen, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(stage, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            },
        )
        stage.requestFocus()
        stage.reset(LoadingScene(stage), atOnce = true)
        // The loading scene shows the same logo in the same place, so nothing has to fade.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) splashScreen.setOnExitAnimationListener { it.remove() }
        window.setDecorFitsSystemWindows(false)
        window.insetsController?.apply {
            hide(WindowInsets.Type.systemBars())
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { stage.press(Key.BACK, 0) }
        }
        registerReceiver(
            drives,
            IntentFilter().apply {
                addAction(Intent.ACTION_MEDIA_MOUNTED)
                addAction(Intent.ACTION_MEDIA_EJECT)
                addAction(Intent.ACTION_MEDIA_UNMOUNTED)
                addAction(Intent.ACTION_MEDIA_REMOVED)
                addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
                addAction(Intent.ACTION_MEDIA_UNMOUNTABLE)
                addDataScheme("file")
            },
        )
    }

    override fun onStart() {
        super.onStart()
        if (archive == null) return look()
        cinema.recover()
        stage.top?.returned()
        stage.invalidate()
    }

    override fun onStop() {
        stage.top?.left()
        // A film must not keep talking behind another app.
        cinema.pause()
        stage.pictures.shrink()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        stage.pictures.shrink()
        stage.invalidate()
    }

    override fun onDestroy() {
        unregisterReceiver(drives)
        cinema.stop()
        sounds.close()
        stage.pictures.close()
        super.onDestroy()
    }

    private fun look() {
        if (!Environment.isExternalStorageManager()) {
            stage.reset(
                NoteScene(
                    stage,
                    "Die App braucht einmal deine Erlaubnis",
                    "Die Bilder liegen auf dem USB-Stick. Damit die App sie lesen darf, " +
                        if (accessPages().any(::exists)) {
                            "schalte auf der nächsten Seite „Zugriff auf alle Dateien“ ein und drücke dann auf Zurück."
                        } else {
                            "öffne in den Einstellungen „Apps“, dann „Spezieller App-Zugriff“ und „Zugriff auf alle Dateien“. " +
                                "Schalte dort das Familienarchiv ein."
                        },
                    choices = listOf("Zur Einstellung" to ::askForAccess),
                ),
            )
            return
        }
        open { ArchiveFinder.find(this) }
    }

    /** Opens the only archive that [search] finds. */
    private fun open(search: () -> List<File>) {
        if (searching) {
            again = true
            return
        }
        searching = true
        thread(name = "suche") {
            val found = search()
            val open = found.singleOrNull()?.let(::read)
            runOnUiThread {
                searching = false
                if (isDestroyed || again) open?.pack?.close()
                when {
                    isDestroyed -> {
                        Unit
                    }

                    again -> {
                        again = false
                        look()
                    }

                    open != null -> {
                        show(open)
                    }

                    found.size > 1 -> {
                        choose(found)
                    }

                    else -> {
                        wait(broken = found.isNotEmpty())
                    }
                }
            }
        }
    }

    private fun read(root: File): Opened? =
        try {
            val archive = CatalogReader.read(root)
            // Without the previews the app is slower, but it shows the originals.
            val pack = runCatching { RandomAccessFile(Archive.pictures(root), "r") }.getOrNull()
            if (archive.albums.isEmpty()) null.also { pack?.close() } else Opened(archive, pack)
        } catch (error: Exception) {
            Log.e("Familienarchiv", "Could not read the catalog", error)
            null
        }

    /** Closes the archive, whose drive is about to go or already gone. */
    private fun letGo() {
        archive = null
        wait(broken = false, drive = ArchiveFinder.Drive.NONE)
        cinema.stop()
        stage.pictures.release()
    }

    private fun show(opened: Opened) {
        val open = opened.archive
        archive = open
        stage.use(open, opened.pack)
        Notebook.rememberRoot(this, open.root)
        val loading = stage.top as? LoadingScene
        // Built in the background, so that the logo doesn't stop turning.
        thread(name = "start") {
            val home = HomeScene(stage, loading?.carousel ?: Carousel(stage, seen = false))
            runOnUiThread {
                if (archive !== open || isDestroyed) return@runOnUiThread
                stage.reset(home, atOnce = loading != null)
                stage.postDelayed({ thread(name = "neues") { lookForNewFiles(open) } }, 6000)
            }
        }
    }

    private fun lookForNewFiles(open: Archive) {
        val complete = NewFiles.complete(open)
        if (complete === open || archive !== open) return
        val before = open.items.toHashSet()
        stage.notebook.turnAgain(complete.items.filterNot { it in before })
        // Built here as well, because that takes a TV long enough to make the picture stop.
        val home = HomeScene(stage, archive = complete)
        runOnUiThread { take(complete, open, home) }
    }

    /** Puts the archive with the new files in place of the one before, once the family is on the start page anyway. */
    private fun take(
        complete: Archive,
        before: Archive,
        home: HomeScene,
    ) {
        if (archive !== before || isDestroyed) return
        val shown = stage.top as? HomeScene
        if (shown?.resting != true || stage.changing) {
            stage.postDelayed({ take(complete, before, home) }, 500)
            return
        }
        archive = complete
        stage.extend(complete)
        stage.reset(home, atOnce = true)
        home.follow(shown)
    }

    private fun choose(found: List<File>) {
        val choices =
            found.map { root ->
                root.name.replaceFirstChar { it.titlecase() } to {
                    stage.reset(LoadingScene(stage))
                    open { listOf(root) }
                }
            }
        stage.reset(NoteScene(stage, "Welches Archiv?", "Am Fernseher steckt mehr als eines.", choices = choices))
    }

    private fun wait(
        broken: Boolean,
        drive: ArchiveFinder.Drive = ArchiveFinder.drive(this),
    ) {
        val (title, text) =
            when {
                broken || drive == ArchiveFinder.Drive.UNREADABLE -> {
                    "Der Stick lässt sich nicht lesen" to
                        "Zieh ihn kurz heraus und steck ihn wieder ein. Hilft das nicht, muss er am Computer neu bespielt werden."
                }

                drive == ArchiveFinder.Drive.READABLE -> {
                    "Auf diesem Stick ist kein Familienarchiv" to
                        "Steck den Stick mit den Familienbildern ein. Dann geht es von allein weiter."
                }

                else -> {
                    "Bitte den USB-Stick einstecken" to
                        "Sobald er steckt, geht es von allein weiter. Fragt der Fernseher, ob er ihn formatieren soll, wähle immer Nein."
                }
            }
        if ((stage.top as? NoteScene)?.title == title) return
        stage.reset(NoteScene(stage, title, text, waiting = true, choices = listOf("Noch einmal suchen" to ::look)))
    }

    /** The pages where file access is granted. Not every TV has them. */
    private fun accessPages() =
        listOf(
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, "package:$packageName".toUri()),
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
        )

    private fun exists(page: Intent) = page.resolveActivity(packageManager) != null

    private fun askForAccess() {
        for (page in accessPages() + Intent(Settings.ACTION_SETTINGS)) {
            try {
                return startActivity(page)
            } catch (_: ActivityNotFoundException) {
                continue
            }
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = keyFor(event.keyCode) ?: return super.dispatchKeyEvent(event)
        // From Android 13 on, the callback above hears the back button instead.
        if (event.keyCode == KeyEvent.KEYCODE_BACK &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            return super.dispatchKeyEvent(event)
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        // Holding a button down should move, but never choose twice.
        val once = key == Key.OK || key == Key.BACK || key == Key.PLAY
        if (once && event.repeatCount > 0) return true
        stage.press(key, event.repeatCount)
        return true
    }

    private fun keyFor(code: Int) =
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Key.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> Key.RIGHT
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> Key.UP
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> Key.DOWN
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> Key.OK
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> Key.BACK
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_SPACE -> Key.PLAY
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> Key.REWIND
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_NEXT -> Key.FORWARD
            else -> null
        }
}
