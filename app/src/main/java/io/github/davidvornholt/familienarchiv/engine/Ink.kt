package io.github.davidvornholt.familienarchiv.engine

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import androidx.core.graphics.withClip
import androidx.core.graphics.withTranslation
import kotlin.math.max
import kotlin.math.roundToInt

object Colours {
    val night = Color.rgb(11, 12, 13)
    val paper = Color.rgb(246, 243, 236)
    val ink = Color.rgb(20, 21, 22)
    val quiet = Color.rgb(178, 175, 166)
    val faint = Color.rgb(112, 111, 106)

    /** The yellow of the film boxes. It marks where you are, and nothing else. */
    val film = Color.rgb(255, 196, 37)
}

fun Int.alpha(alpha: Float) =
    Color.argb((Color.alpha(this) * alpha.coerceIn(0f, 1f)).roundToInt(), Color.red(this), Color.green(this), Color.blue(this))

/** Text and pictures on the canvas. All sizes refer to a screen of 1920 × 1080. */
class Ink(
    private val assets: AssetManager,
) {
    private val faces = HashMap<Int, Typeface>()
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { fontFeatureSettings = "'tnum', 'kern'" }
    private val picture = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.DITHER_FLAG)
    private val source = android.graphics.Rect()
    private val target = RectF()
    private val blocks = LruCache<String, StaticLayout>(120)

    private fun style(
        size: Float,
        weight: Int,
        width: Float,
        colour: Int,
    ): TextPaint {
        // The font is as wide as the moment asks for, in steps the eye cannot see.
        val step = ((width.coerceIn(62f, 125f) - 62) / 3).roundToInt()
        text.typeface =
            faces.getOrPut(weight * 100 + step) {
                Typeface
                    .Builder(assets, "archivo.ttf")
                    .setFontVariationSettings("'wdth' ${62 + step * 3}, 'wght' $weight")
                    .build() ?: Typeface.DEFAULT
            }
        text.textSize = size
        text.color = colour
        return text
    }

    fun measure(
        string: String,
        size: Float,
        weight: Int = 500,
        width: Float = 100f,
    ) = style(size, weight, width, 0).measureText(string)

    /** Draws one line at its baseline and returns how wide it is. [align] is 0 for left, 0.5 for centred and 1 for right. */
    fun line(
        canvas: Canvas,
        string: String,
        x: Float,
        y: Float,
        size: Float,
        colour: Int = Colours.paper,
        weight: Int = 500,
        width: Float = 100f,
        room: Float = 0f,
        align: Float = 0f,
    ): Float {
        if (string.isEmpty()) return 0f
        // The type gets narrower before anything is cut off.
        val full = if (room > 0) measure(string, size, weight, width) else 0f
        val paint = style(size, weight, if (full > room) maxOf(width * room / full, width * 0.8f) else width, colour)
        val shown = if (room > 0) TextUtils.ellipsize(string, paint, room, TextUtils.TruncateAt.END).toString() else string
        val length = paint.measureText(shown)
        if (Color.alpha(colour) > 0) canvas.drawText(shown, x - length * align, y, paint)
        return length
    }

    /** Draws wrapped text from its top edge and returns how high it is. */
    fun block(
        canvas: Canvas?,
        words: String,
        x: Float,
        y: Float,
        room: Float,
        size: Float,
        colour: Int = Colours.paper,
        weight: Int = 500,
        width: Float = 100f,
        lines: Int = 100,
        spacing: Float = 1.16f,
    ): Float {
        if (words.isEmpty()) return 0f
        // A line never starts with the dot that separates two parts.
        val parts = words.split(" · ")
        val string =
            if (parts.size == 2 && measure(words, size, weight, width) > room && parts.all { measure(it, size, weight, width) <= room }) {
                parts.joinToString("\n")
            } else {
                words.replace(" · ", "\u00A0· ")
            }
        val key = "$string|$room|$size|$weight|$width|$lines"
        val layout =
            blocks[key] ?: StaticLayout.Builder
                .obtain(string, 0, string.length, TextPaint(style(size, weight, width, Colours.paper)), room.toInt())
                .setMaxLines(lines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setLineSpacing(0f, spacing)
                .setIncludePad(false)
                .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
                .build()
                .also { blocks.put(key, it) }
        if (canvas != null) {
            layout.paint.color = colour
            canvas.withTranslation(x, y) { layout.draw(this) }
        }
        return layout.height.toFloat()
    }

    fun box(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        colour: Int,
    ) {
        fill.color = colour
        canvas.drawRect(left, top, right, bottom, fill)
    }

    fun box(
        canvas: Canvas,
        rect: RectF,
        colour: Int,
    ) = box(canvas, rect.left, rect.top, rect.right, rect.bottom, colour)

    fun dot(
        canvas: Canvas,
        x: Float,
        y: Float,
        radius: Float,
        colour: Int,
    ) {
        fill.color = colour
        canvas.drawCircle(x, y, radius, fill)
    }

    /** A shadow running from [from] to transparent, for text on pictures. */
    fun shadeUp(
        canvas: Canvas,
        height: Float,
        strength: Float,
    ) = shade(canvas, 1080 - height, 1080f, 0f, strength, upwards = true)

    fun shadeDown(
        canvas: Canvas,
        height: Float,
        strength: Float,
    ) = shade(canvas, 0f, height, strength, 0f, upwards = false)

    /** A shadow on the left side, fading out to the right. */
    fun shadeRight(
        canvas: Canvas,
        width: Float,
        strength: Float,
    ) {
        canvas.withTranslation(0f, 1080f) {
            rotate(-90f)
            scale(1080 / 1920f, 1f)
            shadeDown(this, width, strength)
        }
    }

    private val shades = HashMap<Int, LinearGradient>()

    private fun shade(
        canvas: Canvas,
        top: Float,
        bottom: Float,
        first: Float,
        last: Float,
        upwards: Boolean,
    ) {
        // The gradient has the shape of a soft curve, because a straight one shows where it starts.
        shade.shader =
            shades.getOrPut((bottom - top).toInt() * if (upwards) 1 else -1) {
                val stops = FloatArray(7) { it / 6f }
                val colours =
                    IntArray(7) { i ->
                        val t = if (upwards) i / 6f else 1 - i / 6f
                        Colours.night.alpha(Ease.inOut(t))
                    }
                LinearGradient(0f, top, 0f, bottom, colours, stops, Shader.TileMode.CLAMP)
            }
        shade.alpha = (max(first, last) * 255).toInt().coerceIn(0, 255)
        canvas.drawRect(0f, top, 1920f, bottom, shade)
    }

    /**
     * Fills [rect] with the picture and cuts off what doesn't fit, but keeps the
     * point at [focusX], [focusY] in view.
     */
    fun cover(
        canvas: Canvas,
        bitmap: Bitmap,
        rect: RectF,
        focusX: Float = 0.5f,
        focusY: Float = 0.5f,
        alpha: Float = 1f,
        zoom: Float = 1f,
    ) {
        if (alpha <= 0 || rect.isEmpty) return
        val scale = max(rect.width() / bitmap.width, rect.height() / bitmap.height) * zoom
        val seenWidth = rect.width() / scale
        val seenHeight = rect.height() / scale
        val left = (bitmap.width * focusX - seenWidth / 2).coerceIn(0f, max(0f, bitmap.width - seenWidth))
        val top = (bitmap.height * focusY - seenHeight / 2).coerceIn(0f, max(0f, bitmap.height - seenHeight))
        picture.alpha = (alpha * 255).roundToInt().coerceIn(0, 255)
        // Drawing the whole bitmap through a clip moves smoothly; a source rectangle would snap to whole pixels.
        canvas.withClip(rect) {
            target.set(
                rect.left - left * scale,
                rect.top - top * scale,
                rect.left + (bitmap.width - left) * scale,
                rect.top + (bitmap.height - top) * scale,
            )
            source.set(0, 0, bitmap.width, bitmap.height)
            drawBitmap(bitmap, source, target, picture)
        }
    }

    fun print(
        canvas: Canvas,
        bitmap: Bitmap,
        rect: RectF,
        focusX: Float,
        focusY: Float,
        alpha: Float,
    ) {
        val scale = max(rect.width() / bitmap.width, rect.height() / bitmap.height)
        val wide = (rect.width() / scale).roundToInt()
        val high = (rect.height() / scale).roundToInt()
        val left = (bitmap.width * focusX - wide / 2).roundToInt().coerceIn(0, max(0, bitmap.width - wide))
        val top = (bitmap.height * focusY - high / 2).roundToInt().coerceIn(0, max(0, bitmap.height - high))
        source.set(left, top, left + wide, top + high)
        picture.alpha = (alpha * 255).roundToInt().coerceIn(0, 255)
        canvas.drawBitmap(bitmap, source, rect, picture)
    }

    fun stretch(
        canvas: Canvas,
        bitmap: Bitmap,
        rect: RectF,
        alpha: Float = 1f,
    ) {
        if (alpha <= 0) return
        picture.alpha = (alpha * 255).roundToInt().coerceIn(0, 255)
        source.set(0, 0, bitmap.width, bitmap.height)
        canvas.drawBitmap(bitmap, source, rect, picture)
    }
}
