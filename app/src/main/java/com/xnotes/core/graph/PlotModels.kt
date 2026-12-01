package com.xnotes.core.graph

/** Which graph the grapher is showing. */
enum class PlotKind {
    /** `y = f(x)`: a curve over the plane. */
    EXPLICIT_2D,

    /** `z = f(x, y)`: a surface, projected into the same canvas. */
    EXPLICIT_3D,
}

/**
 * The window of the plane the canvas shows: its centre in world units, and how many pixels one
 * unit spans. Screen coordinates grow down while world y grows up, so the conversions flip y.
 *
 * World coordinates are doubles because the window can be zoomed far out; only the projected
 * pixel positions are floats.
 */
data class Viewport2D(
    val centerX: Double = 0.0,
    val centerY: Double = 0.0,
    val pxPerUnit: Float = DEFAULT_PX_PER_UNIT,
) {

    /** The pixel column [worldX] falls on, in a canvas [widthPx] wide. */
    fun screenX(worldX: Double, widthPx: Float): Float =
        widthPx / 2f + ((worldX - centerX) * pxPerUnit).toFloat()

    /** The pixel row [worldY] falls on, in a canvas [heightPx] tall. */
    fun screenY(worldY: Double, heightPx: Float): Float =
        heightPx / 2f - ((worldY - centerY) * pxPerUnit).toFloat()

    /** The world x under pixel column [screenX] of a canvas [widthPx] wide. */
    fun worldX(screenX: Float, widthPx: Float): Double =
        centerX + (screenX - widthPx / 2f) / pxPerUnit

    /** The world y under pixel row [screenY] of a canvas [heightPx] tall. */
    fun worldY(screenY: Float, heightPx: Float): Double =
        centerY - (screenY - heightPx / 2f) / pxPerUnit

    companion object {
        /** How many pixels a unit spans, at the default zoom: a readable handful of grid steps. */
        const val DEFAULT_PX_PER_UNIT = 64f

        /** Zoomed all the way out, and in, for the current pitch of the grid. */
        const val MIN_PX_PER_UNIT = 2f
        const val MAX_PX_PER_UNIT = 40_000f
    }
}
