package io.github.davidvornholt.familienarchiv.engine

import android.content.Context
import android.net.Uri
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import java.io.File

/** Plays films below the stage, which leaves the area transparent while one runs. */
@androidx.annotation.OptIn(UnstableApi::class)
class Cinema(
    private val context: Context,
    private val screen: SurfaceView,
) {
    private var player: ExoPlayer? = null
    private var shape = 16f / 9

    /** True as soon as the first picture of the film is on the screen. */
    var rolling = false
        private set
    var ended = false
        private set
    var failed = false
        private set
    var onChange: () -> Unit = {}

    val position get() = (player?.currentPosition ?: 0) / 1000.0
    val duration get() = player?.duration?.takeIf { it != C.TIME_UNSET }?.let { it / 1000.0 } ?: 0.0
    val playing get() = player?.playWhenReady == true && !ended && !failed
    val active get() = player != null

    fun play(
        file: File,
        from: Double = 0.0,
        picture: Boolean = true,
    ) {
        stop()
        val player =
            ExoPlayer
                .Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                        .build(),
                    true,
                ).setSeekParameters(SeekParameters(TOLERANCE, TOLERANCE))
                .build()
        this.player = player
        player.addListener(
            object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    rolling = true
                    onChange()
                }

                override fun onPlaybackStateChanged(state: Int) {
                    ended = state == Player.STATE_ENDED
                    onChange()
                }

                override fun onPlayerError(error: PlaybackException) {
                    failed = true
                    onChange()
                }

                override fun onVideoSizeChanged(size: VideoSize) {
                    if (size.height > 0) {
                        shape = size.width * size.pixelWidthHeightRatio / size.height
                        fit()
                    }
                }
            },
        )
        if (picture) {
            fit()
            screen.visibility = View.VISIBLE
            player.setVideoSurfaceView(screen)
        }
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(file)), (from * 1000).toLong())
        player.prepare()
        player.play()
    }

    private fun fit() {
        val parent = screen.parent as? View ?: return
        if (parent.width == 0) return
        val wide = shape > parent.width.toFloat() / parent.height
        val width = if (wide) parent.width else (parent.height * shape).toInt()
        val height = if (wide) (parent.width / shape).toInt() else parent.height
        screen.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.CENTER)
    }

    fun pause() {
        player?.pause()
    }

    fun resume() {
        recover()
        if (ended) player?.seekTo(0)
        player?.play()
    }

    /** Tries again after an error. In standby, a TV may take the decoder away from a paused film. */
    fun recover() {
        if (!failed) return
        failed = false
        player?.prepare()
    }

    fun seek(seconds: Double) {
        player?.seekTo((seconds * 1000).toLong())
    }

    fun stop() {
        player?.release()
        player = null
        rolling = false
        ended = false
        failed = false
        screen.visibility = View.GONE
    }

    private companion object {
        /** How far a jump may miss its spot, in microseconds, because landing on a whole picture is quicker. */
        const val TOLERANCE = 1_500_000L
    }
}
