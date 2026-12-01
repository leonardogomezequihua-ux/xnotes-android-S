package com.xnotes.platform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xnotes.core.graph.Camera3D
import com.xnotes.core.graph.PlotKind
import com.xnotes.core.graph.Viewport2D
import org.json.JSONObject

/** An equation handed in from elsewhere (the tutor's LaTeX preview), waiting to be plotted. */
data class PlotRequest(val latex: String, val kind: PlotKind, val id: Long)

/**
 * What the grapher remembers between visits, kept beside the app's other config files as
 * `filesDir/config/graphing.json`: the last equation, its mode (2D or 3D), the window it was being
 * looked at through, and the 3D camera. It never touches a note bundle.
 *
 * Changing a value here only changes what is on screen; [save] is what reaches the disk. The
 * screen calls it once the user settles — after a plot, or a moment after a gesture stops — so a
 * drag that moves the view sixty times a second does not write the file sixty times.
 */
class GraphingStore(private val store: JsonStore) {

    var equation by mutableStateOf("")
        private set

    var kind by mutableStateOf(PlotKind.EXPLICIT_2D)
        private set

    var viewport by mutableStateOf(Viewport2D())
        private set

    var camera by mutableStateOf(Camera3D())
        private set

    /** An equation another screen asked to plot; the grapher answers it and reports it done. */
    var request by mutableStateOf<PlotRequest?>(null)
        private set

    private var requestCount = 0L

    init {
        load()
    }

    /** The equation the user is working on, as typed; [save] writes it. */
    fun updateEquation(text: String) {
        equation = text
    }

    /** The mode the user is looking at: a curve over x, or a surface over x and y. */
    fun updateKind(value: PlotKind) {
        kind = value
    }

    /** Moves the 2D window on screen; the caller persists it with [save] once the gesture settles. */
    fun updateViewport(value: Viewport2D) {
        viewport = value
    }

    /** Turns the 3D camera; the caller persists it with [save] once the gesture settles. */
    fun updateCamera(value: Camera3D) {
        camera = value
    }

    /** Asks the grapher to plot [latex] in [kind] the next time it is on screen. */
    fun requestPlot(latex: String, kind: PlotKind) {
        request = PlotRequest(latex, kind, ++requestCount)
    }

    /** Marks the handed-in equation as answered, so it is not plotted a second time. */
    fun consumeRequest() {
        request = null
    }

    /** Returns both views to the origin at their default zoom. */
    fun resetView() {
        viewport = Viewport2D()
        camera = Camera3D()
        save()
    }

    /** Writes the equation, the mode, the 2D window and the 3D camera to `config/graphing.json`. */
    fun save() {
        val window = viewport
        val view = camera
        store.write(
            JSONObject().apply {
                put("equation", equation)
                put("kind", if (kind == PlotKind.EXPLICIT_3D) "3d" else "2d")
                put("centerX", finite(window.centerX, 0.0))
                put("centerY", finite(window.centerY, 0.0))
                put("pxPerUnit", window.pxPerUnit.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: 64.0)
                put(
                    "camera",
                    JSONObject().apply {
                        put("yaw", finite(view.yaw.toDouble(), -35.0))
                        put("pitch", finite(view.pitch.toDouble(), 32.0))
                        put("zoom", finite(view.zoom.toDouble(), 46.0))
                        put("panX", finite(view.panX.toDouble(), 0.0))
                        put("panY", finite(view.panY.toDouble(), 0.0))
                    },
                )
            },
        )
    }

    private fun load() {
        val obj = store.read()
        equation = obj.optString("equation", "")
        kind = if (obj.optString("kind", "2d") == "3d") PlotKind.EXPLICIT_3D else PlotKind.EXPLICIT_2D

        val scale = obj.optDouble("pxPerUnit", 64.0)
        viewport = Viewport2D(
            centerX = finite(obj.optDouble("centerX", 0.0), 0.0),
            centerY = finite(obj.optDouble("centerY", 0.0), 0.0),
            pxPerUnit = if (scale.isFinite() && scale > 0.0) {
                scale.toFloat().coerceIn(Viewport2D.MIN_PX_PER_UNIT, Viewport2D.MAX_PX_PER_UNIT)
            } else {
                Viewport2D.DEFAULT_PX_PER_UNIT
            },
        )

        val stored = obj.optJSONObject("camera")
        if (stored != null) {
            camera = Camera3D(
                yaw = finite(stored.optDouble("yaw", -35.0), -35.0).toFloat(),
                pitch = finite(stored.optDouble("pitch", 32.0), 32.0).toFloat()
                    .coerceIn(Camera3D.MIN_PITCH, Camera3D.MAX_PITCH),
                zoom = finite(stored.optDouble("zoom", 46.0), 46.0).toFloat()
                    .coerceIn(Camera3D.MIN_ZOOM, Camera3D.MAX_ZOOM),
                panX = finite(stored.optDouble("panX", 0.0), 0.0).toFloat(),
                panY = finite(stored.optDouble("panY", 0.0), 0.0).toFloat(),
            )
        }
    }

    private fun finite(value: Double, fallback: Double): Double = if (value.isFinite()) value else fallback
}
