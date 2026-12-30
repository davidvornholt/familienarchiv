package io.github.davidvornholt.familienarchiv.engine

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** What the app sounds like. The files in assets/klang come from tools/build_sounds.py. */
enum class Tone(
    vararg val files: String,
) {
    OVERTURE("auftakt"),
    SURPRISE("ueberraschung"),
    MOVE("blatt-1", "blatt-2", "blatt-3", "blatt-4"),
    OPEN("auf"),
    CLOSE("zu"),
    EDGE("rand"),
    HEART("herz"),
    SLIDE("dia"),
    FLIGHT("flug"),
    TURN("dreh"),
}

/** Plays short sounds on top of whatever else is running. */
class Sounds(
    private val context: Context,
) {
    private val pool =
        SoundPool
            .Builder()
            .setMaxStreams(6)
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            ).build()
    private val loaded = Tone.entries.associateWith { tone -> tone.files.map { load("klang/$it.ogg") } }
    private val last = HashMap<Tone, Long>()
    private var turn = 0
    private val later = Handler(Looper.getMainLooper())

    var on = true

    /** Rises with every sound, so that the stage knows whether a scene already made one. */
    var played = 0
        private set

    private fun load(path: String) = context.assets.openFd(path).use { pool.load(it, 1) }

    /** Returns the running sound, for [fade]. A sound that repeats too fast is left out. */
    fun play(
        tone: Tone,
        volume: Float = 1f,
        rate: Float = 1f,
    ): Int {
        played++
        val now = SystemClock.uptimeMillis()
        if (!on || now - (last[tone] ?: 0) < SHORTEST_GAP) return 0
        last[tone] = now
        val files = loaded.getValue(tone)
        turn++
        return pool.play(files[turn % files.size], volume, volume, 1, 0, rate)
    }

    /** Lets a running sound fade away, because one that stops at once would click. */
    fun fade(stream: Int) {
        if (stream == 0) return
        for (step in 1..FADE_STEPS) {
            val volume = 1 - step / FADE_STEPS.toFloat()
            later.postDelayed({ if (volume > 0) pool.setVolume(stream, volume, volume) else pool.stop(stream) }, step * 20L)
        }
    }

    fun close() {
        later.removeCallbacksAndMessages(null)
        pool.release()
    }

    private companion object {
        const val SHORTEST_GAP = 70L
        const val FADE_STEPS = 15
    }
}
