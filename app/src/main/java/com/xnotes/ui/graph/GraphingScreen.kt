package com.xnotes.ui.graph

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.graph.LatexMath
import com.xnotes.core.graph.MathExpression
import com.xnotes.core.graph.PlotKind
import com.xnotes.core.graph.SurfaceMesh
import com.xnotes.platform.GraphingStore
import com.xnotes.ui.KnowledgeTopBar
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** On screens at least this wide the panel sits beside the plot instead of above it. */
private const val WIDE_WIDTH_DP = 720

/** How long a moving window settles before it is written to disk. */
private const val SAVE_DELAY_MS = 500L

/**
 * How much work the 3D plot is allowed: the grid the surface is sampled on and whether the settled
 * frame is supersampled. Balanced is the default; Performance is for phones that still stutter,
 * and Quality is for a tablet or a frame that is going into a note.
 */
internal enum class GraphQuality(val steps: Int, val antialias: Boolean) {
    BALANCED(SurfaceMesh.STEPS, true),
    PERFORMANCE(20, false),
    QUALITY(40, true),
}

/**
 * The grapher: the equation panel and the plot, the panel above it on a phone and beside it on a
 * wide screen. The 2D window and the 3D camera survive a visit (and a restart) through
 * [GraphingStore], which can also hand in an equation from the tutor's LaTeX preview.
 *
 * The field carries a [TextFieldValue] rather than a string so the math keypad can write at the
 * caret. While the field has focus the keypad takes the bottom of the screen; ABC hands typing to
 * the system keyboard and the field's `123` icon brings the keypad back.
 *
 * [onInsertGraph] takes the plot as a PNG for the note it was opened from, and is null when there
 * is no note to put it in; the button that uses it explains that rather than disappearing.
 */
