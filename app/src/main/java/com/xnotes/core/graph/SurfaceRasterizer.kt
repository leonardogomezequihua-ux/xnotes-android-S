package com.xnotes.core.graph

import java.util.Arrays
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** An opaque ARGB frame, row-major from its top-left corner. */
class RasterImage(val width: Int, val height: Int, val pixels: IntArray)

/** The colour ramp a surface is painted with, from its lowest point to its highest. */
enum class SurfacePalette {
    /** MATLAB's Parula: blue valleys and bright yellow peaks, the look of a scientific surface. */
    PARULA,

    /** Google's Turbo: a Jet-family ramp with more steps, so slopes read without bands. */
    TURBO,

    /** The classic MATLAB blue-to-red rainbow. */
    JET,

    /** Perceptually even, colour-blind friendly, and quiet enough to leave the shading in charge. */
    VIRIDIS,
}

/**
 * How a frame is painted: the app's own colours around and under the surface, whether the mesh
 * grid is drawn over it, whether the axes carry their ticks and labels, and how large a label is
 * on this screen.
 */
data class SurfaceStyle(
    val palette: SurfacePalette = SurfacePalette.PARULA,
    val background: Int = 0xFFF7F7F5.toInt(),
    val axis: Int = 0xFF46515E.toInt(),
    val grid: Int = 0x5546515E,
    val label: Int = 0xFF46515E.toInt(),
    val wire: Int = 0x8846515E.toInt(),
    val wireframe: Boolean = true,
    /** Ticks, numbers and axis titles. Off for a frame drawn while the camera is moving. */
    val annotations: Boolean = true,
    /** Pixels per dp, so the axes and their labels are sized in the units the rest of the UI uses. */
    val density: Float = 2f,
)

/**
 * The 3D plot's renderer: a complete software rasteriser in plain Kotlin.
 *
 * Every frame is drawn into an offscreen ARGB buffer with a matching Z-buffer. The surface is split
 * into triangles, each triangle's corners carry a colour from the palette and a Lambertian shade,
 * and those colours are interpolated across the face — Gouraud shading, so the mountain has volume
 * instead of a flat tone per cell. Depth is resolved per pixel, which is what lets the axes, the
 * bounding box and the wireframe hide correctly behind the sheet instead of showing through it.
 *
 * The frame is rendered above the screen's resolution and box-filtered down (SSAA), which takes the
 * stair-step off the silhouette and the mesh lines. It is pure arithmetic over primitive arrays, so
 * the screen can call it from `Dispatchers.Default` while the UI keeps its frames.
 */
object SurfaceRasterizer {

    /** Above this many samples a frame is rendered at 1× rather than 2×; a phone should not stutter. */
    private const val MAX_PIXELS = 6_000_000

    /** The plot size the default camera zoom was tuned for; larger plots scale the camera up. */
    private const val FIT_REFERENCE = 820f

    private const val LUT_SIZE = 256

    /** Depth room given to a line so it wins against the surface it was sampled from. */
    private const val LINE_BIAS = 0.03f

    /** The wireframe sits exactly on its triangles, so it needs only a hair of room. */
    private const val WIRE_BIAS = 0.02f

    /** Labels are lifted a little further, so a tick on a box edge is not cut in half by it. */
    private const val LABEL_BIAS = 0.08f

    private val viridisStops = arrayOf(
        doubleArrayOf(0.267, 0.004, 0.329),
        doubleArrayOf(0.283, 0.141, 0.458),
        doubleArrayOf(0.254, 0.265, 0.530),
        doubleArrayOf(0.207, 0.372, 0.553),
        doubleArrayOf(0.164, 0.471, 0.558),
        doubleArrayOf(0.128, 0.567, 0.551),
        doubleArrayOf(0.135, 0.659, 0.518),
        doubleArrayOf(0.267, 0.749, 0.441),
        doubleArrayOf(0.993, 0.906, 0.144),
    )

    /** MATLAB's Parula, sampled at its characteristic turns and interpolated between them. */
    private val parulaStops = arrayOf(
        doubleArrayOf(0.208, 0.165, 0.529),
        doubleArrayOf(0.059, 0.361, 0.868),
        doubleArrayOf(0.078, 0.506, 0.698),
        doubleArrayOf(0.122, 0.620, 0.537),
        doubleArrayOf(0.424, 0.749, 0.349),
        doubleArrayOf(0.788, 0.839, 0.294),
        doubleArrayOf(0.976, 0.780, 0.310),
        doubleArrayOf(0.976, 0.878, 0.310),
        doubleArrayOf(0.976, 0.929, 0.196),
    )

    private val parula = IntArray(LUT_SIZE) { rampColor(SurfacePalette.PARULA, it / (LUT_SIZE - 1f)) }
    private val turbo = IntArray(LUT_SIZE) { rampColor(SurfacePalette.TURBO, it / (LUT_SIZE - 1f)) }
    private val jet = IntArray(LUT_SIZE) { rampColor(SurfacePalette.JET, it / (LUT_SIZE - 1f)) }
    private val viridis = IntArray(LUT_SIZE) { rampColor(SurfacePalette.VIRIDIS, it / (LUT_SIZE - 1f)) }

    /**
     * Draws [mesh] through [camera] into a [width]×[height] logical canvas.
     *
     * [supersample] is the number of samples per axis (1 or 2). [renderScale] renders the same
     * framing into a smaller buffer, which a caller can stretch over the canvas while a gesture is
     * moving; the finished image is [width]·[renderScale] by [height]·[renderScale] pixels.
     */
    fun render(
        mesh: SurfaceMesh,
        camera: Camera3D,
        width: Int,
        height: Int,
        style: SurfaceStyle,
        supersample: Int = 2,
        renderScale: Float = 1f,
        /** Polled between primitives so a gesture that moved on abandons its stale frame. */
        isCancelled: () -> Boolean = { false },
    ): RasterImage {
        if (width <= 0 || height <= 0) return RasterImage(0, 0, IntArray(0))
        val scale = renderScale.coerceIn(0.25f, 1f)
        val targetWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val targetHeight = (height * scale).roundToInt().coerceAtLeast(1)
        var samples = supersample.coerceIn(1, 2)
        while (samples > 1 && targetWidth.toLong() * targetHeight * samples * samples > MAX_PIXELS) samples--
        val frame = Frame(
            width = targetWidth * samples,
            height = targetHeight * samples,
            scale = samples * scale,
            style = style,
            cancelled = isCancelled,
        )
        frame.paint(mesh, camera, width, height)
        return if (samples == 1) {
            RasterImage(frame.width, frame.height, frame.color)
        } else {
            frame.downsample(targetWidth, targetHeight, samples)
        }
    }

