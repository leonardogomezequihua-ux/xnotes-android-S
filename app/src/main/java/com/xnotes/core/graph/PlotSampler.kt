package com.xnotes.core.graph

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * A run of connected points of a curve, in world coordinates. A function with a pole produces
 * several runs: [PlotSampler] starts a new one wherever the curve leaves the plane and comes back,
 * so the canvas never draws the vertical join across `1/x` or `tan(x)` that a plain polyline would.
 */
class PlotSegment(val xs: DoubleArray, val ys: DoubleArray) {
    val size: Int get() = xs.size
}

/** Where the grid lines sit: the spacing between them and the values inside the window. */
data class Ticks(val step: Double, val values: List<Double>)

/**
 * Turns an expression into drawable runs and computes the grid the canvas draws under them. Both
 * are pure functions of the window: the canvas re-samples when it pans or zooms, and the results
 * are cached by the caller.
 */
object PlotSampler {

    /** How many samples one pixel column gets; enough that a curve reads as smooth. */
    const val SAMPLES_PER_PIXEL = 1.5f

    /** Roughly how many grid lines to aim for across the window. */
    const val GRID_TARGET = 8

    /** The finer lines between the labelled ones, at a fifth of the spacing. */
    const val MINOR_GRID_TARGET = 40

    private const val MIN_SAMPLES = 64
    private const val MAX_SAMPLES = 4_096

    /** Points are kept this many window heights beyond the visible edge, so a curve still exits. */
    private const val CLAMP_HEIGHTS = 4.0

    /** A jump this many window heights tall between neighbours is a pole, not a slope. */
    private const val JUMP_HEIGHTS = 2.0

    /**
     * Samples [expression] across the window of [viewport] in a canvas [widthPx] by [heightPx].
     *
     * Points outside the window are kept up to [CLAMP_HEIGHTS] window heights away, and a run
     * breaks where an evaluation is not finite or where two neighbours sit further apart than any
     * visible slope could explain.
     */
    fun sample(
        expression: MathExpression,
        viewport: Viewport2D,
        widthPx: Float,
        heightPx: Float,
    ): List<PlotSegment> {
        if (widthPx <= 0f || heightPx <= 0f || viewport.pxPerUnit <= 0f) return emptyList()
        val left = viewport.worldX(0f, widthPx)
        val right = viewport.worldX(widthPx, widthPx)
        val top = viewport.worldY(0f, heightPx)
        val bottom = viewport.worldY(heightPx, heightPx)
        val spanY = top - bottom
        if (!spanY.isFinite() || spanY <= 0.0) return emptyList()

        val steps = (widthPx * SAMPLES_PER_PIXEL).toInt().coerceIn(MIN_SAMPLES, MAX_SAMPLES)
        val count = steps + 1
        val xs = DoubleArray(count)
        val ys = DoubleArray(count)
        val segments = ArrayList<PlotSegment>(4)
        var filled = 0

        fun flush() {
            if (filled > 1) segments += PlotSegment(xs.copyOf(filled), ys.copyOf(filled))
            filled = 0
        }

        val jumpLimit = spanY * JUMP_HEIGHTS
        val clampLow = bottom - spanY * CLAMP_HEIGHTS
        val clampHigh = top + spanY * CLAMP_HEIGHTS
        var previous = 0.0
        var hasPrevious = false

        for (index in 0 until count) {
            val x = left + (right - left) * index / steps
            val y = expression.evaluate(x)
            if (!y.isFinite()) {
                flush()
                hasPrevious = false
                continue
            }
            if (hasPrevious && abs(y - previous) > jumpLimit) flush()
            xs[filled] = x
            ys[filled] = y.coerceIn(clampLow, clampHigh)
            filled++
            previous = y
            hasPrevious = true
        }
        flush()
        return segments
    }

    /**
     * The grid lines between [min] and [max], spaced at a 1, 2 or 5 times a power of ten so the
     * labels stay round, aiming for about [target] lines. Major lines come from a small target and
     * the finer ones from [MINOR_GRID_TARGET].
     */
    fun niceTicks(min: Double, max: Double, target: Int = GRID_TARGET): Ticks {
        if (!min.isFinite() || !max.isFinite() || max <= min || target < 1) return Ticks(1.0, emptyList())
        val magnitude = 10.0.pow(floor(log10((max - min) / target)))
        val normalized = (max - min) / target / magnitude
        val step = magnitude * when {
            normalized <= 1.0 -> 1.0
            normalized <= 2.0 -> 2.0
            normalized <= 5.0 -> 5.0
            else -> 10.0
        }
        if (!step.isFinite() || step <= 0.0) return Ticks(1.0, emptyList())

        val first = ceil(min / step)
        val values = ArrayList<Double>(target + 2)
        var k = 0.0
        while (k < 10_000.0) {
            val value = (first + k) * step
            if (value > max + step * 1e-9) break
            // -0.0 prints as "-0"; a tick on the axis is the origin.
            values += if (abs(value) < step * 1e-9) 0.0 else value
            k++
        }
        return Ticks(step, values)
    }
}
