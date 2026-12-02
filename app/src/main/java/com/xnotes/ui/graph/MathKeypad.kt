package com.xnotes.ui.graph

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ui.ButtonKind
import com.xnotes.ui.SheetButton
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min

/** How long the copy key says it copied for. */
private const val COPIED_MS = 1500L

/** One key's height; the keypad is six rows of these plus the Graph button. */
private val KEY_HEIGHT = 44.dp

/**
 * The math keypad under the equation field: a five-column grid of the pieces the LaTeX parser
 * understands, plus text entry and the way back to the plot. Each key writes at the caret, so the
 * field is only a place to watch the equation grow. Keys take no focus themselves, which is what
 * keeps the field focused (and the keypad up) while one is tapped.
 *
 * [latex] is the equation as it stands, copied by the LaTeX key; the rest is told to the screen.
 */
@Composable
internal fun MathKeypad(
    latex: String,
    onInsert: (snippet: String, cursorOffset: Int) -> Unit,
    onBackspace: () -> Unit,
    onAbc: () -> Unit,
    onGraph: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_MS)
            copied = false
        }
    }
    fun copyLatex() {
        clipboard?.setPrimaryClip(ClipData.newPlainText("LaTeX", latex))
        copied = true
    }
    val copyLabel = if (copied) stringResource(R.string.graph_keypad_copied) else "LaTeX"

    Column(modifier.fillMaxWidth().background(palette.panel.toComposeColor())) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(palette.border.toComposeColor()))
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KeyRow {
                Key("a/b") { onInsert("\\frac{}{}", -3) }
                Key("x^n") { onInsert("^{}", -1) }
                Key("√") { onInsert("\\sqrt{}", -1) }
                Key("( )") { onInsert("()", -1) }
                Key("⌫") { onBackspace() }
            }
            KeyRow {
                Key("sin") { onInsert("sin()", -1) }
                Key("cos") { onInsert("cos()", -1) }
                Key("tan") { onInsert("tan()", -1) }
                Key("x") { onInsert("x", 0) }
                Key("y") { onInsert("y", 0) }
            }
            KeyRow {
                Key("7") { onInsert("7", 0) }
                Key("8") { onInsert("8", 0) }
                Key("9") { onInsert("9", 0) }
                Key("z") { onInsert("z", 0) }
                Key("÷") { onInsert("/", 0) }
            }
            KeyRow {
                Key("4") { onInsert("4", 0) }
                Key("5") { onInsert("5", 0) }
                Key("6") { onInsert("6", 0) }
                Key("×") { onInsert("*", 0) }
                Key("−") { onInsert("-", 0) }
            }
            KeyRow {
                Key("1") { onInsert("1", 0) }
                Key("2") { onInsert("2", 0) }
                Key("3") { onInsert("3", 0) }
                Key("+") { onInsert("+", 0) }
                Key("=") { onInsert("=", 0) }
            }
            KeyRow {
                Key("0") { onInsert("0", 0) }
                Key(".") { onInsert(".", 0) }
                Key(stringResource(R.string.graph_keypad_space)) { onInsert(" ", 0) }
                Key(
                    copyLabel,
                    icon = if (copied) XnotesIcons.check else XnotesIcons.copy,
                ) { copyLatex() }
                Key(stringResource(R.string.graph_keypad_abc)) { onAbc() }
            }
            SheetButton(
                stringResource(R.string.graph_plot),
                Modifier.fillMaxWidth(),
                ButtonKind.CONFIRM,
                onClick = onGraph,
            )
        }
    }
}

/** A row of equal keys, a hair apart. */
@Composable
private fun KeyRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), content = content)
}

/**
 * One key. `focusProperties { canFocus = false }` keeps the tap from pulling focus out of the
 * equation field, which would hide the keypad mid-word.
 */
@Composable
private fun RowScope.Key(
    label: String,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val palette = LocalPalette.current
    val shape = MaterialTheme.shapes.small
    Box(
        Modifier
            .weight(1f)
            .height(KEY_HEIGHT)
            .clip(shape)
            .background(palette.surface.toComposeColor())
            .focusProperties { canFocus = false }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Icon(icon, null, tint = palette.text.toComposeColor(), modifier = Modifier.size(13.dp))
            }
            Text(
                label,
                color = palette.text.toComposeColor(),
                fontSize = when {
                    label.length <= 1 -> 17.sp
                    label.length <= 3 -> 14.sp
                    label.length <= 6 -> 10.5.sp
                    else -> 9.sp
                },
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** Replace the selection with [snippet], leaving the caret [cursorOffset] from its end. */
internal fun TextFieldValue.insertAtCursor(snippet: String, cursorOffset: Int): TextFieldValue {
    val from = min(selection.start, selection.end).coerceIn(0, text.length)
    val to = max(selection.start, selection.end).coerceIn(0, text.length)
    val caret = (from + snippet.length + cursorOffset).coerceIn(from, from + snippet.length)
    return TextFieldValue(text.substring(0, from) + snippet + text.substring(to), TextRange(caret))
}

/** Delete the selection, or the character before the caret when there is none. */
internal fun TextFieldValue.deleteBackward(): TextFieldValue {
    val from = min(selection.start, selection.end).coerceIn(0, text.length)
    val to = max(selection.start, selection.end).coerceIn(0, text.length)
    if (from != to) return TextFieldValue(text.removeRange(from, to), TextRange(from))
    if (from == 0) return this
    // A surrogate pair is one character; deleting half of it would leave a broken glyph.
    val start = if (from >= 2 && text[from - 1].isLowSurrogate() && text[from - 2].isHighSurrogate()) from - 2 else from - 1
    return TextFieldValue(text.removeRange(start, from), TextRange(start))
}