    private fun ramp(palette: SurfacePalette, value: Float): Int {
        val index = (value.coerceIn(0f, 1f) * (LUT_SIZE - 1)).roundToInt()
        return when (palette) {
            SurfacePalette.PARULA -> parula[index]
            SurfacePalette.TURBO -> turbo[index]
            SurfacePalette.JET -> jet[index]
            SurfacePalette.VIRIDIS -> viridis[index]
        }
    }

    private fun rampColor(palette: SurfacePalette, t: Float): Int = when (palette) {
        SurfacePalette.PARULA -> parulaColor(t)
        SurfacePalette.TURBO -> turboColor(t)
        SurfacePalette.JET -> jetColor(t)
        SurfacePalette.VIRIDIS -> viridisColor(t)
    }

    private fun parulaColor(t: Float): Int = sampleStops(parulaStops, t)

    /** The polynomial approximation of Google's Turbo map, evaluated in double precision. */
    private fun turboColor(t: Float): Int {
        val x = t.coerceIn(0f, 1f).toDouble()
        val x2 = x * x
        val x3 = x2 * x
        val x4 = x3 * x
        val x5 = x4 * x
        val r = 0.13572138 + 4.61539260 * x - 42.66032258 * x2 + 132.13108234 * x3 -
            152.94239396 * x4 + 59.28637943 * x5
        val g = 0.09140261 + 2.19418839 * x + 4.84296658 * x2 - 14.18503333 * x3 +
            4.27729857 * x4 + 2.82956604 * x5
        val b = 0.10667330 + 12.64194608 * x - 60.58204836 * x2 + 110.36276771 * x3 -
            89.90310912 * x4 + 27.34824973 * x5
        return rgb(r, g, b)
    }

    private fun jetColor(t: Float): Int {
        val x = t.coerceIn(0f, 1f)
        val r = (1.5f - abs(4f * x - 3f)).coerceIn(0f, 1f)
        val g = (1.5f - abs(4f * x - 2f)).coerceIn(0f, 1f)
        val b = (1.5f - abs(4f * x - 1f)).coerceIn(0f, 1f)
        return rgb(r.toDouble(), g.toDouble(), b.toDouble())
    }

    private fun viridisColor(t: Float): Int = sampleStops(viridisStops, t)

    private fun sampleStops(stops: Array<DoubleArray>, t: Float): Int {
        val scaled = t.coerceIn(0f, 1f) * (stops.size - 1)
        val i = scaled.toInt().coerceIn(0, stops.size - 2)
        val f = (scaled - i).toDouble()
        val a = stops[i]
        val b = stops[i + 1]
        return rgb(
            a[0] + (b[0] - a[0]) * f,
            a[1] + (b[1] - a[1]) * f,
            a[2] + (b[2] - a[2]) * f,
        )
    }

    private fun rgb(r: Double, g: Double, b: Double): Int =
        (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)

    private fun channel(value: Double): Int =
        (value.coerceIn(0.0, 1.0) * 255.0).roundToInt()

