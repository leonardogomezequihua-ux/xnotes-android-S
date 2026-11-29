package com.xnotes.latex

import android.graphics.Bitmap
import kotlin.math.max

/**
 * Turns a rendered selection into what a vision model reads best: dark strokes on a white page,
 * with no ruling, colour or transparency, and no side longer than [MAX_SIDE].
 */
object InkImage {

    /** A vision request does not need more than this; larger crops are scaled down. */
    const val MAX_SIDE = 1600

    /**
     * [source] flattened onto white and desaturated, which turns every ink colour into its
     * darkness and keeps the anti-aliasing that makes handwriting legible. The result is a fresh
     * bitmap the caller owns.
     */
    fun cleanForAi(source: Bitmap): Bitmap {
        val longest = max(source.width, source.height)
        val scale = if (longest > MAX_SIDE) MAX_SIDE.toFloat() / longest else 1f
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            source
        }
        val w = scaled.width
        val h = scaled.height
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            // Composite over white, then take the luminance so coloured ink reads as darkness.
            val r = (((c shr 16) and 0xFF) * a + 255 * (255 - a)) / 255
            val g = (((c shr 8) and 0xFF) * a + 255 * (255 - a)) / 255
            val b = ((c and 0xFF) * a + 255 * (255 - a)) / 255
            val y = (r * 77 + g * 150 + b * 29) shr 8
            pixels[i] = (0xFF shl 24) or (y shl 16) or (y shl 8) or y
        }
        if (scaled !== source) scaled.recycle()
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }
}
