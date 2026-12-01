package com.xnotes.core.graph

import kotlin.math.abs

/**
 * A grid surface `z = f(x, y)` over a square domain, with the light each quad catches already
 * folded in. Vertices whose height is not a finite number, or runs far off the plot, take their
 * quads with them, so a pole leaves a hole rather than a spike through the view.
 *
 * The mesh is built once, off the main thread, and then only projected and sorted as the camera
 * moves; its geometry never changes.
 */
class SurfaceMesh(
    /** x, y, z triples, one per grid vertex. Vertices no quad uses may hold NaN. */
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

        /** Heights beyond this many domains are left out: a pole is a hole, not a spike. */
        private const val HEIGHT_LIMIT = 3f

        /** The light the quads are shaded against, from above and over the viewer's left shoulder. */
        private val LIGHT = Vec3(-0.45f, -0.6f, 0.66f).normalized()

        /** Samples [expression] over `[-domain, domain]` on both axes. */
        fun build(expression: MathExpression, domain: Float = DOMAIN, steps: Int = STEPS): SurfaceMesh {
            val side = steps.coerceIn(4, 96)
            val count = side + 1
            val vertices = FloatArray(count * count * 3)
            val valid = BooleanArray(count * count)
            val limit = (domain * HEIGHT_LIMIT).toDouble()

            for (j in 0 until count) {
                val y = -domain + 2f * domain * j / side
                for (i in 0 until count) {
                    val x = -domain + 2f * domain * i / side
                    val z = expression.evaluate(x.toDouble(), y.toDouble())
                    val index = j * count + i
                    vertices[index * 3] = x
                    vertices[index * 3 + 1] = y
                    vertices[index * 3 + 2] = z.toFloat()
                    valid[index] = z.isFinite() && abs(z) <= limit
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
