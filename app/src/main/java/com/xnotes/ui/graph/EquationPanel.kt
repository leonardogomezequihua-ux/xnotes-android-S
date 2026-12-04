package com.xnotes.ui.graph

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.graph.LatexMath
import com.xnotes.core.graph.PlotKind
import com.xnotes.latex.LatexEngine
import com.xnotes.ui.ButtonKind
import com.xnotes.ui.LatexFormulaImage
import com.xnotes.ui.PanelCaption
import com.xnotes.ui.PanelCard
import com.xnotes.ui.PanelChip
import com.xnotes.ui.SheetButton
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Curves offered as one-tap chips in 2D; plain algebra and LaTeX are both read by the parser. */
private val EXAMPLES_2D = listOf(
    "sin(x)",
    "x^2",
    "\\frac{1}{x}",
    "\\sqrt{x}",
    "tan(x)",
    "e^(-x^2)",
)

/** Surfaces offered as one-tap chips in 3D. */
private val EXAMPLES_3D = listOf(
    "sin(x) + cos(y)",
    "x^2 - y^2",
    "sin(x*y)",
    "\\sqrt{x^2 + y^2}",
    "e^(-x^2 - y^2)",
)

/** How long the field rests before the preview is set: live enough, and it skips half-typed commands. */
private const val PREVIEW_DEBOUNCE_MS = 200L

/** The point size the preview is set at; the paper strip scales a wide formula down to fit. */
private const val PREVIEW_SIZE_PT = 18.0

/**
 * The equation field: the 2D/3D mode, the equation set on paper, what to plot, a few one-tap
 * examples, and the button that draws it. The panel owns no state — the screen keeps the draft and
 * the mode so a chip can plot the text it just set.
 *
 * In math mode the field is read-only and the keypad does the typing; the ABC key on the keypad
 * leaves math mode so the system keyboard can, and the field's trailing `123` leads back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EquationPanel(
    text: TextFieldValue,
    mode: PlotKind,
    onModeChange: (PlotKind) -> Unit,
    onTextChange: (TextFieldValue) -> Unit,
    onPlot: () -> Unit,
    onPickExample: (String) -> Unit,
    /** The plot can go back to the note it was opened from; false when there is no such note. */
    canInsert: Boolean,
    onInsert: () -> Unit,
    /** Whether the 3D surface draws its mesh grid over the shaded sheet. */
    wireframe: Boolean,
    onToggleWireframe: () -> Unit,
    /** How many cells the 3D mesh is sampled on and whether settled frames are supersampled. */
    quality: GraphQuality,
    onQualityChange: (GraphQuality) -> Unit,
    /** The custom keypad is the field's keyboard; false lets the system one through. */
    mathMode: Boolean,
    onFocusChange: (Boolean) -> Unit,
    onShowMathKeys: () -> Unit,
    error: String?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val examples = if (mode == PlotKind.EXPLICIT_3D) EXAMPLES_3D else EXAMPLES_2D
    val mathKeys: (@Composable () -> Unit)? = if (mathMode) null else {
        {
            TextButton(onClick = onShowMathKeys) {
                Text(
                    stringResource(R.string.graph_math_keys),
                    color = palette.accent.toComposeColor(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
    PanelCard(modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.graph_equation),
                color = palette.text.toComposeColor(),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PanelChip(
                    stringResource(R.string.graph_2d),
                    selected = mode == PlotKind.EXPLICIT_2D,
                    onClick = { onModeChange(PlotKind.EXPLICIT_2D) },
                )
                PanelChip(
                    stringResource(R.string.graph_3d),
                    selected = mode == PlotKind.EXPLICIT_3D,
                    onClick = { onModeChange(PlotKind.EXPLICIT_3D) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (text.text.isNotBlank()) {
            EquationPreview(text.text)
            Spacer(Modifier.height(8.dp))
        }
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.fillMaxWidth().onFocusChanged { onFocusChange(it.isFocused) },
            placeholder = { Text(stringResource(R.string.graph_equation_hint), fontSize = 13.sp) },
            singleLine = true,
            readOnly = mathMode,
            isError = error != null,
            trailingIcon = mathKeys,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onPlot() }),
        )
        if (error != null) {
            Spacer(Modifier.height(4.dp))
            Text(error, color = palette.danger.toComposeColor(), fontSize = 12.sp)
        }
        Spacer(Modifier.height(10.dp))
        PanelCaption(stringResource(R.string.graph_examples))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (example in examples) {
                PanelChip(example, onClick = { onPickExample(example) })
            }
        }
        if (mode == PlotKind.EXPLICIT_3D) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
                PanelChip(
                    stringResource(R.string.graph_wireframe),
                    selected = wireframe,
                    onClick = onToggleWireframe,
                )
            }
            Spacer(Modifier.height(6.dp))
            // A phone that still stutters gives up mesh cells and smoothing; a bigger screen or a
            // plot headed for a note can afford both.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (option in GraphQuality.entries) {
                    PanelChip(
                        when (option) {
                            GraphQuality.BALANCED -> stringResource(R.string.graph_quality_balanced)
                            GraphQuality.PERFORMANCE -> stringResource(R.string.graph_quality_performance)
                            GraphQuality.QUALITY -> stringResource(R.string.graph_quality_quality)
                        },
                        selected = quality == option,
                        onClick = { onQualityChange(option) },
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        SheetButton(
            stringResource(R.string.graph_plot),
            Modifier.fillMaxWidth(),
            ButtonKind.CONFIRM,
            enabled = text.text.isNotBlank(),
            onClick = onPlot,
        )
        Spacer(Modifier.height(8.dp))
        SheetButton(
            stringResource(R.string.graph_insert_note),
            Modifier.fillMaxWidth(),
            ButtonKind.PLAIN,
            enabled = canInsert,
            onClick = onInsert,
        )
        if (!canInsert) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.graph_insert_needs_note),
                color = palette.textDim.toComposeColor(),
                fontSize = 11.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/**
 * The right-hand side of the equation as the app's LaTeX engine sets it, on a strip of white paper
 * above the field. Typing paces the engine: a formula is only set once the field has rested, and
 * one that will not set (a half-typed `\frac`, say) leaves the last good one up instead of
 * flickering away. The render is off the main thread and cached by the engine.
 */
@Composable
private fun EquationPreview(text: String) {
    val body = remember(text) { LatexMath.rightHandSideOf(text) }
    val rendered by produceState<Bitmap?>(null, body) {
        if (body.isBlank()) return@produceState
        delay(PREVIEW_DEBOUNCE_MS)
        value = withContext(Dispatchers.IO) { LatexEngine.render(body, sizePt = PREVIEW_SIZE_PT) }
    }
    var lastSet by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(rendered, body) {
        when {
            rendered != null -> lastSet = rendered
            body.isBlank() -> lastSet = null
        }
    }
    val painted = rendered ?: lastSet
    Box(
        Modifier.fillMaxWidth()
            .heightIn(min = 46.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (painted != null) {
            // The engine paints at export scale, so the image keeps its natural size and shrinks
            // only when the formula is wider than the paper.
            BoxWithConstraints {
                LatexFormulaImage(painted, maxWidth = maxWidth)
            }
        }
    }
}