@Composable
internal fun GraphingScreen(
    store: GraphingStore,
    onBackToHome: () -> Unit,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
    onInsertGraph: ((ByteArray) -> Unit)?,
) {
    val palette = LocalPalette.current
    val emptyText = stringResource(R.string.graphing_empty)
    val needs3dText = stringResource(R.string.graphing_needs_3d)
    val buildingText = stringResource(R.string.graphing_building)
    val mode = store.kind

    val restored = remember(store) { parsedExpression(store.equation) }
    var text by remember(store) {
        mutableStateOf(TextFieldValue(store.equation, TextRange(store.equation.length)))
    }
    var plotted by remember(store) { mutableStateOf(restored) }
    // A stored equation that needs the other view should say so, not silently show a blank plot.
    var error by remember(store) {
        mutableStateOf(
            if (mode == PlotKind.EXPLICIT_2D && restored?.variables?.contains("y") == true) needs3dText else null,
        )
    }

    fun commit(equation: String, kind: PlotKind) {
        val trimmed = equation.trim()
        if (trimmed.isEmpty()) {
            plotted = null
            error = null
            return
        }
        when (val result = LatexMath.parse(trimmed)) {
            is LatexMath.Result.Failure -> error = result.message
            is LatexMath.Result.Success -> {
                if (kind == PlotKind.EXPLICIT_2D && result.dimension == LatexMath.Dimension.THREE_D) {
                    error = needs3dText
                    return
                }
                error = null
                plotted = result.expression
                store.updateEquation(trimmed)
                store.save()
            }
        }
    }

    fun changeMode(kind: PlotKind) {
        store.updateKind(kind)
        store.save()
        val usesY = plotted?.variables?.contains("y") == true
        error = if (kind == PlotKind.EXPLICIT_2D && usesY) needs3dText else null
    }

    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var fieldFocused by remember { mutableStateOf(false) }
    // False while the field is read-only and the math keypad types for it; ABC turns it on.
    var abcMode by remember { mutableStateOf(false) }
    var wireframe by remember(store) { mutableStateOf(true) }
    var quality by remember(store) { mutableStateOf(GraphQuality.BALANCED) }
    LaunchedEffect(abcMode) {
        if (abcMode) keyboard?.show() else keyboard?.hide()
    }
    LaunchedEffect(fieldFocused) {
        if (!fieldFocused) abcMode = false
    }

    /** Draw what was typed and put the keyboards away, so the plot is in view. */
    fun plot() {
        commit(text.text, mode)
        abcMode = false
        focusManager.clearFocus()
    }

    // An equation handed in by the tutor's LaTeX preview is plotted once, on arrival.
    val incoming = store.request
    LaunchedEffect(incoming) {
        if (incoming != null) {
            store.updateKind(incoming.kind)
            text = TextFieldValue(incoming.latex, TextRange(incoming.latex.length))
            commit(incoming.latex, incoming.kind)
            store.consumeRequest()
        }
    }

    // The surface is sampled off the main thread; the canvas draws as soon as it lands.
    val solidExpression = if (mode == PlotKind.EXPLICIT_3D) plotted else null
    val mesh by produceState<SurfaceMesh?>(null, solidExpression, quality) {
        val expression = solidExpression
        value = if (expression == null) null else withContext(Dispatchers.Default) {
            SurfaceMesh.build(expression, steps = quality.steps)
        }
    }

    // A pan moves the view many times a second; only the view it settles on is written.
    LaunchedEffect(store) {
        snapshotFlow { store.viewport to store.camera }
            .drop(1)
            .collectLatest {
                delay(SAVE_DELAY_MS)
                store.save()
            }
    }

    val scope = rememberCoroutineScope()
    val plotLayer = rememberGraphicsLayer()
    var capturing by remember { mutableStateOf(false) }

    // The plot is recorded as it draws, so the picture is exactly what is on screen: grid, axes,
    // curve or surface. The layer is drawn back in the same pass that records it.
    val capturePlot = remember(plotLayer) {
        Modifier.drawWithContent {
            plotLayer.record { this@drawWithContent.drawContent() }
            drawLayer(plotLayer)
        }
    }

    fun insertIntoNote() {
        val deliver = onInsertGraph ?: return
        if (capturing) return
        capturing = true
        scope.launch {
            val png = try {
                val image = plotLayer.toImageBitmap()
                withContext(Dispatchers.IO) {
                    ByteArrayOutputStream().use { out ->
                        if (image.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, out)) {
                            out.toByteArray()
                        } else {
                            ByteArray(0)
                        }
                    }
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (e: Exception) {
                ByteArray(0)
            } finally {
                capturing = false
            }
            // An empty PNG still goes out: the host owns the "could not insert" message, and the
            // graph stays where it is until the note has taken the picture.
            deliver(png)
        }
    }

    val keypadVisible = fieldFocused && !abcMode
    Column(Modifier.fillMaxSize()) {
        KnowledgeTopBar(
            title = stringResource(R.string.graphing),
            subtitle = stringResource(R.string.graphing_subtitle),
            onBack = onBackToHome,
            sidebarOpen = sidebarOpen,
            onShowSidebar = onShowSidebar,
            actions = {
                IconButton(onClick = { store.resetView() }, modifier = Modifier.size(44.dp)) {
                    Icon(
                        XnotesIcons.refresh,
                        stringResource(R.string.graph_reset_view),
                        tint = palette.text.toComposeColor(),
                        modifier = Modifier.size(22.dp),
                    )
                }
            },
        )

        val plane = if (mode == PlotKind.EXPLICIT_2D) plotted?.takeIf { "y" !in it.variables } else null
        val message = when {
            mode == PlotKind.EXPLICIT_3D && plotted == null -> emptyText
            mode == PlotKind.EXPLICIT_3D && mesh == null -> buildingText
            mode == PlotKind.EXPLICIT_2D && plane == null -> emptyText
            else -> null
        }
        val wide = LocalConfiguration.current.screenWidthDp >= WIDE_WIDTH_DP
        if (wide) {
            Row(
                Modifier.fillMaxWidth().weight(1f).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GraphSurface(message, Modifier.weight(1f).fillMaxHeight().then(capturePlot)) {
                    PlotView(mode, plane, mesh, store, wireframe, quality, Modifier.fillMaxSize())
                }
                // The panel can outgrow a short landscape window once the formula preview is up;
                // scrolling keeps the last chip and the Graph button reachable.
                Column(
                    Modifier.width(320.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                ) {
                    EquationPanel(
                        text = text,
                        mode = mode,
                        onModeChange = { changeMode(it) },
                        onTextChange = { text = it },
                        onPlot = { plot() },
                        onPickExample = { example ->
                            text = TextFieldValue(example, TextRange(example.length))
                            commit(example, mode)
                        },
                        canInsert = onInsertGraph != null && !capturing,
                        onInsert = { insertIntoNote() },
                        wireframe = wireframe,
                        onToggleWireframe = { wireframe = !wireframe },
                        quality = quality,
                        onQualityChange = { quality = it },
                        mathMode = !abcMode,
                        onFocusChange = { fieldFocused = it },
                        onShowMathKeys = { abcMode = false },
                        error = error,
                    )
                }
            }
        } else {
            // While the field has focus the panel is what matters: it takes the room and scrolls,
            // and the keypad below it does the typing. Plot, and the plot returns.
            val editing = fieldFocused
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EquationPanel(
                    text = text,
                    mode = mode,
                    onModeChange = { changeMode(it) },
                    onTextChange = { text = it },
                    onPlot = { plot() },
                    onPickExample = { example ->
                        text = TextFieldValue(example, TextRange(example.length))
                        commit(example, mode)
                    },
                    canInsert = onInsertGraph != null && !capturing,
                    onInsert = { insertIntoNote() },
                    wireframe = wireframe,
                    onToggleWireframe = { wireframe = !wireframe },
                    quality = quality,
                    onQualityChange = { quality = it },
                    mathMode = !abcMode,
                    onFocusChange = { fieldFocused = it },
                    onShowMathKeys = { abcMode = false },
                    error = error,
                    modifier = if (editing) Modifier.weight(1f).verticalScroll(rememberScrollState()) else Modifier,
                )
                if (!editing) {
                    GraphSurface(message, Modifier.fillMaxWidth().weight(1f).then(capturePlot)) {
                        PlotView(mode, plane, mesh, store, wireframe, quality, Modifier.fillMaxSize())
                    }
                }
            }
        }

        if (keypadVisible) {
            MathKeypad(
                latex = text.text,
                onInsert = { snippet, cursorOffset -> text = text.insertAtCursor(snippet, cursorOffset) },
                onBackspace = { text = text.deleteBackward() },
                onAbc = { abcMode = true },
                onGraph = { plot() },
            )
        }
    }
}

/** The canvas of the mode being shown. */
@Composable
private fun PlotView(
    mode: PlotKind,
    plane: MathExpression?,
    mesh: SurfaceMesh?,
    store: GraphingStore,
    wireframe: Boolean,
    quality: GraphQuality,
    modifier: Modifier = Modifier,
) {
    if (mode == PlotKind.EXPLICIT_3D) {
        GraphCanvas3D(
            mesh = mesh,
            camera = { store.camera },
            onCameraChange = { store.updateCamera(it) },
            wireframe = wireframe,
            antialias = quality.antialias,
            modifier = modifier,
        )
    } else {
        GraphCanvas2D(
            expression = plane,
            viewport = { store.viewport },
            onViewportChange = { store.updateViewport(it) },
            modifier = modifier,
        )
    }
}

/** The plot on its own, with a hint across it while there is nothing (or nothing yet) to draw. */
@Composable
private fun GraphSurface(
    message: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val palette = LocalPalette.current
    Box(modifier.clip(MaterialTheme.shapes.medium).background(palette.bg.toComposeColor())) {
        content()
        if (message != null) {
            Text(
                message,
                color = palette.textDim.toComposeColor(),
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        }
    }
}

/** The curve a stored equation describes, when it parses. */
private fun parsedExpression(equation: String): MathExpression? {
    if (equation.isBlank()) return null
    val result = LatexMath.parse(equation)
    return (result as? LatexMath.Result.Success)?.expression
}
