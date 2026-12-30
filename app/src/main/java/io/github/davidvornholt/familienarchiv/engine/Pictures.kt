package io.github.davidvornholt.familienarchiv.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import androidx.core.graphics.createBitmap
import io.github.davidvornholt.familienarchiv.archive.Album
import io.github.davidvornholt.familienarchiv.archive.Archive
import io.github.davidvornholt.familienarchiv.archive.Item
import io.github.davidvornholt.familienarchiv.archive.Kind
import io.github.davidvornholt.familienarchiv.archive.Slice
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min

/** What a picture shows. Equal wishes share one bitmap. */
sealed interface Wish {
    data class Thumb(
        val item: Item,
    ) : Wish

    data class Hero(
        val album: Album,
    ) : Wish

    /** The original, no larger than needed. */
    data class Full(
        val item: Item,
        val edge: Int = 2200,
    ) : Wish

    data class Frame(
        val item: Item,
        val index: Int,
    ) : Wish

    data class Page(
        val item: Item,
        val index: Int,
    ) : Wish

    data class Sheet(
        val name: String,
    ) : Wish
}

class Picture(
    val bitmap: Bitmap,
    /** When it arrived, for fading it in; 0 when it was there before anyone looked. */
    val since: Long,
)

/**
 * Loads pictures from the drive on a few threads and keeps the recent ones.
 * Drawing code asks for what it needs in every frame, and wishes that nobody
 * repeats are dropped, so fast scrolling never queues up work.
 */
