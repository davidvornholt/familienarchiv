package io.github.davidvornholt.familienarchiv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.service.dreams.DreamService
import io.github.davidvornholt.familienarchiv.archive.Archive
import io.github.davidvornholt.familienarchiv.archive.ArchiveFinder
import io.github.davidvornholt.familienarchiv.archive.CatalogReader
import io.github.davidvornholt.familienarchiv.archive.Notebook
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.scenes.Programmes
import io.github.davidvornholt.familienarchiv.scenes.SlideshowScene
import java.io.RandomAccessFile
import kotlin.concurrent.thread

/** Shows the family's pictures while nobody uses the TV. */
class ScreensaverService : DreamService() {
    private var stage: Stage? = null
    private var ejected = false
    private val drives =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                // Android ends apps that hold on to a drive that is being unplugged.
                ejected = true
                stage?.pictures?.release()
                finish()
            }
        }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        val stage = Stage(this, null, null, ::finish).also { this.stage = it }
        setContentView(stage)
        registerReceiver(
            drives,
            IntentFilter().apply {
                addAction(Intent.ACTION_MEDIA_EJECT)
                addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
                addDataScheme("file")
            },
        )
        if (!Environment.isExternalStorageManager()) return finish()
        thread {
            val root = Notebook.rootFor(this, ArchiveFinder.find(this))
            val archive = runCatching { root?.let(CatalogReader::read) }.getOrNull()
            val pack = runCatching { RandomAccessFile(Archive.pictures(root!!), "r") }.getOrNull()
            // Not through the stage, which drops what comes after it has left the window.
            Handler(Looper.getMainLooper()).post {
                if (archive == null || ejected || this.stage == null) {
                    pack?.close()
                    return@post finish()
                }
                stage.use(archive, pack)
                stage.reset(SlideshowScene(stage, Programmes.mixture(archive), titled = false, asScreensaver = true))
            }
        }
    }

    override fun onDetachedFromWindow() {
        unregisterReceiver(drives)
        stage?.pictures?.close()
        stage = null
        super.onDetachedFromWindow()
    }
}