    /**
     * One offscreen frame: the colour buffer, the Z-buffer, and every primitive that fills them.
     * It is disposable; the next frame gets a fresh one.
     */
    private class Frame(
        val width: Int,
        val height: Int,
        val scale: Float,
        val style: SurfaceStyle,
        val cancelled: () -> Boolean,
    ) {
        val color = IntArray(width * height)
        val depth = FloatArray(width * height)

        fun paint(mesh: SurfaceMesh, camera: Camera3D, logicalWidth: Int, logicalHeight: Int) {
            if (cancelled()) return
            Arrays.fill(color, style.background)
            Arrays.fill(depth, Float.POSITIVE_INFINITY)

            val matrix = Projection3D.viewMatrix(camera).values
            // The default zoom was chosen for a phone-sized plot; scaling it keeps the drawing the
            // same size relative to the surface it sits in, from a phone to a tablet.
            val fit = (min(logicalWidth, logicalHeight) / FIT_REFERENCE).coerceIn(0.55f, 3.4f)
            val unit = style.density * scale
            val domain = mesh.domain
            val z0 = boxFloor(mesh)
            val z1 = boxCeiling(mesh)
            val midZ = (z0 + z1) * 0.5f
            val view = View(
                matrix = matrix,
                zoom = camera.zoom * fit * scale,
                centreX = width * 0.5f + camera.panX * scale,
                centreY = height * 0.5f + camera.panY * scale,
                // A bowl that sits above the ground should sit in the middle of the canvas, not
                // hang off its top edge; the camera orbits the centre of the box, not z = 0.
                centreZ = midZ,
            )

            // The grid on the two walls away from the viewer reads as the back of the box; drawn
            // first so the surface can cover it, and depth-tested so it never shows through.
            val xTicks = PlotSampler.niceTicks(-domain.toDouble(), domain.toDouble(), 5)
            val yTicks = PlotSampler.niceTicks(-domain.toDouble(), domain.toDouble(), 5)
            val zTicks = PlotSampler.niceTicks(z0.toDouble(), z1.toDouble(), 5)
            drawWallGrid(view, domain, z0, z1, midZ, xTicks, yTicks, zTicks, unit)

            val count = mesh.vertexCount
            val screenX = FloatArray(count)
            val screenY = FloatArray(count)
            val sceneZ = FloatArray(count)
            val red = FloatArray(count)
            val green = FloatArray(count)
            val blue = FloatArray(count)
            shadeVertices(mesh, view, screenX, screenY, sceneZ, red, green, blue)

            val quads = mesh.quads
            var quad = 0
            while (quad < quads.size) {
                if (cancelled()) return
                val a = quads[quad]
                val b = quads[quad + 1]
                val c = quads[quad + 2]
                val d = quads[quad + 3]
                triangle(a, b, c, screenX, screenY, sceneZ, red, green, blue)
                triangle(a, c, d, screenX, screenY, sceneZ, red, green, blue)
                quad += 4
            }

            if (style.wireframe) {
                drawMeshLines(mesh, screenX, screenY, sceneZ, max(1f, 0.5f * unit))
            }

            drawBox(view, domain, z0, z1, max(1f, 0.5f * unit))
            if (style.annotations) drawAxes(view, domain, z0, z1, xTicks, yTicks, zTicks, unit)
        }

        /** The padded low corner of the bounding box, with a little room for flat sheets. */
        private fun boxFloor(mesh: SurfaceMesh): Float {
            var floor = mesh.minZ
            var ceiling = mesh.maxZ
            if (ceiling - floor < 0.08f) {
                floor -= 0.6f
                ceiling += 0.6f
            }
            return floor - (ceiling - floor) * 0.05f
        }

        /** The padded high corner of the bounding box. */
        private fun boxCeiling(mesh: SurfaceMesh): Float {
            var floor = mesh.minZ
            var ceiling = mesh.maxZ
            if (ceiling - floor < 0.08f) {
                floor -= 0.6f
                ceiling += 0.6f
            }
            return ceiling + (ceiling - floor) * 0.05f
        }

        /**
         * A colour and a Lambertian shade for every vertex. Two sides are lit alike (a surface
         * viewed from underneath is still a surface), and a soft hemisphere fill keeps the shaded
         * side of a peak from going flat black.
         */
        private fun shadeVertices(
            mesh: SurfaceMesh,
            view: View,
            screenX: FloatArray,
            screenY: FloatArray,
            sceneZ: FloatArray,
            red: FloatArray,
            green: FloatArray,
            blue: FloatArray,
        ) {
            val light = LIGHT
            val eyeX = -view.matrix[4]
            val eyeY = -view.matrix[5]
            val eyeZ = -view.matrix[6]
            val halfX = light.x + eyeX
            val halfY = light.y + eyeY
            val halfZ = light.z + eyeZ
            val halfLength = sqrt(halfX * halfX + halfY * halfY + halfZ * halfZ).coerceAtLeast(1e-4f)
            val hx = halfX / halfLength
            val hy = halfY / halfLength
            val hz = halfZ / halfLength
            val span = mesh.maxZ - mesh.minZ
            val range = if (span > 1e-4f) span else 1f
            val count = mesh.vertexCount
            for (i in 0 until count) {
                val x = mesh.vertices[i * 3]
                val y = mesh.vertices[i * 3 + 1]
                val z = mesh.vertices[i * 3 + 2]
                screenX[i] = view.x(x, y, z)
                screenY[i] = view.y(x, y, z)
                sceneZ[i] = view.depth(x, y, z)

                val t = if (span > 1e-4f) ((z - mesh.minZ) / range).coerceIn(0f, 1f) else 0.5f
                val base = ramp(style.palette, t)
                var nx = mesh.normals[i * 3]
                var ny = mesh.normals[i * 3 + 1]
                var nz = mesh.normals[i * 3 + 2]
                // Turn the normal towards the eye so a sheet seen from below is shaded, not black.
                if (nx * eyeX + ny * eyeY + nz * eyeZ < 0f) {
                    nx = -nx
                    ny = -ny
                    nz = -nz
                }
                val diffuse = (nx * light.x + ny * light.y + nz * light.z).coerceAtLeast(0f)
                val hemisphere = 0.5f + 0.5f * nz
                // A gentle headlight keeps the slopes turned away from the key from going flat
                // black; it is what makes a printed surface read as a solid object.
                val headlight = (nx * eyeX + ny * eyeY + nz * eyeZ).coerceAtLeast(0f)
                val specular = (nx * hx + ny * hy + nz * hz).coerceAtLeast(0f).pow(28f) * 0.10f
                val shade = 0.50f + 0.24f * hemisphere + 0.42f * diffuse + 0.18f * headlight + specular
                red[i] = (((base shr 16) and 0xFF) / 255f * shade).coerceIn(0f, 1f)
                green[i] = (((base shr 8) and 0xFF) / 255f * shade).coerceIn(0f, 1f)
                blue[i] = ((base and 0xFF) / 255f * shade).coerceIn(0f, 1f)
            }
        }

        /** One Gouraud-shaded, Z-buffered triangle. */
        private fun triangle(
            ia: Int,
            ib: Int,
            ic: Int,
            screenX: FloatArray,
            screenY: FloatArray,
            sceneZ: FloatArray,
            red: FloatArray,
            green: FloatArray,
            blue: FloatArray,
        ) {
            if (cancelled()) return
            val x0 = screenX[ia]
            val y0 = screenY[ia]
            val x1 = screenX[ib]
            val y1 = screenY[ib]
            val x2 = screenX[ic]
            val y2 = screenY[ic]
            val area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
            if (!area.isFinite() || abs(area) < 1e-4f) return

            val minX = max(0, floor(min(x0, min(x1, x2))).toInt())
            val maxX = min(width - 1, ceil(max(x0, max(x1, x2))).toInt())
            val minY = max(0, floor(min(y0, min(y1, y2))).toInt())
            val maxY = min(height - 1, ceil(max(y0, max(y1, y2))).toInt())
            if (minX > maxX || minY > maxY) return

            // Edge functions, oriented so "inside" is always positive: the sign of the area is
            // folded into the seed and the increments once, not corrected per pixel.
            // The edge functions are negative inside a counter-clockwise triangle, so the sign of
            // the area decides which way to turn them; after this, "inside" is always positive.
            val flip = area > 0f
            val inverse = if (flip) -1f / area else 1f / area
            var stepX0 = y2 - y1
            var stepY0 = -(x2 - x1)
            var stepX1 = y0 - y2
            var stepY1 = -(x0 - x2)
            var stepX2 = y1 - y0
            var stepY2 = -(x1 - x0)
            if (flip) {
                stepX0 = -stepX0
                stepY0 = -stepY0
                stepX1 = -stepX1
                stepY1 = -stepY1
                stepX2 = -stepX2
                stepY2 = -stepY2
            }

            val seedX = minX + 0.5f
            val seedY = minY + 0.5f
            var row0 = (seedX - x1) * (y2 - y1) - (seedY - y1) * (x2 - x1)
            var row1 = (seedX - x2) * (y0 - y2) - (seedY - y2) * (x0 - x2)
            var row2 = (seedX - x0) * (y1 - y0) - (seedY - y0) * (x1 - x0)
            if (flip) {
                row0 = -row0
                row1 = -row1
                row2 = -row2
            }

            val z0 = sceneZ[ia]
            val z1 = sceneZ[ib]
            val z2 = sceneZ[ic]
            val r0 = red[ia]
            val r1 = red[ib]
            val r2 = red[ic]
            val g0 = green[ia]
            val g1 = green[ib]
            val g2 = green[ic]
            val b0 = blue[ia]
            val b1 = blue[ib]
            val b2 = blue[ic]

            var py = minY
            while (py <= maxY) {
                var e0 = row0
                var e1 = row1
                var e2 = row2
                val base = py * width
                var px = minX
                while (px <= maxX) {
                    if (e0 >= 0f && e1 >= 0f && e2 >= 0f) {
                        val w0 = e0 * inverse
                        val w1 = e1 * inverse
                        val w2 = 1f - w0 - w1
                        val z = w0 * z0 + w1 * z1 + w2 * z2
                        val index = base + px
                        if (z < depth[index]) {
                            depth[index] = z
                            val r = (w0 * r0 + w1 * r1 + w2 * r2).coerceIn(0f, 1f)
                            val g = (w0 * g0 + w1 * g1 + w2 * g2).coerceIn(0f, 1f)
                            val b = (w0 * b0 + w1 * b1 + w2 * b2).coerceIn(0f, 1f)
                            color[index] = (0xFF shl 24) or
                                ((r * 255f + 0.5f).toInt() shl 16) or
                                ((g * 255f + 0.5f).toInt() shl 8) or
                                (b * 255f + 0.5f).toInt()
                        }
                    }
                    e0 += stepX0
                    e1 += stepX1
                    e2 += stepX2
                    px++
                }
                row0 += stepY0
                row1 += stepY1
                row2 += stepY2
                py++
            }
        }

        /**
         * The mesh lines, each hiding behind the sheet where the sheet is in front of it.
         *
         * Each quad owns its top and left edges; the last row and column add the two closing
         * edges. That draws every shared edge once instead of once per neighbouring quad, which
         * halves the wireframe's work on a phone.
         */
        private fun drawMeshLines(
            mesh: SurfaceMesh,
            screenX: FloatArray,
            screenY: FloatArray,
            sceneZ: FloatArray,
            widthPx: Float,
        ) {
            val columns = sqrt(mesh.vertexCount.toFloat()).roundToInt()
            val rows = columns - 1
            val quads = mesh.quads
            var quad = 0
            while (quad < quads.size) {
                val a = quads[quad]
                val b = quads[quad + 1]
                val c = quads[quad + 2]
                val d = quads[quad + 3]
                line(screenX[a], screenY[a], sceneZ[a], screenX[b], screenY[b], sceneZ[b], style.wire, widthPx, WIRE_BIAS, true)
                line(screenX[a], screenY[a], sceneZ[a], screenX[d], screenY[d], sceneZ[d], style.wire, widthPx, WIRE_BIAS, true)
                if (a / columns == rows - 1) {
                    line(screenX[d], screenY[d], sceneZ[d], screenX[c], screenY[c], sceneZ[c], style.wire, widthPx, WIRE_BIAS, true)
                }
                if (a % columns == rows - 1) {
                    line(screenX[b], screenY[b], sceneZ[b], screenX[c], screenY[c], sceneZ[c], style.wire, widthPx, WIRE_BIAS, true)
                }
                quad += 4
            }
        }

        /** The twelve edges of the bounding box: the perspective frame MATLAB draws. */
        private fun drawBox(view: View, domain: Float, z0: Float, z1: Float, widthPx: Float) {
            val edge = (style.axis and 0x00FFFFFF) or (0x66 shl 24)
            val xs = FloatArray(8)
            val ys = FloatArray(8)
            val zs = FloatArray(8)
            for (corner in 0 until 8) {
                val x = if (corner and 1 == 0) -domain else domain
                val y = if (corner and 2 == 0) -domain else domain
                val z = if (corner and 4 == 0) z0 else z1
                xs[corner] = view.x(x, y, z)
                ys[corner] = view.y(x, y, z)
                zs[corner] = view.depth(x, y, z)
            }
            for (pair in BOX_EDGES) {
                val a = pair[0]
                val b = pair[1]
                line(xs[a], ys[a], zs[a], xs[b], ys[b], zs[b], edge, widthPx, LINE_BIAS, false)
            }
        }

        /** The grid on the two back walls, drawn only where the surface leaves it visible. */
        private fun drawWallGrid(
            view: View,
            domain: Float,
            z0: Float,
            z1: Float,
            midZ: Float,
            xTicks: Ticks,
            yTicks: Ticks,
            zTicks: Ticks,
            unit: Float,
        ) {
            val widthPx = max(1f, 0.45f * unit)
            val xBack = if (view.depth(-domain, 0f, midZ) > view.depth(domain, 0f, midZ)) -domain else domain
            val yBack = if (view.depth(0f, -domain, midZ) > view.depth(0f, domain, midZ)) -domain else domain
            val grid = style.grid

            for (value in xTicks.values) {
                val x = value.toFloat()
                line(
                    view.x(x, yBack, z0), view.y(x, yBack, z0), view.depth(x, yBack, z0),
                    view.x(x, yBack, z1), view.y(x, yBack, z1), view.depth(x, yBack, z1),
                    grid, widthPx, LINE_BIAS, false,
                )
            }
            for (value in yTicks.values) {
                val y = value.toFloat()
                line(
                    view.x(xBack, y, z0), view.y(xBack, y, z0), view.depth(xBack, y, z0),
                    view.x(xBack, y, z1), view.y(xBack, y, z1), view.depth(xBack, y, z1),
                    grid, widthPx, LINE_BIAS, false,
                )
            }
            for (value in zTicks.values) {
                val z = value.toFloat()
                line(
                    view.x(-domain, yBack, z), view.y(-domain, yBack, z), view.depth(-domain, yBack, z),
                    view.x(domain, yBack, z), view.y(domain, yBack, z), view.depth(domain, yBack, z),
                    grid, widthPx, LINE_BIAS, false,
                )
                line(
                    view.x(xBack, -domain, z), view.y(xBack, -domain, z), view.depth(xBack, -domain, z),
                    view.x(xBack, domain, z), view.y(xBack, domain, z), view.depth(xBack, domain, z),
                    grid, widthPx, LINE_BIAS, false,
                )
            }
        }

        /**
         * The three axes at the front-bottom corner of the box, with ticks, numeric labels and the
         * X/Y/Z titles. Everything is projected and depth-tested, so a peak in front of an axis
         * covers it; the labels are drawn into the same buffer, at the depth of their anchor.
         */
        private fun drawAxes(
            view: View,
            domain: Float,
            z0: Float,
            z1: Float,
            xTicks: Ticks,
            yTicks: Ticks,
            zTicks: Ticks,
            unit: Float,
        ) {
            val axisWidth = max(1.2f, 0.8f * unit)
            val tickWidth = max(1f, 0.7f * unit)
            val tickSize = 10f * unit
            val titleSize = 12.5f * unit
            val tickAtlas = GlyphAtlas(tickSize, tickSize * 0.1f)
            val titleAtlas = GlyphAtlas(titleSize, titleSize * 0.11f)

            var cornerX = -domain
            var cornerY = -domain
            var nearest = Float.MAX_VALUE
            for (ix in 0..1) {
                for (iy in 0..1) {
                    val x = if (ix == 0) -domain else domain
                    val y = if (iy == 0) -domain else domain
                    val d = view.depth(x, y, z0)
                    if (d < nearest) {
                        nearest = d
                        cornerX = x
                        cornerY = y
                    }
                }
            }
            val sx = if (cornerX < 0f) -1f else 1f
            val sy = if (cornerY < 0f) -1f else 1f

            // The three axis edges of the box, brighter than the rest of the frame.
            line(
                view.x(cornerX, cornerY, z0), view.y(cornerX, cornerY, z0), view.depth(cornerX, cornerY, z0),
                view.x(-cornerX, cornerY, z0), view.y(-cornerX, cornerY, z0), view.depth(-cornerX, cornerY, z0),
                style.axis, axisWidth, LINE_BIAS, false,
            )
            line(
                view.x(cornerX, cornerY, z0), view.y(cornerX, cornerY, z0), view.depth(cornerX, cornerY, z0),
                view.x(cornerX, -cornerY, z0), view.y(cornerX, -cornerY, z0), view.depth(cornerX, -cornerY, z0),
                style.axis, axisWidth, LINE_BIAS, false,
            )
            line(
                view.x(cornerX, cornerY, z0), view.y(cornerX, cornerY, z0), view.depth(cornerX, cornerY, z0),
                view.x(cornerX, cornerY, z1), view.y(cornerX, cornerY, z1), view.depth(cornerX, cornerY, z1),
                style.axis, axisWidth, LINE_BIAS, false,
            )

            for (value in xTicks.values) {
                val v = value.toFloat()
                val yOut = cornerY + sy * domain * 0.06f
                line(
                    view.x(v, cornerY, z0), view.y(v, cornerY, z0), view.depth(v, cornerY, z0),
                    view.x(v, yOut, z0), view.y(v, yOut, z0), view.depth(v, yOut, z0),
                    style.axis, tickWidth, LINE_BIAS, false,
                )
                val ax = view.x(v, yOut, z0)
                val ay = view.y(v, yOut, z0)
                // The label continues along the tick itself, so it stays under its own number
                // however the camera is turned rather than drifting along the axis.
                labelAlong(
                    tickAtlas, topLabel(value, xTicks.step),
                    ax, ay,
                    ax - view.x(v, cornerY, z0), ay - view.y(v, cornerY, z0),
                    tickSize * 0.55f, style.label, view.depth(v, yOut, z0),
                )
            }

            for (value in yTicks.values) {
                val v = value.toFloat()
                val xOut = cornerX + sx * domain * 0.06f
                line(
                    view.x(cornerX, v, z0), view.y(cornerX, v, z0), view.depth(cornerX, v, z0),
                    view.x(xOut, v, z0), view.y(xOut, v, z0), view.depth(xOut, v, z0),
                    style.axis, tickWidth, LINE_BIAS, false,
                )
                val ax = view.x(xOut, v, z0)
                val ay = view.y(xOut, v, z0)
                labelAlong(
                    tickAtlas, topLabel(value, yTicks.step),
                    ax, ay,
                    ax - view.x(cornerX, v, z0), ay - view.y(cornerX, v, z0),
                    tickSize * 0.55f, style.label, view.depth(xOut, v, z0),
                )
            }

            for (value in zTicks.values) {
                // The bottom of the vertical axis sits among the ground axes' own numbers; leave
                // that corner to them rather than stacking a third label there.
                if (value - z0 < (z1 - z0) * 0.2) continue
                val v = value.toFloat()
                val xOut = cornerX + sx * domain * 0.06f
                val yOut = cornerY + sy * domain * 0.06f
                line(
                    view.x(cornerX, cornerY, v), view.y(cornerX, cornerY, v), view.depth(cornerX, cornerY, v),
                    view.x(xOut, yOut, v), view.y(xOut, yOut, v), view.depth(xOut, yOut, v),
                    style.axis, tickWidth, LINE_BIAS, false,
                )
                val ax = view.x(xOut, yOut, v)
                val ay = view.y(xOut, yOut, v)
                labelAlong(
                    tickAtlas, topLabel(value, zTicks.step),
                    ax, ay,
                    ax - view.x(cornerX, cornerY, v), ay - view.y(cornerX, cornerY, v),
                    tickSize * 0.55f, style.label, view.depth(xOut, yOut, v),
                )
            }

            // Axis titles: centred on their axes, pushed out along the axis itself and, for Z,
            // straight up from the top tick.
            val xMidX = view.x(0f, cornerY, z0)
            val xMidY = view.y(0f, cornerY, z0)
            labelAlong(
                titleAtlas, "X", xMidX, xMidY,
                view.x(0f, cornerY + sy * 0.4f, z0) - xMidX,
                view.y(0f, cornerY + sy * 0.4f, z0) - xMidY,
                titleSize * 2.2f, style.axis, view.depth(0f, cornerY, z0),
            )
            val yMidX = view.x(cornerX, 0f, z0)
            val yMidY = view.y(cornerX, 0f, z0)
            labelAlong(
                titleAtlas, "Y", yMidX, yMidY,
                view.x(cornerX + sx * 0.4f, 0f, z0) - yMidX,
                view.y(cornerX + sx * 0.4f, 0f, z0) - yMidY,
                titleSize * 2.2f, style.axis, view.depth(cornerX, 0f, z0),
            )
            val zTopX = view.x(cornerX, cornerY, z1)
            val zTopY = view.y(cornerX, cornerY, z1)
            labelAlong(
                titleAtlas, "Z", zTopX, zTopY,
                view.x(cornerX, cornerY, z1 + 0.4f) - zTopX,
                view.y(cornerX, cornerY, z1 + 0.4f) - zTopY,
                titleSize * 2.6f, style.axis, view.depth(cornerX, cornerY, z1),
            )
        }

        /** A label pushed [gap] pixels along [dirX], [dirY] from its anchor. */
        private fun labelAlong(
            atlas: GlyphAtlas,
            text: String,
            anchorX: Float,
            anchorY: Float,
            dirX: Float,
            dirY: Float,
            gap: Float,
            argb: Int,
            z: Float,
        ) {
            val length = sqrt(dirX * dirX + dirY * dirY).coerceAtLeast(1e-3f)
            atlas.draw(this, text, anchorX + dirX / length * gap, anchorY + dirY / length * gap, argb, z)
        }

        /**
         * A thick, antialiased line in screen space, carrying each endpoint's depth. [strict]
         * keeps the wireframe from drawing the same line twice: the first pass owns the pixel.
         *
         * The scan follows the segment's major axis and touches only the few pixels within its
         * half-width, rather than every pixel of the segment's bounding box: a diagonal line's
         * box is mostly empty, and on a low-end CPU that empty area cost more than the surface.
         * Away from the endpoints the distance to the line is the perpendicular one (a single
         * multiply, no square root); only the handful of cap columns pay for the Euclidean form.
         */
        private fun line(
            ax: Float,
            ay: Float,
            az: Float,
            bx: Float,
            by: Float,
            bz: Float,
            argb: Int,
            lineWidth: Float,
            bias: Float,
            strict: Boolean,
        ) {
            if (cancelled()) return
            val dx = bx - ax
            val dy = by - ay
            val lengthSquared = dx * dx + dy * dy
            if (lengthSquared < 1e-4f) return
            val length = sqrt(lengthSquared)
            val inverseLength = 1f / length
            val ux = dx * inverseLength
            val uy = dy * inverseLength
            val half = lineWidth * 0.5f + 0.5f
            val reach = half + 0.5f
            val sourceAlpha = ((argb ushr 24) and 0xFF) / 255f
            if (sourceAlpha <= 0f) return
            val zDelta = bz - az

            if (abs(dx) >= abs(dy)) {
                val firstPx = max(0, floor(min(ax, bx) - reach).toInt())
                val lastPx = min(width - 1, ceil(max(ax, bx) + reach).toInt())
                var px = firstPx
                while (px <= lastPx) {
                    val cx = px + 0.5f
                    // The same projection as the segment equation, but along one axis only.
                    val along = (cx - ax) * dx / lengthSquared
                    val t2 = along.coerceIn(0f, 1f)
                    val qy = ay + dy * t2
                    val firstRow = max(0, floor(qy - reach).toInt())
                    val lastRow = min(height - 1, ceil(qy + reach).toInt())
                    val base = firstRow * width
                    val z = az + zDelta * t2 - bias
                    var index = base + px
                    var py = firstRow
                    while (py <= lastRow) {
                        val cy = py + 0.5f
                        // On the body the perpendicular distance is exact; at a clamped end the
                        // nearest point is the endpoint itself.
                        val distance = if (t2 > 0f && t2 < 1f) {
                            abs((cx - ax) * uy - (cy - ay) * ux)
                        } else {
                            val qx = cx - (ax + dx * t2)
                            val ry = cy - qy
                            sqrt(qx * qx + ry * ry)
                        }
                        val coverage = (half - distance).coerceIn(0f, 1f)
                        if (coverage > 0f) {
                            if ((!strict || z < depth[index]) && z <= depth[index]) {
                                depth[index] = z
                                color[index] = blend(color[index], argb, sourceAlpha * coverage)
                            }
                        }
                        py++
                        index += width
                    }
                    px++
                }
            } else {
                val firstPy = max(0, floor(min(ay, by) - reach).toInt())
                val lastPy = min(height - 1, ceil(max(ay, by) + reach).toInt())
                var py = firstPy
                while (py <= lastPy) {
                    val cy = py + 0.5f
                    val along = (cy - ay) * dy / lengthSquared
                    val t = along.coerceIn(0f, 1f)
                    val qx = ax + dx * t
                    val firstCol = max(0, floor(qx - reach).toInt())
                    val lastCol = min(width - 1, ceil(qx + reach).toInt())
                    val base = py * width
                    val z = az + zDelta * t - bias
                    var px = firstCol
                    while (px <= lastCol) {
                        val cx = px + 0.5f
                        val distance = if (t > 0f && t < 1f) {
                            abs((cx - ax) * uy - (cy - ay) * ux)
                        } else {
                            val rx = cx - qx
                            val qy = cy - (ay + dy * t)
                            sqrt(rx * rx + qy * qy)
                        }
                        val coverage = (half - distance).coerceIn(0f, 1f)
                        if (coverage > 0f) {
                            val index = base + px
                            if ((!strict || z < depth[index]) && z <= depth[index]) {
                                depth[index] = z
                                color[index] = blend(color[index], argb, sourceAlpha * coverage)
                            }
                        }
                        px++
                    }
                    py++
                }
            }
        }

        fun downsample(targetWidth: Int, targetHeight: Int, samples: Int): RasterImage {
            val out = IntArray(targetWidth * targetHeight)
            val total = samples * samples
            var index = 0
            for (y in 0 until targetHeight) {
                for (x in 0 until targetWidth) {
                    var r = 0
                    var g = 0
                    var b = 0
                    for (dy in 0 until samples) {
                        val row = (y * samples + dy) * width + x * samples
                        for (dx in 0 until samples) {
                            val c = color[row + dx]
                            r += (c shr 16) and 0xFF
                            g += (c shr 8) and 0xFF
                            b += c and 0xFF
                        }
                    }
                    out[index++] = (0xFF shl 24) or ((r / total) shl 16) or ((g / total) shl 8) or (b / total)
                }
            }
            return RasterImage(targetWidth, targetHeight, out)
        }
    }

