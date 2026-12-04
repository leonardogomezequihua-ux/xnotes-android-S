package com.xnotes.core.graph

import kotlin.math.abs

/**
 * A grid surface `z = f(x, y)` over a square domain, ready to be rasterised: its vertices, a smooth
 * normal at each one, and the quads that connect them.
 *
 * A pole (a height that is not a finite number) takes its quads with it, so it leaves a hole rather
 * than a spike through the view. Heights are normalised as a whole: a surface that climbs far past
 * its ground grid — `x^2 - y^2` reaches 25 over a ±5 domain — is scaled down until its tallest
 * point stands [DOMAIN] above the ground, so the whole sheet fits the camera at the default zoom
 * instead of losing its corners. Flat surfaces are left at their true height.
 *
 * Normals come from the central difference of the heights at each vertex. They are what gives the
 * surface its volume: the rasteriser shades every corner by the light it catches and lets the
 * triangles carry that shading smoothly across their face.
 *
 * The mesh is built once, off the main thread, and then only read; its geometry never changes.
 */
class SurfaceMesh(
    /** x, y, z triples, one per grid vertex. Vertices no quad uses may hold zero. */
    val vertices: FloatArray,
    /** Unit x, y, z normals, one per vertex, pointing up out of the sheet. */
    val normals: FloatArray,
    /** Four vertex indices per quad, counter-clockwise seen from above. */
    val quads: IntArray,
    /** Half the side of the square the surface was sampled over, in world units. */
    val domain: Float,
    /** The lowest height the sheet actually reaches, after normalisation. */
    val minZ: Float,
    /** The highest height the sheet actually reaches, after normalisation. */
    val maxZ: Float,
) {
    val vertexCount: Int get() = vertices.size / 3

    val quadCount: Int get() = quads.size / 4

    companion object {
        /** Half the side of the square the surface is drawn over, in world units. */
        const val DOMAIN = 5f

        /**
         * Cells per side. 30 × 30 quads still reads as a smooth sheet under Z-buffering while
         * costing roughly half the triangles of the old 40 × 40 grid, which is the difference
         * between a dropped frame and a smooth drag on a low-end phone.
         */
        const val STEPS = 30

        /** How tall the tallest point of the normalised surface may stand, in world units. */
        private const val HEIGHT_TARGET = DOMAIN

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
            var minZ = Float.POSITIVE_INFINITY
            var maxZ = Float.NEGATIVE_INFINITY
            for (j in 0 until count) {
                val y = -domain + 2f * domain * j / side
                for (i in 0 until count) {
                    val x = -domain + 2f * domain * i / side
                    val index = j * count + i
                    vertices[index * 3] = x
                    vertices[index * 3 + 1] = y
                    val z = if (valid[index]) (heights[index] * scale).toFloat() else 0f
                    vertices[index * 3 + 2] = z
                    if (valid[index]) {
                        if (z < minZ) minZ = z
                        if (z > maxZ) maxZ = z
                    }
                }
            }
            if (minZ > maxZ) {
                minZ = 0f
                maxZ = 0f
            }

            val quads = IntArray(side * side * 4)
            var quad = 0
            for (j in 0 until side) {
                for (i in 0 until side) {
                    val a = j * count + i
                    val b = a + 1
                    val c = b + count
                    val d = a + count
                    if (!valid[a] || !valid[b] || !valid[c] || !valid[d]) continue
                    quads[quad * 4] = a
                    quads[quad * 4 + 1] = b
                    quads[quad * 4 + 2] = c
                    quads[quad * 4 + 3] = d
                    quad++
                }
            }

            val normals = buildNormals(vertices, valid, count, side, domain)
            return SurfaceMesh(
                vertices = vertices,
                normals = normals,
                quads = quads.copyOf(quad * 4),
                domain = domain,
                minZ = minZ,
                maxZ = maxZ,
            )
        }

        /**
         * A normal at every vertex from the slope of the sheet either side of it. At a border, or
         * beside a hole, the slope is taken one-sided; where there is no slope at all the normal
         * points straight up.
         */
        private fun buildNormals(
            vertices: FloatArray,
            valid: BooleanArray,
            count: Int,
            side: Int,
            domain: Float,
        ): FloatArray {
            val normals = FloatArray(count * count * 3)
            val cell = 2f * domain / side
            for (j in 0 until count) {
                for (i in 0 until count) {
                    val index = j * count + i
                    if (!valid[index]) {
                        normals[index * 3 + 2] = 1f
                        continue
                    }
                    val left = if (i > 0 && valid[index - 1]) i - 1 else i
                    val right = if (i < side && valid[index + 1]) i + 1 else i
                    val down = if (j > 0 && valid[index - count]) j - 1 else j
                    val up = if (j < side && valid[index + count]) j + 1 else j
                    val slopeX = if (right != left) {
                        (heightAt(vertices, right, j, count) - heightAt(vertices, left, j, count)) /
                            ((right - left) * cell)
                    } else {
                        0f
                    }
                    val slopeY = if (up != down) {
                        (heightAt(vertices, i, up, count) - heightAt(vertices, i, down, count)) /
                            ((up - down) * cell)
                    } else {
                        0f
                    }
                    val normal = Vec3(-slopeX, -slopeY, 1f).normalized()
                    normals[index * 3] = normal.x
                    normals[index * 3 + 1] = normal.y
                    normals[index * 3 + 2] = normal.z
                }
            }
            return normals
        }

        private fun heightAt(vertices: FloatArray, i: Int, j: Int, count: Int): Float =
            vertices[(j * count + i) * 3 + 2]
    }
}
