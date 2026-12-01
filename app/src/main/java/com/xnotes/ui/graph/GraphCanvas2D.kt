package com.xnotes.ui.graph

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.core.graph.MathExpression
import com.xnotes.core.graph.PlotSampler
import com.xnotes.core.graph.Viewport2D
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10

/**
 * The 2D plot: a grid with labelled axes, and the curve of [expression] over it. Dragging pans,
 * two fingers pinch to zoom about the point between them; every other control reads the window
 * from the store, so the canvas only ever reports the window it moved to.
 *
 * [viewport] is a lambda, not a value: the window changes on every gesture event, and reading it
 * inside the draw and gesture blocks keeps a pan from recomposing anything above this canvas.
 */
@Composable
internal fun GraphCanvas2D(
    expression: MathExpression?,
    viewport: () -> Viewport2D,
    onViewportChange: (Viewport2D) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val background = palette.bg.toComposeColor()
    val minorGrid = palette.border.toComposeColor().copy(alpha = 0.35f)
    val majorGrid = palette.border.toComposeColor()
    val axisColor = palette.textDim.toComposeColor()
    val curveColor = palette.accent.toComposeColor()
    val labelStyle = remember(palette) {
        TextStyle(fontSize = 10.sp, color = palette.textDim.toComposeColor())
    }
    val measurer = rememberTextMeasurer(cacheSize = 48)
    val cache = remember { CurveCache() }
    val strokeWidth = 2.dp
    val labelGap = 3.dp
    // The gesture coroutine outlives a recomposition, so it reads the newest callbacks.
    val currentViewport by rememberUpdatedState(viewport)
    val currentOnChange by rememberUpdatedState(onViewportChange)

    Canvas(
        modifier
            .background(background)
            .clipToBounds()
            .pointerInput(Unit) {
                detectTransformGestures(panZoomLock = true) { centroid, pan, zoom, _ ->
                    val current = currentViewport()
                    val width = size.width.toFloat()
                    val height = size.height.toFloat()
                    if (width <= 0f || height <= 0f) return@detectTransformGestures

                    // Where the point under the fingers is on screen, relative to the canvas centre.
                    val offsetX = centroid.x - width / 2f
                    val offsetY = centroid.y - height / 2f
                    val worldX = current.centerX + offsetX / current.pxPerUnit
                    val worldY = current.centerY - offsetY / current.pxPerUnit
                    val scale = (current.pxPerUnit * zoom)
                        .coerceIn(Viewport2D.MIN_PX_PER_UNIT, Viewport2D.MAX_PX_PER_UNIT)

                    // Keep the world point under the fingers under them, then move by the pan.
                    currentOnChange(
                        current.copy(
                            pxPerUnit = scale,
                            centerX = worldX - (offsetX + pan.x) / scale,
                            centerY = worldY + (offsetY + pan.y) / scale,
                        ),
                    )
                }
            },
    ) {
        val window = viewport()
        val width = size.width
        val height = size.height
        if (width <= 0f || height <= 0f) return@Canvas

        val minX = window.worldX(0f, width)
        val maxX = window.worldX(width, width)
        val minY = window.worldY(height, height)
        val maxY = window.worldY(0f, height)
        val xTicks = PlotSampler.niceTicks(minX, maxX)
        val yTicks = PlotSampler.niceTicks(minY, maxY)
        val xMinor = PlotSampler.niceTicks(minX, maxX, PlotSampler.MINOR_GRID_TARGET)
        val yMinor = PlotSampler.niceTicks(minY, maxY, PlotSampler.MINOR_GRID_TARGET)

        // The fine grid first, then the labelled lines over it.
        for (value in xMinor.values) {
            val x = window.screenX(value, width)
            drawLine(minorGrid, Offset(x, 0f), Offset(x, height), strokeWidth = 1f)
        }
        for (value in yMinor.values) {
            val y = window.screenY(value, height)
            drawLine(minorGrid, Offset(0f, y), Offset(width, y), strokeWidth = 1f)
        }
        for (value in xTicks.values) {
            val x = window.screenX(value, width)
            drawLine(majorGrid, Offset(x, 0f), Offset(x, height), strokeWidth = 1f)
        }
        for (value in yTicks.values) {
            val y = window.screenY(value, height)
            drawLine(majorGrid, Offset(0f, y), Offset(width, y), strokeWidth = 1f)
        }

        // The axes, drawn only where they are actually in the window.
        val axisX = window.screenX(0.0, width)
        val axisY = window.screenY(0.0, height)
        if (axisY in 0f..height) drawLine(axisColor, Offset(0f, axisY), Offset(width, axisY), strokeWidth = 1.4f)
        if (axisX in 0f..width) drawLine(axisColor, Offset(axisX, 0f), Offset(axisX, height), strokeWidth = 1.4f)

        val path = cache.path(expression, window, width, height)
        if (path != null) {
            drawPath(
                path,
                color = curveColor,
                style = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        // Labels last, kept inside the canvas even when an axis runs off an edge.
        val gap = labelGap.toPx()
        val lineHeight = measurer.measure("0", labelStyle).size.height
        val top = when {
            axisY < 0f -> gap
            axisY + lineHeight + gap > height -> axisY - lineHeight - gap
            else -> axisY + gap
        }.coerceIn(0f, (height - lineHeight).coerceAtLeast(0f))

        for (value in xTicks.values) {
            val layout = measurer.measure(tickLabel(value, xTicks.step), labelStyle)
            val centre = window.screenX(value, width)
            // The origin sits left of the y-axis so it never collides with the y labels.
            val left = if (value == 0.0) centre - layout.size.width - gap else centre - layout.size.width / 2f
            drawText(
                layout,
                topLeft = Offset(left.coerceIn(0f, (width - layout.size.width).coerceAtLeast(0f)), top),
            )
        }
        for (value in yTicks.values) {
            if (value == 0.0) continue
            val layout = measurer.measure(tickLabel(value, yTicks.step), labelStyle)
            val left = when {
                axisX < 0f -> gap
                axisX > width -> width - layout.size.width - gap
                else -> axisX - layout.size.width - gap
            }
            val centre = window.screenY(value, height) - layout.size.height / 2f
            drawText(
                layout,
                topLeft = Offset(
                    left.coerceIn(0f, (width - layout.size.width).coerceAtLeast(0f)),
                    centre.coerceIn(0f, (height - layout.size.height).coerceAtLeast(0f)),
                ),
            )
        }
    }
}

/**
 * The curve's [Path], rebuilt only when the expression, the window or the canvas size changes.
 * Panning changes the window every event, so the path is rewound rather than reallocated.
 */
private class CurveCache {

    private var path: Path? = null
    private var expression: MathExpression? = null
    private var viewport: Viewport2D? = null
    private var width = 0f
    private var height = 0f

    fun path(expression: MathExpression?, viewport: Viewport2D, width: Float, height: Float): Path? {
        if (expression == null) return null
        val cached = path
        if (cached != null && expression === this.expression && viewport == this.viewport &&
            width == this.width && height == this.height
        ) {
            return cached
        }
        val target = cached ?: Path().also { path = it }
        target.rewind()
        for (segment in PlotSampler.sample(expression, viewport, width, height)) {
            for (i in 0 until segment.size) {
                val x = viewport.screenX(segment.xs[i], width)
                val y = viewport.screenY(segment.ys[i], height)
                if (i == 0) target.moveTo(x, y) else target.lineTo(x, y)
            }
        }
        this.expression = expression
        this.viewport = viewport
        this.width = width
        this.height = height
        return target
    }
}

/** A tick's text: as many decimals as its spacing needs, and no trailing zeros. */
private fun tickLabel(value: Double, step: Double): String {
    if (value == 0.0) return "0"
    val magnitude = abs(value)
    if (magnitude >= 1e6 || magnitude < 1e-4) return "%.0e".format(Locale.US, value)
    val decimals = if (step >= 1.0) 0 else ceil(-log10(step)).toInt().coerceIn(0, 8)
    val text = "%.${decimals}f".format(Locale.US, value)
    return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
}
