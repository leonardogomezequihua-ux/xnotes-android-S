package com.xnotes.ui.graph

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import com.xnotes.core.graph.Camera3D
import com.xnotes.core.graph.Projection3D
import com.xnotes.core.graph.SurfaceMesh
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import java.util.Arrays

/** How many steps the surface shade is quantised into between the background and the accent. */
private const val SHADE_COUNT = 16

/** How far one dragged pixel turns the surface. */
private const val ORBIT_DEGREES_PER_PIXEL = 0.3f

/** The low 20 bits of a paint-order key hold the quad's index. */
private const val QUAD_MASK = 0xFFFFFL

/**
 * The 3D plot: the surface of `z = f(x, y)` as a shaded mesh, drawn back to front so nearer quads
 * cover the ones behind them. Each cell is ordered by its farthest corner, with the cell's index as
 * a stable tie-break: a cell that reaches deep behind its neighbours is painted first, so its far
 * end cannot show through the cell in front. Dragging with one finger turns the surface, two
 * fingers pinch to zoom and drag to move it.
 *
 * The camera comes in as a lambda and is read in the draw and gesture blocks, so orbiting redraws
 * the mesh without recomposing the screen above it. The mesh itself is built once, off the main
 * thread, by the screen.
 */
@Composable
internal fun GraphCanvas3D(
    mesh: SurfaceMesh?,
    camera: () -> Camera3D,
    onCameraChange: (Camera3D) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val background = palette.bg.toComposeColor()
    val shades = remember(palette) {
        val accent = palette.accent.toComposeColor()
        val dark = lerp(background, accent, 0.3f)
        List(SHADE_COUNT) { step -> lerp(dark, accent, step / (SHADE_COUNT - 1f)) }
    }
    val scene = remember { SolidScene() }
    val quadPath = remember { Path() }
    val currentCamera by rememberUpdatedState(camera)
    val currentOnChange by rememberUpdatedState(onCameraChange)

    Canvas(
        modifier
            .background(background)
            .clipToBounds()
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        val current = currentCamera()
                        if (pressed.size == 1) {
                            val change = pressed.first()
                            val dx = change.position.x - change.previousPosition.x
                            val dy = change.position.y - change.previousPosition.y
                            if (dx != 0f || dy != 0f) {
                                currentOnChange(
                                    current.copy(
                                        yaw = wrapDegrees(current.yaw + dx * ORBIT_DEGREES_PER_PIXEL),
                                        pitch = (current.pitch - dy * ORBIT_DEGREES_PER_PIXEL)
                                            .coerceIn(Camera3D.MIN_PITCH, Camera3D.MAX_PITCH),
                                    ),
                                )
                            }
                        } else {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            currentOnChange(
                                current.copy(
                                    zoom = (current.zoom * zoom).coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM),
                                    panX = current.panX + pan.x,
                                    panY = current.panY + pan.y,
                                ),
                            )
                        }
                        event.changes.forEach { if (it.pressed) it.consume() }
                    }
                }
            },
    ) {
        val solid = mesh ?: return@Canvas
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        scene.prepare(solid, currentCamera(), size.width, size.height)

        val quads = solid.quads
        // Farthest first: painter's algorithm. The keys sort ascending by depth.
        for (order in solid.quadCount - 1 downTo 0) {
            val quad = scene.quadAt(order)
            val base = quad * 4
            val i0 = quads[base]
            val i1 = quads[base + 1]
            val i2 = quads[base + 2]
            val i3 = quads[base + 3]
            val x0 = scene.xs[i0]
            val y0 = scene.ys[i0]
            val x1 = scene.xs[i1]
            val y1 = scene.ys[i1]
            val x2 = scene.xs[i2]
            val y2 = scene.ys[i2]
            val x3 = scene.xs[i3]
            val y3 = scene.ys[i3]

            // Grow each quad by about half a pixel about its centre: neighbouring fills then share
            // their edge instead of leaving an antialiased hairline of background between them.
            val centreX = (x0 + x1 + x2 + x3) * 0.25f
            val centreY = (y0 + y1 + y2 + y3) * 0.25f
            val extent = (
                maxOf(maxOf(x0, x1), maxOf(x2, x3)) - minOf(minOf(x0, x1), minOf(x2, x3)) +
                    maxOf(maxOf(y0, y1), maxOf(y2, y3)) - minOf(minOf(y0, y1), minOf(y2, y3))
                ).coerceAtLeast(2f)
            val grow = 1f + 1.4f / extent

            quadPath.rewind()
            quadPath.moveTo(centreX + (x0 - centreX) * grow, centreY + (y0 - centreY) * grow)
            quadPath.lineTo(centreX + (x1 - centreX) * grow, centreY + (y1 - centreY) * grow)
            quadPath.lineTo(centreX + (x2 - centreX) * grow, centreY + (y2 - centreY) * grow)
            quadPath.lineTo(centreX + (x3 - centreX) * grow, centreY + (y3 - centreY) * grow)
            quadPath.close()
            drawPath(quadPath, shades[(solid.lighting[quad] * (SHADE_COUNT - 1)).toInt().coerceIn(0, SHADE_COUNT - 1)])
        }
    }
}

/**
 * The projected mesh, reused across frames: the screen positions of every vertex and the quads in
 * paint order, farthest corner first. Reallocated only when the mesh itself changes.
 */
private class SolidScene {

    private var mesh: SurfaceMesh? = null
    private var depths = FloatArray(0)
    private var keys = LongArray(0)
    var xs = FloatArray(0)
        private set
    var ys = FloatArray(0)
        private set

    fun prepare(mesh: SurfaceMesh, camera: Camera3D, width: Float, height: Float) {
        if (mesh !== this.mesh) {
            this.mesh = mesh
            xs = FloatArray(mesh.vertexCount)
            ys = FloatArray(mesh.vertexCount)
            depths = FloatArray(mesh.vertexCount)
            keys = LongArray(mesh.quadCount)
        }
        Projection3D.project(mesh.vertices, camera, width, height, xs, ys, depths)
        val quads = mesh.quads
        for (quad in 0 until mesh.quadCount) {
            val base = quad * 4
            // Farthest corner, not the average: a steep cell spans a wide depth range, and its far
            // end has to sit behind the cells it overlaps.
            val farthest = maxOf(
                maxOf(depths[quads[base]], depths[quads[base + 1]]),
                maxOf(depths[quads[base + 2]], depths[quads[base + 3]]),
            )
            keys[quad] = (orderedBits(farthest).toLong() shl 20) or quad.toLong()
        }
        Arrays.sort(keys)
    }

    /** The quad at [order] in paint order, farthest first. */
    fun quadAt(order: Int): Int = (keys[order] and QUAD_MASK).toInt()
}

/**
 * A float turned into an int that sorts in the same order as the float, negatives included, so
 * depths can be packed into one sortable long per quad.
 */
private fun orderedBits(value: Float): Int {
    val bits = java.lang.Float.floatToIntBits(value)
    return if (bits >= 0) bits else bits.inv()
}

/** A yaw kept in (-180, 180] so a long orbit neither grows without bound nor loses its heading. */
private fun wrapDegrees(degrees: Float): Float {
    val wrapped = degrees % 360f
    return when {
        wrapped > 180f -> wrapped - 360f
        wrapped < -180f -> wrapped + 360f
        else -> wrapped
    }
}
