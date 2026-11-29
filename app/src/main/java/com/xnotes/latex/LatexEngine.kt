package com.xnotes.latex

import android.graphics.Bitmap
import android.util.LruCache
import com.xnotes.core.model.Rgba
import java.io.ByteArrayOutputStream

/**
 * Renders LaTeX to a transparent, high-resolution [Bitmap] through the LaTeX engine the notes
 * already set their formulas with. It works fully offline: the fonts and parser ship in the APK,
 * and nothing here touches the network or a WebView.
 *
 * Formulas are kept in a small cache because a chat re-composes its bubbles as it scrolls; the
 * bitmaps are immutable and shared, never mutated by callers.
 */
object LatexEngine {

    /** The renderer paints at this multiple of the requested size, so a formula stays sharp. */
    const val EXPORT_SCALE = 3f

    /** What a formula is inked in when the caller has no colour of its own. */
    val INK: Rgba = Rgba(24, 24, 27)

    private const val CACHE_ENTRIES = 64

    private val cache = object : LruCache<String, Bitmap>(CACHE_ENTRIES) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    /**
     * [latex] set at [sizePt], or null when it will not set (or the engine is not up yet). [display]
     * is the form an equation on its own line takes: sums and integrals grow and put their limits
     * above and below. The bitmap has a transparent background.
     */
    fun render(
        latex: String,
        sizePt: Double = 14.0,
        color: Rgba = INK,
        display: Boolean = false,
    ): Bitmap? {
        val code = latexBody(latex)
        if (code.isEmpty()) return null
        val key = "$sizePt|${color.r},${color.g},${color.b},${color.a}|$display|$code"
        cache.get(key)?.let { return it }
        val painted = com.xnotes.platform.MathRendering.formulaBitmap(code, sizePt, color, display)?.first
            ?: return null
        cache.put(key, painted)
        return painted
    }

    /**
     * Render an expression that may still carry its delimiters, so `\(x^2\)` and `\[x^2\]` both
     * work. A display delimiter asks for the display form; otherwise [display] decides.
     */
    fun renderExpression(
        expression: String,
        sizePt: Double = 14.0,
        color: Rgba = INK,
        display: Boolean = false,
    ): Bitmap? {
        val trimmed = expression.trim()
        val openedDisplay = trimmed.startsWith("\\[") || trimmed.startsWith("$$")
        return render(trimmed, sizePt, color, display || openedDisplay)
    }

    /** [bitmap] as PNG bytes, transparent background and all, ready for an ImageItem. */
    fun png(bitmap: Bitmap): ByteArray? = runCatching {
        ByteArrayOutputStream().use { out ->
            if (bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) out.toByteArray() else null
        }
    }.getOrNull()
}