class Pictures(
    context: Context,
    private val budget: Int,
    private val onLoaded: () -> Unit,
) {
    private class Job(
        val wish: Wish,
        @Volatile var askedAt: Long,
        val order: Long,
        val ahead: Boolean,
    ) : Comparable<Job> {
        // What is on the screen comes before what may be needed next, small before large.
        private val rank = (if (ahead) 10 else 0) + if (wish is Wish.Full || wish is Wish.Hero || wish is Wish.Page) 1 else 0

        override fun compareTo(other: Job) = compareValuesBy(this, other, { it.rank }, { -it.order })
    }

    private val assets = context.assets
    private val main = Handler(Looper.getMainLooper())
    private val queue = PriorityBlockingQueue<Job>()
    private val waiting = HashMap<Wish, Job>()
    private val failed = HashSet<Wish>()

    /** How often a picture found no memory. That passes, unlike a damaged file. */
    private val crowded = HashMap<Wish, Int>()
    private val counter = AtomicLong()
    private val cache =
        object : LruCache<Wish, Picture>(budget) {
            override fun sizeOf(
                key: Wish,
                value: Picture,
            ) = value.bitmap.allocationByteCount
        }

    @Volatile private var archive: Archive? = null

    @Volatile private var pack: RandomAccessFile? = null

    @Volatile private var closed = false
    private val workers = List(WORKERS) { thread(name = "bilder-$it", priority = Thread.NORM_PRIORITY - 1) { work() } }

    /** Takes over [pack], the archive's open `bilder.bin`, if it has one. */
    fun open(
        archive: Archive,
        pack: RandomAccessFile?,
    ) {
        release()
        this.archive = archive
        this.pack = pack
    }

    /** Goes on with the same drive after files were added to its archive. */
    fun extend(archive: Archive) {
        this.archive = archive
    }

    /** Lets go of the drive, because Android ends apps that hold on to one that is being unplugged. */
    fun release() {
        archive = null
        pack?.close()
        pack = null
        waiting.clear()
        failed.clear()
        crowded.clear()
        queue.clear()
        cache.evictAll()
    }

    /** Keeps only a few pictures while nobody looks or the TV runs short of memory, and drops those on their way. */
    fun shrink() {
        waiting.clear()
        queue.clear()
        cache.trimToSize(budget / 8)
    }

    fun close() {
        closed = true
        workers.forEach { it.interrupt() }
        release()
    }

    /** Returns the picture if it is there, and otherwise sees to it that it soon is. */
    operator fun get(wish: Wish): Picture? = cache[wish] ?: null.also { ask(wish, ahead = false) }

    fun ready(wish: Wish) = cache[wish] != null

    fun prepare(wish: Wish) {
        if (cache[wish] == null) ask(wish, ahead = true)
    }

    fun hasFailed(wish: Wish) = wish in failed

    /** Loads everything that shows [item] again, because it was turned. */
    fun forget(item: Item) {
        fun shows(wish: Wish) =
            when (wish) {
                is Wish.Thumb -> wish.item === item
                is Wish.Full -> wish.item === item
                is Wish.Hero -> wish.album.hero === item
                else -> false
            }
        waiting.keys.removeAll(::shows)
        failed.removeAll(::shows)
        cache
            .snapshot()
            .keys
            .filter(::shows)
            .forEach(cache::remove)
    }

    val idle get() = waiting.isEmpty()

    private fun ask(
        wish: Wish,
        ahead: Boolean,
    ) {
        if (wish in failed) return
        val now = SystemClock.uptimeMillis()
        val job = waiting[wish]
        if (job != null && (job.ahead <= ahead)) {
            job.askedAt = now
            return
        }
        waiting[wish] = Job(wish, now, counter.incrementAndGet(), ahead).also(queue::add)
    }

    private fun work() {
        while (!closed) {
            val job =
                try {
                    queue.take()
                } catch (_: InterruptedException) {
                    return
                }
            val stale = SystemClock.uptimeMillis() - job.askedAt > if (job.ahead) STALE_AHEAD else STALE
            var full = false
            val bitmap =
                if (stale) {
                    null
                } else {
                    try {
                        load(job.wish)
                    } catch (error: Exception) {
                        Log.w("Bilder", "Could not load ${job.wish.javaClass.simpleName}", error)
                        null
                    } catch (_: OutOfMemoryError) {
                        full = true
                        null
                    }
                }
            main.post {
                if (waiting[job.wish] !== job) return@post
                waiting.remove(job.wish)
                if (bitmap != null) {
                    cache.put(job.wish, Picture(bitmap, SystemClock.uptimeMillis()))
                } else if (full && crowded.merge(job.wish, 1, Int::plus)!! < TRIES) {
                    shrink()
                } else if (!stale) {
                    failed += job.wish
                }
                onLoaded()
            }
        }
    }

    private fun load(wish: Wish): Bitmap? {
        val archive = archive
        return when (wish) {
            is Wish.Sheet -> {
                decode(ImageDecoder.createSource(assets, "karte/karte-${wish.name}.webp"))
            }

            is Wish.Thumb -> {
                wish.item.thumb?.let { preview(it, wish.item.turned) } ?: original(archive ?: return null, wish.item, 540)
            }

            is Wish.Hero -> {
                wish.album.heroSlice?.let { preview(it, wish.album.hero.turned) }
                    ?: original(archive ?: return null, wish.album.hero, 1920)
            }

            is Wish.Full -> {
                if (wish.item.kind == Kind.PHOTO) original(archive ?: return null, wish.item, wish.edge) else null
            }

            is Wish.Frame -> {
                wish.item.strip?.let { slice(it.frames[wish.index]) }
            }

            is Wish.Page -> {
                page(archive ?: return null, wish)
            }
        }
    }

    /** Null for a damaged preview, which the original then replaces. */
    private fun preview(
        slice: Slice,
        turn: Int,
    ) = try {
        slice(slice, turn)
    } catch (error: IOException) {
        Log.w("Bilder", "Could not read a preview", error)
        null
    }

    private fun slice(
        slice: Slice,
        turn: Int = 0,
    ): Bitmap? {
        val channel = pack?.channel ?: return null
        val data = ByteBuffer.allocateDirect(slice.length)
        while (data.hasRemaining()) {
            if (channel.read(data, slice.at + data.position()) < 0) return null
        }
        data.flip()
        return decode(ImageDecoder.createSource(data), turn = turn)
    }

    private fun original(
        archive: Archive,
        item: Item,
        edge: Int,
    ): Bitmap? {
        val file = archive.file(item)
        if (item.kind == Kind.FILM) {
            return MediaMetadataRetriever().use {
                it.setDataSource(file.path)
                it.getScaledFrameAtTime(3_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, edge, edge)
            }
        }
        return decode(ImageDecoder.createSource(file), edge, (item.lies + item.turned) % 360)
    }

    private fun decode(
        source: ImageDecoder.Source,
        edge: Int = Int.MAX_VALUE,
        turn: Int = 0,
    ): Bitmap {
        val bitmap =
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
                val factor = min(1f, edge.toFloat() / max(info.size.width, info.size.height))
                if (factor < 1) {
                    val (wide, high) = listOf(info.size.width, info.size.height).map { max(1, (it * factor).toInt()) }
                    decoder.setTargetSize(wide, high)
                }
                if (turn != 0) decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        if (turn == 0) return bitmap
        val matrix = Matrix().apply { setRotate(turn.toFloat()) }
        val upright = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        // The graphics chip then has it before the first frame that needs it.
        return upright.copy(Bitmap.Config.HARDWARE, false) ?: upright
    }

    private fun page(
        archive: Archive,
        wish: Wish.Page,
    ): Bitmap =
        // PdfRenderer allows one open page per document and one user at a time.
        synchronized(this) {
            ParcelFileDescriptor.open(archive.file(wish.item), ParcelFileDescriptor.MODE_READ_ONLY).use { file ->
                PdfRenderer(file).use { document ->
                    document.openPage(wish.index).use { page ->
                        val bitmap = createBitmap(PAGE_WIDTH, PAGE_WIDTH * page.height / page.width)
                        bitmap.eraseColor(-1)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bitmap
                    }
                }
            }
        }

    companion object {
        const val PAGE_WIDTH = 1240
        private const val WORKERS = 3
        const val APP_BYTES = 170 * 1024 * 1024

        /** The app may still be in memory behind the screensaver. */
        const val SCREENSAVER_BYTES = 100 * 1024 * 1024
        private const val TRIES = 4
        private const val STALE = 250L
        private const val STALE_AHEAD = 6000L
    }
}
