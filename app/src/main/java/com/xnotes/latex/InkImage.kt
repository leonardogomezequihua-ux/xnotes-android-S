package com.xnotes.latex

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.max

/**
 * Turns a rendered selection into what a vision model reads best: dark strokes on a white page,
 * with no ruling, colour or transparency, and no side longer than [MAX_SIDE].
 */
object InkImage {

    /**
     * A vision request does not need more than this; larger crops are scaled down. The crop is
     * made at the size that is sent, so [com.xnotes.ai.AiService] does not scale it a second time.
     */
    const val MAX_SIDE = 800

    /**
     * [source] flattened onto white and desaturated, which turns every ink colour into its
     * darkness and keeps the anti-aliasing that makes handwriting legible.
     *
     * The resize is one draw straight into the bitmap that is returned, not a scaled copy followed
     * by a second pass over the pixels. [source] is taken over: it is recycled here, so the caller
     * must not use it again and the result is the only bitmap left holding those pixels.
     */
    fun cleanForAi(source: Bitmap): Bitmap {
        val longest = max(source.width, source.height)
        val scale = if (longest > MAX_SIDE) MAX_SIDE.toFloat() / longest else 1f
        val w = (source.width * scale).toInt().coerceAtLeast(1)
        val h = (source.height * scale).toInt().coerceAtLeast(1)
        val clean = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // Drawing the source over white composites its alpha in the same pass that resizes it, so
        // the pixel loop below only has to desaturate.
        Canvas(clean).apply {
            drawColor(Color.WHITE)
            drawBitmap(source, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        if (!source.isRecycled) source.recycle()
        val pixels = IntArray(w * h)
        clean.getPixels(pixels, 0, w, 0, 0, w, h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val y = (r * 77 + g * 150 + b * 29) shr 8
            pixels[i] = (0xFF shl 24) or (y shl 16) or (y shl 8) or y
        }
        clean.setPixels(pixels, 0, w, 0, 0, w, h)
        return clean
    }
}
