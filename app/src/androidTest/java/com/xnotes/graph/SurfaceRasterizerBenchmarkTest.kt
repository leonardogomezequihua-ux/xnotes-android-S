package com.xnotes.graph

import android.content.Intent
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.xnotes.core.graph.Camera3D
import com.xnotes.core.graph.MathExpression
import com.xnotes.core.graph.SurfaceMesh
import com.xnotes.core.graph.SurfaceRasterizer
import com.xnotes.core.graph.SurfaceStyle
import org.junit.Test

/**
 * Times the software surface rasteriser on a device, one frame at a time.
 *
 * This is a measurement harness, not a correctness test: it warms the JIT, then reports the
 * average and tail of a fixed camera/frame so a change to the renderer can be compared on the
 * same hardware. Run it with:
 *
 * ```
 * ./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.xnotes.graph.SurfaceRasterizerBenchmarkTest
 * ```
 *
 * The numbers come from the device's CPU; a low-end target means a low-end device, not a fast
 * workstation. Debug builds are measured because instrumentation needs a debuggable APK.
 */
class SurfaceRasterizerBenchmarkTest {

    private val density = InstrumentationRegistry.getInstrumentation()
        .targetContext.resources.displayMetrics.density

    @Test
    fun measureFrames() {
        // Some OEM builds freeze an instrumentation process that has no visible UI after a few
        // seconds. Opening the app's own activity keeps the process in the foreground for the
        // duration of the measurement.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val launch = Intent(Intent.ACTION_MAIN)
            .setClassName(instrumentation.targetContext, "com.xnotes.MainActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { instrumentation.startActivitySync(launch) }

        val mesh = SurfaceMesh.build(MathExpression.parse("sin(x) + cos(y)"))
        val axesOnly = SurfaceMesh(
            vertices = floatArrayOf(0f, 0f, 0f),
            normals = floatArrayOf(0f, 0f, 1f),
            quads = IntArray(0),
            domain = 5f,
            minZ = 0f,
            maxZ = 1f,
        )
        val base = SurfaceStyle(density = density)
        val wire = base.copy(wireframe = true)
        val plain = base.copy(wireframe = false)

        for ((width, height) in listOf(
            720 to 760,
            720 to 1280,
            1080 to 1500,
            1080 to 2000,
        )) {
            Log.i(TAG, "frame ${width}x$height density=$density")
            measure("axes-only 1x", axesOnly, plain, width, height, 1)
            measure("surface 1x no-wire", mesh, plain, width, height, 1)
            measure("surface 1x wire", mesh, wire, width, height, 1)
            measure("surface 2x no-wire", mesh, plain, width, height, 2)
            measure("surface 2x wire", mesh, wire, width, height, 2)
            measure("draft 0.6x", mesh, plain, width, height, 1, DRAFT_SCALE)
        }

        val coarse = SurfaceMesh.build(MathExpression.parse("sin(x) + cos(y)"), steps = 24)
        measure("steps=24 1x wire", coarse, wire, 720, 760, 1)
        measure("steps=40 1x wire", mesh, wire, 720, 760, 1)
    }

    private fun measure(
        name: String,
        mesh: SurfaceMesh,
        style: SurfaceStyle,
        width: Int,
        height: Int,
        supersample: Int,
        renderScale: Float = 1f,
    ) {
        val camera = Camera3D()
        repeat(WARMUP) {
            SurfaceRasterizer.render(mesh, camera, width, height, style, supersample, renderScale)
        }
        val times = LongArray(RUNS)
        repeat(RUNS) { run ->
            val started = System.nanoTime()
            SurfaceRasterizer.render(mesh, camera, width, height, style, supersample, renderScale)
            times[run] = System.nanoTime() - started
        }
        times.sort()
        val average = times.average() / 1_000_000.0
        val p50 = times[RUNS / 2] / 1_000_000.0
        val p95 = times[(RUNS * 95) / 100] / 1_000_000.0
        Log.i(
            TAG,
            String.format(
                "%-22s avg=%7.2fms p50=%7.2fms p95=%7.2fms min=%7.2fms max=%7.2fms",
                name, average, p50, p95,
                times.first() / 1_000_000.0,
                times.last() / 1_000_000.0,
            ),
        )
    }

    private companion object {
        const val TAG = "XNOTES_BENCH"
        const val WARMUP = 4
        const val RUNS = 15
        const val DRAFT_SCALE = 0.6f
    }
}