    /** The scene's one light: above and over the viewer's left shoulder. */
    private val LIGHT = Vec3(-0.45f, -0.6f, 0.66f).normalized()

    /** Pairs of box-corner indices differing by one bit: the twelve edges of the frame. */
    private val BOX_EDGES = arrayOf(
        intArrayOf(0, 1), intArrayOf(2, 3), intArrayOf(4, 5), intArrayOf(6, 7),
        intArrayOf(0, 2), intArrayOf(1, 3), intArrayOf(4, 6), intArrayOf(5, 7),
        intArrayOf(0, 4), intArrayOf(1, 5), intArrayOf(2, 6), intArrayOf(3, 7),
    )

    /** The orthographic camera as the rasteriser needs it: project, and read depth. */
    private class View(
        val matrix: FloatArray,
        val zoom: Float,
        val centreX: Float,
        val centreY: Float,
        val centreZ: Float,
    ) {
        fun x(x: Float, y: Float, z: Float): Float =
            centreX + (matrix[0] * x + matrix[1] * y + matrix[2] * (z - centreZ)) * zoom

        fun y(x: Float, y: Float, z: Float): Float =
            centreY - (matrix[8] * x + matrix[9] * y + matrix[10] * (z - centreZ)) * zoom

        fun depth(x: Float, y: Float, z: Float): Float =
            matrix[4] * x + matrix[5] * y + matrix[6] * z
    }

