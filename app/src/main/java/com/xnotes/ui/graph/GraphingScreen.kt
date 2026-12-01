package com.xnotes.ui.graph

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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.graph.LatexMath
import com.xnotes.core.graph.MathExpression
import com.xnotes.core.graph.Viewport2D
import com.xnotes.platform.GraphingStore
import com.xnotes.ui.KnowledgeTopBar
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

/** On screens at least this wide the panel sits beside the plot instead of above it. */
private const val WIDE_WIDTH_DP = 720

/** How long a moving window settles before it is written to disk. */
private const val SAVE_DELAY_MS = 500L

/**
 * The grapher: the equation panel and the 2D canvas, the panel above the plot on a phone and
 * beside it on a wide screen. The window survives a visit (and a restart) through [GraphingStore].
 */
@Composable
internal fun GraphingScreen(
    store: GraphingStore,
    onBackToHome: () -> Unit,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
) {
    val palette = LocalPalette.current
    val emptyText = stringResource(R.string.graph_empty)
    val threeDText = stringResource(R.string.graph_3d_soon)

    var text by remember(store) { mutableStateOf(store.equation) }
    var plotted by remember(store) { mutableStateOf(restoredCurve(store.equation)) }
    var error by remember(store) { mutableStateOf<String?>(null) }
    var notice by remember(store) { mutableStateOf<String?>(null) }

    fun commit(equation: String) {
        val trimmed = equation.trim()
        if (trimmed.isEmpty()) {
            plotted = null
            error = null
            notice = null
            return
        }
        when (val result = LatexMath.parse(trimmed)) {
            is LatexMath.Result.Failure -> {
                error = result.message
                notice = null
            }
            is LatexMath.Result.Success -> {
                error = null
                store.setEquation(trimmed)
                store.setKind(result.dimension.kind)
                store.save()
                if (result.dimension == LatexMath.Dimension.THREE_D) {
                    plotted = null
                    notice = threeDText
                } else {
                    plotted = result.expression
                    notice = null
                }
            }
        }
    }

    // A pan moves the window many times a second; only the window it settles on is written.
    LaunchedEffect(store) {
        snapshotFlow { store.viewport }
            .drop(1)
            .collectLatest {
                delay(SAVE_DELAY_MS)
                store.save()
            }
    }

    Column(Modifier.fillMaxSize()) {
        KnowledgeTopBar(
            title = stringResource(R.string.graphing),
            subtitle = stringResource(R.string.graphing_subtitle),
            onBack = onBackToHome,
            sidebarOpen = sidebarOpen,
            onShowSidebar = onShowSidebar,
            actions = {
                IconButton(onClick = { store.resetViewport() }, modifier = Modifier.size(44.dp)) {
                    Icon(
                        XnotesIcons.refresh,
                        stringResource(R.string.graph_reset_view),
                        tint = palette.text.toComposeColor(),
                        modifier = Modifier.size(22.dp),
                    )
                }
            },
        )

        val message = notice ?: if (plotted == null) emptyText else null
        val wide = LocalConfiguration.current.screenWidthDp >= WIDE_WIDTH_DP
        if (wide) {
            Row(
                Modifier.fillMaxWidth().weight(1f).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GraphSurface(
                    plotted,
                    { store.viewport },
                    { store.setViewport(it) },
                    message,
                    Modifier.weight(1f).fillMaxHeight(),
                )
                EquationPanel(
                    text = text,
                    onTextChange = { text = it },
                    onPlot = { commit(text) },
                    onPickExample = { example ->
                        text = example
                        commit(example)
                    },
                    error = error,
                    modifier = Modifier.width(320.dp).fillMaxHeight(),
                )
            }
        } else {
            Column(
                Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EquationPanel(
                    text = text,
                    onTextChange = { text = it },
                    onPlot = { commit(text) },
                    onPickExample = { example ->
                        text = example
                        commit(example)
                    },
                    error = error,
                )
                GraphSurface(
                    plotted,
                    { store.viewport },
                    { store.setViewport(it) },
                    message,
                    Modifier.fillMaxWidth().weight(1f),
                )
            }
        }
    }
}

/** The plot on its own, with a hint across it while there is nothing to draw. */
@Composable
private fun GraphSurface(
    expression: MathExpression?,
    viewport: () -> Viewport2D,
    onViewportChange: (Viewport2D) -> Unit,
    message: String?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    Box(modifier.clip(MaterialTheme.shapes.medium).background(palette.bg.toComposeColor())) {
        GraphCanvas2D(expression, viewport, onViewportChange, Modifier.fillMaxSize())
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

/** The curve a stored equation describes, if it is a 2D one the canvas can draw. */
private fun restoredCurve(equation: String): MathExpression? {
    if (equation.isBlank()) return null
    val result = LatexMath.parse(equation)
    return (result as? LatexMath.Result.Success)
        ?.takeIf { it.dimension == LatexMath.Dimension.TWO_D }
        ?.expression
}
