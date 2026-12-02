package com.xnotes.core.graph

import kotlin.math.abs

/**
 * A grid surface `z = f(x, y)` over a square domain, with the light each quad catches already
 * folded in. A pole (a height that is not a finite number) takes its quads with it, so it leaves a
 * hole rather than a spike through the view.
 *
 * Heights are normalised as a whole: a surface that climbs far past its ground grid — `x^2 - y^2`
 * reaches 25 over a ±5 domain — is scaled down until its tallest point stands [DOMAIN] above the
 * ground, so the whole sheet fits the camera at the default zoom instead of losing its corners.
 * Flat surfaces are left at their true height.
 *
 * The mesh is built once, off the main thread, and then only projected and sorted as the camera
 * moves; its geometry never changes.
 */
class SurfaceMesh(
    /** x, y, z triples, one per grid vertex. Vertices no quad uses may hold zero. */
    val vertices: FloatArray,
    /** Four vertex indices per quad, counter-clockwise seen from above. */
    val quads: IntArray,
    /** How lit each quad is, from 0 (edge on to the light) to 1 (facing it). */
    val lighting: FloatArray,
) {
    val vertexCount: Int get() = vertices.size / 3

    val quadCount: Int get() = quads.size / 4

    companion object {
        /** Half the side of the square the surface is drawn over, in world units. */
        const val DOMAIN = 5f

        /** Cells per side. 28 × 28 quads read smooth without swamping the painter's algorithm. */
        const val STEPS = 28

        /** How tall the tallest point of the normalised surface may stand, in world units. */
        private const val HEIGHT_TARGET = DOMAIN

        /** The light the quads are shaded against, from above and over the viewer's left shoulder. */
        private val LIGHT = Vec3(-0.45f, -0.6f, 0.66f).normalized()

        /** Samples [expression] over `[-domain, domain]` on both axes. */
        fun build(expression: MathExpression, domain: Float = DOMAIN, steps: Int = STEPS): SurfaceMesh {
            val side = steps.coerceIn(4, 96)
            val count = side + 1
            val vertices = FloatArray(count * count * 3)
            val valid = BooleanArray(count * count)
            val heights = DoubleArray(count * count)
            var tallest = 0.0

            for (j in 0 until count) {
                val y = -domain + 2f * domain * j / side
                for (i in 0 until count) {
                    val x = -domain + 2f * domain * i / side
                    val z = expression.evaluate(x.toDouble(), y.toDouble())
                    val index = j * count + i
                    heights[index] = z
                    valid[index] = z.isFinite()
                    if (valid[index] && abs(z) > tallest) tallest = abs(z)
                }
            }

            // One scale for the whole sheet: a single tall peak compresses the rest, which is the
            // price of never tearing a quad out of the grid for being tall.
            val scale = if (tallest > HEIGHT_TARGET) HEIGHT_TARGET / tallest else 1.0
            for (j in 0 until count) {
                val y = -domain + 2f * domain * j / side
                for (i in 0 until count) {
                    val x = -domain + 2f * domain * i / side
                    val index = j * count + i
                    vertices[index * 3] = x
                    vertices[index * 3 + 1] = y
                    vertices[index * 3 + 2] = if (valid[index]) (heights[index] * scale).toFloat() else 0f
                }
            }

            val quads = IntArray(side * side * 4)
            val lighting = FloatArray(side * side)
            var quad = 0
            for (j in 0 until side) {
                for (i in 0 until side) {
                    val a = j * count + i
                    val b = a + 1
                    val c = b + count
                    val d = a + count
                    if (!valid[a] || !valid[b] || !valid[c] || !valid[d]) continue
                    val corner = vertexAt(vertices, a)
                    val normal = (vertexAt(vertices, b) - corner)
                        .cross(vertexAt(vertices, d) - corner)
                        .normalized()
                    quads[quad * 4] = a
                    quads[quad * 4 + 1] = b
                    quads[quad * 4 + 2] = c
                    quads[quad * 4 + 3] = d
                    lighting[quad] = 0.22f + 0.78f * abs(normal.dot(LIGHT))
                    quad++
                }
            }
            return SurfaceMesh(vertices, quads.copyOf(quad * 4), lighting.copyOf(quad))
        }

        private fun vertexAt(vertices: FloatArray, index: Int): Vec3 =
            Vec3(vertices[index * 3], vertices[index * 3 + 1], vertices[index * 3 + 2])
    }
}
