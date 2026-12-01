package com.xnotes.platform

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xnotes.core.graph.PlotKind
import com.xnotes.core.graph.Viewport2D
import org.json.JSONObject

/**
 * What the grapher remembers between visits, kept beside the app's other config files as
 * `filesDir/config/graphing.json`: the last equation, its mode (2D or 3D) and the window it was
 * being looked at through. It never touches a note bundle.
 *
 * Changing the value here only changes what is on screen; [save] is what reaches the disk. The
 * screen calls it once the user settles — after a plot, or a moment after a pan stops — so a
 * gesture that moves the window sixty times a second does not write the file sixty times.
 */
class GraphingStore(private val store: JsonStore) {

    var equation by mutableStateOf("")
        private set

    var kind by mutableStateOf(PlotKind.EXPLICIT_2D)
        private set

    var viewport by mutableStateOf(Viewport2D())
        private set

    init {
        load()
    }

    /** The equation the user is working on, as typed; [save] writes it. */
    fun setEquation(text: String) {
        equation = text
    }

    /** The mode the equation parsed into: a curve over x, or a surface over x and y. */
    fun setKind(value: PlotKind) {
        kind = value
    }

    /** Moves the window on screen; the caller persists it with [save] once the gesture settles. */
    fun setViewport(value: Viewport2D) {
        viewport = value
    }

    /** Returns the window to the origin at the default zoom. */
    fun resetViewport() {
        viewport = Viewport2D()
        save()
    }

    /** Writes the equation, the mode and the window to `config/graphing.json`. */
    fun save() {
        val window = viewport
        store.write(
            JSONObject().apply {
                put("equation", equation)
                put("kind", if (kind == PlotKind.EXPLICIT_3D) "3d" else "2d")
                put("centerX", window.centerX.takeIf { it.isFinite() } ?: 0.0)
                put("centerY", window.centerY.takeIf { it.isFinite() } ?: 0.0)
                put("pxPerUnit", window.pxPerUnit.takeIf { it.isFinite() && it > 0f }?.toDouble() ?: 64.0)
            },
        )
    }

    private fun load() {
        val obj = store.read()
        equation = obj.optString("equation", "")
        kind = if (obj.optString("kind", "2d") == "3d") PlotKind.EXPLICIT_3D else PlotKind.EXPLICIT_2D
        val scale = obj.optDouble("pxPerUnit", 64.0)
        viewport = Viewport2D(
            centerX = obj.optDouble("centerX", 0.0).takeIf { it.isFinite() } ?: 0.0,
            centerY = obj.optDouble("centerY", 0.0).takeIf { it.isFinite() } ?: 0.0,
            pxPerUnit = if (scale.isFinite() && scale > 0.0) {
                scale.toFloat().coerceIn(Viewport2D.MIN_PX_PER_UNIT, Viewport2D.MAX_PX_PER_UNIT)
            } else {
                Viewport2D.DEFAULT_PX_PER_UNIT
            },
        )
    }
}
