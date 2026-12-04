package com.xnotes.ui.graph

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalDensity
import com.xnotes.core.graph.Camera3D
import com.xnotes.core.graph.RasterImage
import com.xnotes.core.graph.SurfaceMesh
import com.xnotes.core.graph.SurfaceRasterizer
import com.xnotes.core.graph.SurfaceStyle
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** How far one dragged pixel turns the surface. */
private const val ORBIT_DEGREES_PER_PIXEL = 0.3f

/** The pause after the last gesture before the frame is rendered again at full sample density. */
private const val QUALITY_DELAY_MS = 110L

/**
 * Resolution of a frame drawn while the camera is moving, relative to the canvas. A third of the
 * width is a tenth of the pixels, so even a weak CPU keeps the drag fluid; the bitmap is stretched
 * back to full size until the sharp frame replaces it. That draft carries neither the wireframe
 * nor the axis ticks and numbers: on a low-end CPU those thousands of short segments and glyph
 * blits cost more than the surface itself, and they only become readable once the camera rests.
 */
private const val DRAFT_SCALE = 0.35f

/**
 * A settled 2× frame slower than this is thrown away for a 1× one. A slightly jagged edge that
 * appears at once beats a clean one the user waits for, and the device is remembered as 1×.
 */
private const val SLOW_FRAME_NANOS = 30_000_000L

/**
 * The 3D plot: the surface of `z = f(x, y)`, drawn by the software rasteriser and shown as one
 * bitmap.
 *
 * The rasteriser runs on `Dispatchers.Default`, so orbiting never blocks the UI. A gesture gets a
 * quick 1× draft first; once the camera rests, the frame is redrawn at 2× and filtered down, which
 * is what takes the stair-step off the silhouette. If that 2× frame takes longer than
 * [SLOW_FRAME_NANOS], the device is marked too slow for it and gets 1× frames instead. The camera
 * comes in as a lambda and is read in the snapshot flow and gesture block, so a drag never
 * recomposes the screen above it. Dragging with one finger turns the surface; two fingers pinch to
 * zoom and drag to move it.
 *
 * [wireframe] is read from the equation panel's toggle: off, the surface is a clean shaded sheet.
 * [antialias] is false in the panel's performance mode, which asks for 1× frames outright.
 */
@Composable
internal fun GraphCanvas3D(
    mesh: SurfaceMesh?,
    camera: () -> Camera3D,
    onCameraChange: (Camera3D) -> Unit,
    wireframe: Boolean,
    modifier: Modifier = Modifier,
    antialias: Boolean = true,
) {
    val palette = LocalPalette.current
    val density = LocalDensity.current.density
    val background = palette.bg.toComposeColor()
    val style = remember(palette, wireframe, density) {
        SurfaceStyle(
            background = background.toArgb(),
            axis = palette.textDim.toComposeColor().toArgb(),
            grid = palette.border.toComposeColor().copy(alpha = 0.4f).toArgb(),
            label = palette.textDim.toComposeColor().toArgb(),
            wire = palette.text.toComposeColor().copy(alpha = 0.5f).toArgb(),
            wireframe = wireframe,
            density = density,
        )
    }
    val draftStyle = remember(style) {
        style.copy(wireframe = false, annotations = false)
    }

    // Learned once per screen: a device that cannot draw the settled frame at 2× in time gets 1×.
    val budget = remember { SettleBudget() }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    val currentCamera by rememberUpdatedState(camera)
    val currentOnChange by rememberUpdatedState(onCameraChange)

    // A new surface (or none) makes the old picture meaningless; drop it rather than show a lie.
    LaunchedEffect(mesh) {
        if (mesh == null) frame = null
    }

    // One renderer at a time: a gesture conflates to its latest camera, so stale frames are never
    // queued, and the quick frame is replaced by the sampled one once the camera rests.
    LaunchedEffect(mesh, style, canvasSize, antialias) {
        val solid = mesh ?: return@LaunchedEffect
        val size = canvasSize
        if (size.width <= 0 || size.height <= 0) return@LaunchedEffect
        snapshotFlow { currentCamera() }
            .conflate()
            .collectLatest { cam ->
                frame = withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    SurfaceRasterizer.render(
                        solid, cam, size.width, size.height, draftStyle,
                        supersample = 1,
                        renderScale = DRAFT_SCALE,
                        isCancelled = { !context.isActive },
                    ).toImageBitmap()
                }
                delay(QUALITY_DELAY_MS)
                val samples = if (antialias && budget.antialias) 2 else 1
                val started = System.nanoTime()
                var settled = withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    SurfaceRasterizer.render(
                        solid, cam, size.width, size.height, style,
                        supersample = samples,
                        isCancelled = { !context.isActive },
                    ).toImageBitmap()
                }
                if (samples == 2 && System.nanoTime() - started > SLOW_FRAME_NANOS) {
                    // The 2× frame is already paid for, but keeping it would make every later
                    // settle just as slow: drop to 1× for this and every following frame.
                    budget.antialias = false
                    settled = withContext(Dispatchers.Default) {
                        val context = currentCoroutineContext()
                        SurfaceRasterizer.render(
                            solid, cam, size.width, size.height, style,
                            supersample = 1,
                            isCancelled = { !context.isActive },
                        ).toImageBitmap()
                    }
                }
                frame = settled
            }
    }

    Canvas(
        modifier
            .background(background)
            .clipToBounds()
            .onSizeChanged { canvasSize = it }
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
        val image = frame
        if (image != null) {
            drawImage(
                image = image,
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                filterQuality = FilterQuality.Medium,
            )
        }
    }
}

/** What the software rasteriser can afford on this device, learned from settled frames. */
private class SettleBudget {
    /** False once a 2× frame has taken too long; every later settled frame is drawn at 1×. */
    var antialias = true
}

/** The rasteriser's frame as a bitmap the canvas can draw; safe to build off the main thread. */
private fun RasterImage.toImageBitmap(): ImageBitmap =
    Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()

/** A yaw kept in (-180, 180] so a long orbit neither grows without bound nor loses its heading. */
private fun wrapDegrees(degrees: Float): Float {
    val wrapped = degrees % 360f
    return when {
        wrapped > 180f -> wrapped - 360f
        wrapped < -180f -> wrapped + 360f
        else -> wrapped
    }
}
