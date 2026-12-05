package com.xnotes.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ai.AiResult
import com.xnotes.ai.AiService
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Reads one captured image (a page, or the selected ink and pictures) with the configured AI
 * vision model and shows the transcript. The text is saved to [Editor.noteText] as it arrives, so
 * it is searchable by Ask notes without a second action; closing the sheet keeps it.
 *
 * The bitmap comes from [Editor.ocrRequest], which the page action and the selection menu fill.
 */
@Composable
internal fun OcrDialog(editor: Editor) {
    val request = editor.ocrRequest ?: return
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    var busy by remember(request) { mutableStateOf(true) }
    var text by remember(request) { mutableStateOf<String?>(null) }
    var error by remember(request) { mutableStateOf<String?>(null) }
    var attempt by remember(request) { mutableIntStateOf(0) }
    var copied by remember(request) { mutableStateOf(false) }

    fun dismiss() {
        editor.consumeOcrRequest()
    }

    fun read() {
        val config = editor.aiConfig
        if (!config.configured) {
            busy = false
            error = context.getString(R.string.ocr_needs_ai)
            return
        }
        busy = true
        error = null
        scope.launch {
            when (val result = AiService.chatWithImage(config, request.bitmap, OCR_PROMPT)) {
                is AiResult.Success -> {
                    val recognised = cleanTranscript(result.text)
                    if (recognised.isEmpty()) {
                        error = context.getString(R.string.ocr_empty)
                    } else {
                        text = recognised
                        // Index as soon as it is read: the point of the OCR is that Ask notes can
                        // use the page afterwards, and a dismissed dialog must not lose that.
                        editor.saveOcrText(request, recognised)
                    }
                }
                is AiResult.Failure -> error = result.message
            }
            busy = false
        }
    }

    // One read per request and retry; recomposition does not send the image again.
    LaunchedEffect(request, attempt) { read() }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600)
            copied = false
        }
    }

    val title = request.title.ifBlank { stringResource(R.string.notes_qa_untitled) }
    val subtitle = if (request.page > 0) {
        stringResource(R.string.ocr_subtitle, title, request.page)
    } else {
        title
    }

    SheetDialog(
        title = stringResource(R.string.ocr_title),
        text = subtitle,
        onDismiss = { dismiss() },
        foot = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (error != null) {
                    SheetButton(
                        stringResource(R.string.ocr_retry),
                        modifier = Modifier.weight(1f),
                        enabled = !busy,
                    ) { attempt++ }
                }
                SheetButton(
                    stringResource(if (copied) R.string.ai_copied else R.string.ocr_copy),
                    modifier = Modifier.weight(1f),
                    enabled = text != null,
                ) {
                    text?.let { body ->
                        clipboard?.setPrimaryClip(ClipData.newPlainText("OCR", body))
                        copied = true
                    }
                }
                SheetButton(
                    stringResource(R.string.done),
                    modifier = Modifier.weight(1f),
                    kind = ButtonKind.CONFIRM,
                ) { dismiss() }
            }
        },
    ) {
        if (busy) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(R.string.ocr_reading),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 12.sp,
                )
            }
        }
        error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        }
        text?.let { body ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 300.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                SelectionContainer {
                    Text(body, color = palette.text.toComposeColor(), fontSize = 13.sp)
                }
            }
            Text(
                stringResource(if (request.replace) R.string.ocr_saved_page else R.string.ocr_saved),
                color = palette.textDim.toComposeColor(),
                fontSize = 11.sp,
            )
        }
        Text(
            stringResource(R.string.ocr_privacy),
            color = palette.textDim.toComposeColor(),
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

/**
 * Transcription, not explanation: the text is going into a search index, so commentary, markdown
 * fences and rephrasing would only make the page harder to find later.
 */
/** Models occasionally wrap a transcript in a fence despite the prompt; the fence is not page text. */
private fun cleanTranscript(raw: String): String {
    var text = raw.trim()
    if (!text.startsWith("```")) return text
    val firstLineEnd = text.indexOf('\n')
    if (firstLineEnd >= 0) text = text.substring(firstLineEnd + 1)
    val close = text.lastIndexOf("```")
    if (close >= 0) text = text.substring(0, close)
    return text.trim()
}

private const val OCR_PROMPT =
    "Transcribe all the legible text in this image exactly as it appears, including headings, " +
        "lists, labels, tables and equations. The page may be handwritten, printed or a photo of " +
        "both. Preserve line breaks and reading order. Write equations in a plain, readable form. " +
        "Return only the transcribed text, with no commentary and no markdown fences. If there is " +
        "no legible text, return an empty string."
