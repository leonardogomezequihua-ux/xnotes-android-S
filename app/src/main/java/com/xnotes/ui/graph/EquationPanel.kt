package com.xnotes.ui.graph

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ui.ButtonKind
import com.xnotes.ui.PanelCaption
import com.xnotes.ui.PanelCard
import com.xnotes.ui.PanelChip
import com.xnotes.ui.SheetButton
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/** Equations offered as one-tap chips; plain algebra and LaTeX are both read by the parser. */
private val EXAMPLES = listOf(
    "sin(x)",
    "x^2",
    "\\frac{1}{x}",
    "\\sqrt{x}",
    "tan(x)",
    "e^(-x^2)",
)

/**
 * The equation field: what to plot, a few one-tap examples, and the button that draws it. The
 * panel owns no state — the screen keeps the draft so a chip can plot the text it just set.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EquationPanel(
    text: String,
    onTextChange: (String) -> Unit,
    onPlot: () -> Unit,
    onPickExample: (String) -> Unit,
    error: String?,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    PanelCard(modifier) {
        Text(
            stringResource(R.string.graph_equation),
            color = palette.text.toComposeColor(),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.graph_equation_hint), fontSize = 13.sp) },
            singleLine = true,
            isError = error != null,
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
            for (example in EXAMPLES) {
                PanelChip(example, onClick = { onPickExample(example) })
            }
        }
        Spacer(Modifier.height(12.dp))
        SheetButton(
            stringResource(R.string.graph_plot),
            Modifier.fillMaxWidth(),
            ButtonKind.CONFIRM,
            enabled = text.isNotBlank(),
            onClick = onPlot,
        )
    }
}
