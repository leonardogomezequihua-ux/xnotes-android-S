package com.xnotes.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.model.Rgba
import com.xnotes.latex.LatexEngine
import com.xnotes.latex.parseLatexSegments
import com.xnotes.ui.icons.XnotesIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [source] with its `\(...\)`, `\[...\]` and `$$...$$` runs set as real formulas and the rest as
 * selectable text. [onCopyLatex] adds a copy button to each formula, keeping the raw source at hand.
 */
@Composable
internal fun LatexRichText(
    source: String,
    color: Color,
    modifier: Modifier = Modifier,
    onCopyLatex: ((String) -> Unit)? = null,
) {
    val segments = remember(source) { parseLatexSegments(source) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (segment in segments) {
            val latex = segment.latex
            if (latex == null) {
                SelectionContainer {
                    Text(segment.text, color = color, fontSize = 13.sp, lineHeight = 18.sp)
                }
            } else {
                LatexFormula(latex, segment.display, color, onCopyLatex)
            }
        }
    }
}

/** One set formula, falling back to its source when the LaTeX will not parse. */
@Composable
private fun LatexFormula(
    latex: String,
    display: Boolean,
    color: Color,
    onCopy: ((String) -> Unit)?,
) {
    val ink = remember(color) { Rgba.fromArgb(color.toArgb()) }
    val bitmap by produceState<Bitmap?>(null, latex, display, ink) {
        value = withContext(Dispatchers.IO) {
            LatexEngine.render(latex, sizePt = if (display) 19.0 else 17.0, color = ink, display = display)
        }
    }
    val painted = bitmap
    if (painted == null) {
        SelectionContainer {
            Text(
                (if (display) "\\[" else "\\(") + latex + (if (display) "\\]" else "\\)"),
                color = color,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
            )
        }
        return
    }
    BoxWithConstraints {
        val reserve = if (onCopy != null) 36.dp else 0.dp
        val available = (maxWidth - reserve).coerceAtLeast(80.dp)
        val width = minOf(available, if (display) 300.dp else 240.dp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            LatexFormulaImage(painted, width)
            if (onCopy != null) {
                IconButton(onClick = { onCopy(latex) }, modifier = Modifier.size(34.dp)) {
                    Icon(
                        XnotesIcons.copy,
                        contentDescription = stringResource(R.string.ai_copy_latex),
                        tint = color.copy(alpha = 0.7f),
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

/**
 * A formula bitmap at its natural on-screen size, scaled down to [maxWidth]. The engine paints at
 * [LatexEngine.EXPORT_SCALE], so the painted pixels are divided back out before converting to dp.
 */
@Composable
internal fun LatexFormulaImage(bitmap: Bitmap, maxWidth: Dp, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val naturalWidth = with(density) { (bitmap.width / LatexEngine.EXPORT_SCALE).toDp() }
    val naturalHeight = with(density) { (bitmap.height / LatexEngine.EXPORT_SCALE).toDp() }
    val factor = if (naturalWidth > maxWidth && naturalWidth.value > 0f) {
        maxWidth.value / naturalWidth.value
    } else {
        1f
    }
    Image(
        bitmap = bitmap.asImageBitmap(),
        contentDescription = null,
        contentScale = ContentScale.Fit,
        modifier = modifier.size(naturalWidth * factor, naturalHeight * factor),
    )
}
