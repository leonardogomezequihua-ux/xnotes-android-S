package com.xnotes.core.graph

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A point or direction in three dimensions: x and y across the ground, z up. */
data class Vec3(val x: Float, val y: Float, val z: Float) {

    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)

    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

    operator fun times(scale: Float): Vec3 = Vec3(x * scale, y * scale, z * scale)

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )

    fun length(): Float = sqrt(x * x + y * y + z * z)

    /** This direction at unit length, or [Zero] when it has none. */
    fun normalized(): Vec3 {
        val length = length()
        return if (length > 1e-6f) Vec3(x / length, y / length, z / length) else Zero
    }

    companion object {
        val Zero = Vec3(0f, 0f, 0f)
    }
}

/**
 * A 4×4 matrix in row-major order: `values[row * 4 + column]`. The 3D view only ever needs
 * rotations and translations, but the full form keeps composition ([times]) ordinary and lets a
 * transform carry its own offset.
 */
class Mat4(val values: FloatArray) {

    init {
        require(values.size == 16) { "A Mat4 has 16 entries, not ${values.size}" }
    }

    /** The matrix that applies [this] after [other]. */
    operator fun times(other: Mat4): Mat4 {
        val out = FloatArray(16)
        for (row in 0 until 4) {
            for (column in 0 until 4) {
                var sum = 0f
                for (k in 0 until 4) sum += values[row * 4 + k] * other.values[k * 4 + column]
                out[row * 4 + column] = sum
            }
        }
        return Mat4(out)
    }

    /** [point] with this matrix applied, as a position (w = 1). */
    fun transform(point: Vec3): Vec3 = Vec3(
        values[0] * point.x + values[1] * point.y + values[2] * point.z + values[3],
        values[4] * point.x + values[5] * point.y + values[6] * point.z + values[7],
        values[8] * point.x + values[9] * point.y + values[10] * point.z + values[11],
    )

    companion object {

        fun translation(x: Float, y: Float, z: Float): Mat4 = Mat4(
            floatArrayOf(
                1f, 0f, 0f, x,
                0f, 1f, 0f, y,
                0f, 0f, 1f, z,
                0f, 0f, 0f, 1f,
            ),
        )

        /** A turn about the x axis, in degrees. */
        fun rotationX(degrees: Float): Mat4 {
            val angle = Math.toRadians(degrees.toDouble())
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            return Mat4(
                floatArrayOf(
                    1f, 0f, 0f, 0f,
                    0f, c, -s, 0f,
                    0f, s, c, 0f,
                    0f, 0f, 0f, 1f,
                ),
            )
        }

        /** A turn about the vertical axis, in degrees. */
        fun rotationZ(degrees: Float): Mat4 {
            val angle = Math.toRadians(degrees.toDouble())
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            return Mat4(
                floatArrayOf(
                    c, -s, 0f, 0f,
                    s, c, 0f, 0f,
                    0f, 0f, 1f, 0f,
                    0f, 0f, 0f, 1f,
                ),
            )
        }
    }
}

/**
 * Where the 3D view stands: it orbits the origin. [yaw] turns the surface about the vertical,
 * [pitch] is how far above the ground the eye sits (0 is level with it), [zoom] is how many
 * pixels one world unit spans, and the pan shifts the whole picture in pixels.
 */
data class Camera3D(
    val yaw: Float = -35f,
    val pitch: Float = 32f,
    val zoom: Float = 46f,
    val panX: Float = 0f,
    val panY: Float = 0f,
) {
    companion object {
        const val MIN_PITCH = 4f
        const val MAX_PITCH = 88f
        const val MIN_ZOOM = 8f
        const val MAX_ZOOM = 400f
    }
}

/**
 * The orthographic projection the 3D canvas draws with: no perspective, so parallel lines stay
 * parallel and a grid of quads keeps its size wherever it sits. The camera's rotation is a yaw
 * about the vertical followed by a pitch about the screen's horizontal, which is exactly the view
 * matrix [Mat4] composes.
 */
object Projection3D {

    /** The rotation from world coordinates into the camera's frame. */
    fun viewMatrix(camera: Camera3D): Mat4 =
        Mat4.rotationX(camera.pitch) * Mat4.rotationZ(camera.yaw)

    /**
     * Projects [vertices] (x, y, z triples) into [xs], [ys] and [depths] for a canvas of [width]
     * by [height]. Screen x grows right, screen y grows down, and depth grows away from the
     * viewer, so the painter's algorithm draws the largest depth first.
     *
     * The three output arrays must hold one entry per vertex.
     */
    fun project(
        vertices: FloatArray,
        camera: Camera3D,
        width: Float,
        height: Float,
        xs: FloatArray,
        ys: FloatArray,
        depths: FloatArray,
    ) {
        val m = viewMatrix(camera).values
        val centerX = width / 2f + camera.panX
        val centerY = height / 2f + camera.panY
        var index = 0
        var vertex = 0
        while (index + 2 < vertices.size) {
            val x = vertices[index]
            val y = vertices[index + 1]
            val z = vertices[index + 2]
            val right = m[0] * x + m[1] * y + m[2] * z
            val depth = m[4] * x + m[5] * y + m[6] * z
            val up = m[8] * x + m[9] * y + m[10] * z
            xs[vertex] = centerX + right * camera.zoom
            ys[vertex] = centerY - up * camera.zoom
            depths[vertex] = depth
            index += 3
            vertex++
        }
    }
}