    private fun blend(dst: Int, src: Int, alpha: Float): Int {
        if (alpha >= 1f) return src
        val a = alpha.coerceIn(0f, 1f)
        val inverse = 1f - a
        val r = (((src shr 16) and 0xFF) * a + ((dst shr 16) and 0xFF) * inverse).roundToInt().coerceIn(0, 255)
        val g = (((src shr 8) and 0xFF) * a + ((dst shr 8) and 0xFF) * inverse).roundToInt().coerceIn(0, 255)
        val b = ((src and 0xFF) * a + (dst and 0xFF) * inverse).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * A tick's text: as many decimals as its spacing needs, and no trailing zeros. The same rule
     * the 2D plot uses, so the two graphs read alike.
     */
    private fun topLabel(value: Double, step: Double): String {
        if (abs(value) < step * 1e-9) return "0"
        val magnitude = abs(value)
        if (magnitude >= 1e6 || magnitude < 1e-4) return "%.0e".format(Locale.US, value)
        val decimals = if (step >= 1.0) 0 else ceil(-log10(step)).toInt().coerceIn(0, 4)
        val text = "%.${decimals}f".format(Locale.US, value)
        return if ('.' in text) text.trimEnd('0').trimEnd('.') else text
    }

    /**
     * A stroke font for the few characters an axis needs, rasterised to coverage masks once per
     * size and then blitted label by label. Vector strokes keep the numbers crisp at any density,
     * and the masks stay inside the Z-buffer, so a label behind a peak is covered by it.
     */
    private class GlyphAtlas(private val size: Float, private val stroke: Float) {

        private val padding = stroke * 0.5f + 1.5f
        private val masks = HashMap<Char, GlyphMask>()

        fun draw(frame: Frame, text: String, x: Float, y: Float, argb: Int, z: Float) {
            val width = textWidth(text)
            var pen = x - width * 0.5f
            val top = y - size * 0.5f
            val sourceAlpha = ((argb ushr 24) and 0xFF) / 255f
            if (sourceAlpha <= 0f) return
            for (character in text) {
                val mask = mask(character)
                val left = (pen - padding).roundToInt()
                val maskTop = (top - padding).roundToInt()
                var row = 0
                while (row < mask.height) {
                    val py = maskTop + row
                    if (py in 0 until frame.height) {
                        val base = py * frame.width
                        var col = 0
                        while (col < mask.width) {
                            val coverage = (mask.coverage[row * mask.width + col].toInt() and 0xFF) / 255f
                            if (coverage > 0f) {
                                val px = left + col
                                if (px in 0 until frame.width) {
                                    val index = base + px
                                    if (z - LABEL_BIAS <= frame.depth[index]) {
                                        frame.color[index] = blend(frame.color[index], argb, sourceAlpha * coverage)
                                    }
                                }
                            }
                            col++
                        }
                    }
                    row++
                }
                pen += advance(character) * size
            }
        }

        private fun textWidth(text: String): Float {
            if (text.isEmpty()) return 0f
            var width = 0f
            for (character in text) width += advance(character) * size
            return width - GAP * size
        }

        private fun advance(character: Char): Float = (glyphWidth(character) + GAP)

        private fun mask(character: Char): GlyphMask =
            masks.getOrPut(character) { build(character) }

        private fun build(character: Char): GlyphMask {
            val glyphWidth = glyphWidth(character)
            val maskWidth = ceil(glyphWidth * size + padding * 2f).toInt().coerceAtLeast(1)
            val maskHeight = ceil(size + padding * 2f).toInt().coerceAtLeast(1)
            val coverage = FloatArray(maskWidth * maskHeight)
            val half = stroke * 0.5f
            for (polyline in polylines(character)) {
                var point = 0
                while (point + 3 < polyline.size) {
                    val x0 = padding + polyline[point] * size
                    val y0 = padding + polyline[point + 1] * size
                    val x1 = padding + polyline[point + 2] * size
                    val y1 = padding + polyline[point + 3] * size
                    val minX = max(0, floor(min(x0, x1) - half - 1f).toInt())
                    val maxX = min(maskWidth - 1, ceil(max(x0, x1) + half + 1f).toInt())
                    val minY = max(0, floor(min(y0, y1) - half - 1f).toInt())
                    val maxY = min(maskHeight - 1, ceil(max(y0, y1) + half + 1f).toInt())
                    val dx = x1 - x0
                    val dy = y1 - y0
                    val lengthSquared = dx * dx + dy * dy
                    if (lengthSquared < 1e-4f) {
                        point += 2
                        continue
                    }
                    var py = minY
                    while (py <= maxY) {
                        val cy = py + 0.5f
                        var px = minX
                        while (px <= maxX) {
                            val cx = px + 0.5f
                            val t = (((cx - x0) * dx + (cy - y0) * dy) / lengthSquared).coerceIn(0f, 1f)
                            val qx = cx - (x0 + dx * t)
                            val qy = cy - (y0 + dy * t)
                            val distance = sqrt(qx * qx + qy * qy)
                            val cover = (half + 0.5f - distance).coerceIn(0f, 1f)
                            if (cover > coverage[py * maskWidth + px]) coverage[py * maskWidth + px] = cover
                            px++
                        }
                        py++
                    }
                    point += 2
                }
            }
            val bytes = ByteArray(coverage.size) { i -> (coverage[i] * 255f).roundToInt().toByte() }
            return GlyphMask(maskWidth, maskHeight, bytes)
        }
    }

    private class GlyphMask(val width: Int, val height: Int, val coverage: ByteArray)

    private const val GAP = 0.16f

    private fun glyphWidth(character: Char): Float = when (character) {
        '.' -> 0.30f
        else -> 0.62f
    }

    private fun polylines(character: Char): List<FloatArray> = when (character) {
        '0' -> listOf(
            poly(0.31f, 0f, 0.53f, 0.10f, 0.62f, 0.34f, 0.62f, 0.66f, 0.53f, 0.90f, 0.31f, 1f, 0.09f, 0.90f, 0f, 0.66f, 0f, 0.34f, 0.09f, 0.10f, 0.31f, 0f),
        )
        '1' -> listOf(
            poly(0.10f, 0.22f, 0.34f, 0.02f, 0.34f, 1f),
            poly(0.08f, 1f, 0.60f, 1f),
        )
        '2' -> listOf(
            poly(0.04f, 0.24f, 0.10f, 0.08f, 0.26f, 0f, 0.44f, 0.02f, 0.58f, 0.14f, 0.60f, 0.30f, 0.52f, 0.48f, 0.34f, 0.66f, 0.04f, 1f, 0.62f, 1f),
        )
        '3' -> listOf(
            poly(0.06f, 0.10f, 0.24f, 0f, 0.46f, 0.02f, 0.58f, 0.16f, 0.56f, 0.34f, 0.42f, 0.46f, 0.26f, 0.50f),
            poly(0.26f, 0.50f, 0.46f, 0.54f, 0.58f, 0.70f, 0.56f, 0.88f, 0.42f, 1f, 0.22f, 1f, 0.06f, 0.92f),
        )
        '4' -> listOf(
            poly(0.44f, 1f, 0.44f, 0f, 0.02f, 0.66f, 0.62f, 0.66f),
        )
        '5' -> listOf(
            poly(0.58f, 0f, 0.14f, 0f, 0.10f, 0.42f),
            poly(0.10f, 0.42f, 0.30f, 0.36f, 0.48f, 0.40f, 0.58f, 0.58f, 0.56f, 0.82f, 0.40f, 1f, 0.18f, 1f, 0.06f, 0.92f),
        )
        '6' -> listOf(
            poly(0.52f, 0.02f, 0.32f, 0f, 0.14f, 0.12f, 0.06f, 0.36f, 0.06f, 0.70f, 0.16f, 0.94f, 0.34f, 1f, 0.50f, 0.92f, 0.58f, 0.74f, 0.52f, 0.56f, 0.36f, 0.48f, 0.18f, 0.54f, 0.06f, 0.70f),
        )
        '7' -> listOf(
            poly(0.04f, 0f, 0.60f, 0f, 0.26f, 1f),
        )
        '8' -> listOf(
            poly(0.31f, 0f, 0.50f, 0.06f, 0.56f, 0.20f, 0.50f, 0.34f, 0.31f, 0.42f, 0.12f, 0.34f, 0.06f, 0.20f, 0.12f, 0.06f, 0.31f, 0f),
            poly(0.31f, 0.42f, 0.52f, 0.50f, 0.60f, 0.68f, 0.54f, 0.88f, 0.34f, 1f, 0.14f, 0.94f, 0.02f, 0.76f, 0.06f, 0.56f, 0.31f, 0.42f),
        )
        '9' -> listOf(
            poly(0.10f, 0.98f, 0.30f, 1f, 0.48f, 0.88f, 0.56f, 0.64f, 0.56f, 0.30f, 0.46f, 0.06f, 0.28f, 0f, 0.12f, 0.08f, 0.04f, 0.26f, 0.10f, 0.44f, 0.26f, 0.52f, 0.44f, 0.46f, 0.56f, 0.30f),
        )
        '-' -> listOf(
            poly(0.08f, 0.54f, 0.54f, 0.54f),
        )
        '.' -> listOf(
            poly(0.28f, 0.97f, 0.36f, 0.97f),
        )
        'X' -> listOf(
            poly(0.02f, 0f, 0.60f, 1f),
            poly(0.60f, 0f, 0.02f, 1f),
        )
        'Y' -> listOf(
            poly(0.02f, 0f, 0.31f, 0.50f, 0.60f, 0f),
            poly(0.31f, 0.50f, 0.31f, 1f),
        )
        'Z' -> listOf(
            poly(0.04f, 0f, 0.58f, 0f, 0.04f, 1f, 0.60f, 1f),
        )
        else -> listOf(poly(0.08f, 0.54f, 0.54f, 0.54f))
    }

    private fun poly(vararg values: Float): FloatArray = values
}
