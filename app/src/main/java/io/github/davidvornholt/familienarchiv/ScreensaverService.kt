package io.github.davidvornholt.familienarchiv

import android.os.Environment
import android.service.dreams.DreamService
import io.github.davidvornholt.familienarchiv.archive.ArchiveFinder
import io.github.davidvornholt.familienarchiv.archive.CatalogReader
import io.github.davidvornholt.familienarchiv.engine.Stage
import io.github.davidvornholt.familienarchiv.scenes.Programmes
import io.github.davidvornholt.familienarchiv.scenes.SlideshowScene
import kotlin.concurrent.thread

/** Shows the family's pictures while nobody uses the TV. */
class ScreensaverService : DreamService() {
    private var stage: Stage? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        val stage = Stage(this, null, null, ::finish).also { this.stage = it }
        setContentView(stage)
        if (!Environment.isExternalStorageManager()) return finish()
        thread {
            val archive =
                runCatching {
                    ArchiveFinder
                        .find(
                            this,
                        ).firstOrNull()
                        ?.let(CatalogReader::read)
                }.getOrNull()?.takeIf { it.pictures.canRead() }
            stage.post {
                if (archive == null || this.stage == null) return@post finish()
                stage.use(archive)
                stage.reset(SlideshowScene(stage, Programmes.mixture(archive), titled = false, asScreensaver = true))
            }
        }
    }

    override fun onDetachedFromWindow() {
        stage?.pictures?.close()
        stage = null
        super.onDetachedFromWindow()
    }
}
