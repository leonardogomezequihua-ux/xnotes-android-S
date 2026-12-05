package com.xnotes.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ai.AiInkRequest
import com.xnotes.ai.AiMessage
import com.xnotes.ai.AiResult
import com.xnotes.ai.AiService
import com.xnotes.core.model.Rgba
import com.xnotes.core.search.NotesQa
import com.xnotes.latex.LatexEngine
import com.xnotes.latex.cleanLatexReply
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The AI maths tutor, as a side sheet over the open note: the chat with its loading state, a clear
 * button and a copy action on every reply. [messages] is owned by the screen, so closing and
 * reopening the sheet keeps the conversation until it is cleared.
 *
 * The sheet has two modes. [AiMode.TUTOR] is the maths conversation; [AiMode.NOTES] answers
 * questions about the user's own notes, retrieving passages locally and asking the model to cite
 * them. [notesMessages] is the second conversation, kept apart so a maths chat never becomes the
 * context of a question about the notes. [onOpenSource] opens the cited note page.
 *
 * [request] carries a canvas selection the user asked to read; it is transcribed to LaTeX (or
 * solved) once, and a transcribed formula is previewed with Insert, Copy and Graph actions.
 * [onGraph] hands the previewed LaTeX to the grapher; the screen that owns both closes the sheet
 * and takes it from there.
 */
@Composable
internal fun AiTutorPanel(
    editor: Editor,
    messages: SnapshotStateList<AiMessage>,
    notesMessages: SnapshotStateList<AiMessage>,
    request: AiInkRequest?,
    onOpenSource: (NotesQa.Source) -> Unit,
    onGraph: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val compact = LocalConfiguration.current.screenWidthDp < 600
    var mode by remember { mutableStateOf(AiMode.TUTOR) }
    var input by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // Errors, sources and the conversation of the notes mode stay apart from the tutor's.
    var notesError by remember { mutableStateOf<String?>(null) }
    var notesSources by remember { mutableStateOf<List<NotesQa.Excerpt>>(emptyList()) }
    var copied by remember { mutableStateOf<Int?>(null) }
    val listState = rememberLazyListState()
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val shown = if (mode == AiMode.NOTES) notesMessages else messages
    val shownError = if (mode == AiMode.NOTES) notesError else error

    // The selected handwriting's conversion. Kept apart from the chat's own error/loading state.
    var inkBusy by remember { mutableStateOf(false) }
    var inkCode by remember { mutableStateOf<String?>(null) }
    var inkFormula by remember { mutableStateOf<Bitmap?>(null) }
    // The colour the preview and the inserted image are inked in. It outlives one selection, so a
    // second formula keeps the colour the user just chose.
    var inkColor by remember { mutableStateOf(LatexEngine.INK) }
    var inkError by remember { mutableStateOf<String?>(null) }
    var latexCopied by remember { mutableStateOf(false) }
    // The request all of that belongs to. A second selection clears it, so an old preview or error
    // is never read as one for the formula the user just picked.
    var inkFor by remember { mutableStateOf<Long?>(null) }

    // Leaving the sheet drops the conversion too: reopening it starts from nothing rather than from
    // the preview or the error of a selection that is no longer there.
    fun close() {
        inkBusy = false
        inkFor = null
        inkCode = null
        inkFormula = null
        inkError = null
        latexCopied = false
        onDismiss()
    }

    /**
     * One question about the notes: rank the indexed passages, send the best ones with the question,
     * and keep them beside the reply so every [n] in the answer can be tapped. With no passage
     * matching, the user is told so locally instead of the model inventing an answer from nothing.
     */
    fun sendNotes(text: String) {
        val config = editor.aiConfig
        if (!config.configured) {
            notesError = context.getString(R.string.notes_qa_needs_ai)
            return
        }
        val passages = editor.qaPassages()
        if (passages.isEmpty()) {
            notesError = context.getString(R.string.notes_qa_no_index)
            return
        }
        notesMessages += AiMessage.user(text)
        input = ""
        notesError = null
        sending = true
        scope.launch {
            // Ranking thousands of passages is not a main-thread job; the sheet stays responsive
            // while the best passages are picked.
            val excerpts = withContext(Dispatchers.Default) { NotesQa.retrieve(text, passages) }
            if (excerpts.isEmpty()) {
                notesSources = emptyList()
                notesMessages += AiMessage.assistant(context.getString(R.string.notes_qa_no_match))
                sending = false
                return@launch
            }
            notesSources = excerpts
            // The excerpts go with this question only; earlier turns are shown but not re-sent, so a
            // long conversation never grows the passage budget of a new question.
            val prompt = NotesQa.prompt(text, excerpts)
            val asked = listOf(AiMessage.user(prompt))
            when (val result = AiService.chat(config.copy(systemPrompt = NotesQa.SYSTEM_PROMPT), asked)) {
                is AiResult.Success -> notesMessages += AiMessage.assistant(result.text)
                is AiResult.Failure -> notesError = result.message
            }
            sending = false
        }
    }

    fun send() {
        val text = input.trim()
        if (text.isEmpty() || sending) return
        if (mode == AiMode.NOTES) {
            sendNotes(text)
            return
        }
        val config = editor.aiConfig
        messages += AiMessage.user(text)
        input = ""
        error = null
        sending = true
        scope.launch {
            when (val result = AiService.chat(config, messages.toList())) {
                is AiResult.Success -> messages += AiMessage.assistant(result.text)
                is AiResult.Failure -> error = result.message
            }
            sending = false
        }
    }

    fun copyLatex(code: String) {
        clipboard?.setPrimaryClip(ClipData.newPlainText("LaTeX", code))
        latexCopied = true
    }

    fun insertFormula() {
        val png = inkFormula?.let { LatexEngine.png(it) }
        if (png == null) {
            inkError = context.getString(R.string.ai_latex_render_failed)
            return
        }
        val inserted = if (editor.canvasOpen) {
            editor.infinite.insertImage(png)
        } else {
            editor.insertImage(png)
            true
        }
        if (!inserted) {
            inkError = context.getString(R.string.ai_latex_insert_failed)
            return
        }
        editor.message = context.getString(R.string.ai_formula_inserted)
        editor.consumeAiInkRequest()
        close()
    }

    // One conversion per request: the image is read once, then the request is consumed so a
    // recomposition or an empty chat never sends it again.
    LaunchedEffect(request?.id) {
        val ink = request ?: return@LaunchedEffect
        if (inkFor != ink.id) {
            inkFor = ink.id
            inkCode = null
            inkFormula = null
            inkError = null
            latexCopied = false
        }
        inkBusy = true
        if (ink.solve) messages += AiMessage.user(context.getString(R.string.ai_solve_ink_message))
        val prompt = if (ink.solve) SOLVE_PROMPT else TRANSCRIBE_PROMPT
        when (val result = AiService.chatWithImage(editor.aiConfig, ink.bitmap, prompt)) {
            is AiResult.Success -> {
                if (ink.solve) {
                    messages += AiMessage.assistant(result.text)
                } else {
                    val code = cleanLatexReply(result.text)
                    if (code.isNullOrBlank()) {
                        inkError = context.getString(R.string.ai_latex_empty)
                    } else {
                        inkCode = code
                    }
                }
            }
            is AiResult.Failure -> inkError = result.message
        }
        inkBusy = false
        editor.consumeAiInkRequest()
    }

    // Paint the recognised formula in the chosen colour, and repaint it whenever that changes. The
    // engine caches by colour, so returning to one already used is immediate.
    LaunchedEffect(inkCode, inkColor) {
        val code = inkCode ?: return@LaunchedEffect
        val painted = withContext(Dispatchers.IO) {
            LatexEngine.render(
                code,
                sizePt = 20.0,
                color = inkColor,
                display = looksDisplay(code),
            )
        }
        if (painted == null) {
            inkFormula = null
            inkError = context.getString(R.string.ai_latex_render_failed)
        } else {
            inkFormula = painted
            inkError = null
        }
    }

    LaunchedEffect(shown.size, sending, mode) {
        if (shown.isNotEmpty()) listState.animateScrollToItem(shown.lastIndex)
    }
    // A tutor reply's copy tick is not a notes reply's: starting a mode starts its own list.
    LaunchedEffect(mode) { copied = null }
    // "Copied" is a moment on the button, not a lasting state.
    LaunchedEffect(copied) {
        if (copied != null) {
            delay(1600)
            copied = null
        }
    }
    LaunchedEffect(latexCopied) {
        if (latexCopied) {
            delay(1600)
            latexCopied = false
        }
    }
    BackHandler { close() }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .background(Color.Black.copy(alpha = 0.28f))
                .clickable { close() },
        )
        Surface(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .fillMaxWidth(if (compact) 1f else 0.42f),
            color = palette.menuBg.toComposeColor(),
            shape = if (compact) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 16.dp, bottomStart = 16.dp),
            shadowElevation = 16.dp,
        ) {
            Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        XnotesIcons.magicWand,
                        contentDescription = null,
                        tint = palette.accent.toComposeColor(),
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(if (mode == AiMode.NOTES) R.string.notes_qa_title else R.string.ai_tutor),
                        color = palette.text.toComposeColor(),
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    if (shown.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                shown.clear()
                                error = null
                                notesError = null
                                notesSources = emptyList()
                            },
                            enabled = !sending,
                        ) {
                            Text(stringResource(R.string.ai_clear_chat), fontSize = 12.sp)
                        }
                    }
                    IconButton(onClick = { close() }) {
                        Icon(
                            XnotesIcons.close,
                            contentDescription = stringResource(R.string.ai_close),
                            tint = palette.textDim.toComposeColor(),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Row(
                    Modifier.padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PanelChip(
                        text = stringResource(R.string.notes_qa_tutor),
                        selected = mode == AiMode.TUTOR,
                        icon = XnotesIcons.magicWand,
                        onClick = { mode = AiMode.TUTOR },
                    )
                    PanelChip(
                        text = stringResource(R.string.notes_qa_notes),
                        selected = mode == AiMode.NOTES,
                        icon = XnotesIcons.search,
                        onClick = { mode = AiMode.NOTES },
                    )
                }
                if (!editor.aiConfig.configured) {
                    Text(
                        stringResource(R.string.ai_setup_hint),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 12.sp,
                    )
                }
                if (mode == AiMode.NOTES) {
                    val indexed = editor.noteText.pageCount
                    Text(
                        if (indexed > 0) {
                            pluralStringResource(R.plurals.notes_qa_indexed, indexed, indexed)
                        } else {
                            stringResource(R.string.notes_qa_no_index)
                        },
                        color = palette.textDim.toComposeColor(),
                        fontSize = 12.sp,
                    )
                }
                if (mode == AiMode.TUTOR && (inkBusy || inkCode != null || inkError != null)) {
                    InkPreview(
                        busy = inkBusy,
                        code = inkCode,
                        formula = inkFormula,
                        error = inkError,
                        color = inkColor,
                        onColorChange = { inkColor = it },
                        latexCopied = latexCopied,
                        onInsert = { insertFormula() },
                        onCopy = { code -> copyLatex(code) },
                        onGraph = onGraph,
                    )
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 10.dp),
                ) {
                    if (shown.isEmpty()) {
                        item {
                            Text(
                                stringResource(if (mode == AiMode.NOTES) R.string.notes_qa_empty else R.string.ai_empty),
                                color = palette.textDim.toComposeColor(),
                                fontSize = 13.sp,
                            )
                        }
                    }
                    itemsIndexed(
                        items = shown,
                        // A turn's index is its identity: the list only ever grows from the end.
                        key = { index, _ -> index },
                        contentType = { _, message -> message.role },
                    ) { index, message ->
                        AiBubble(
                            message = message,
                            copied = copied == index,
                            onCopy = {
                                clipboard?.setPrimaryClip(ClipData.newPlainText("AI", message.content))
                                copied = index
                            },
                            onCopyLatex = { code -> copyLatex(code) },
                        )
                    }
                    if (sending) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(if (mode == AiMode.NOTES) R.string.notes_qa_thinking else R.string.ai_thinking),
                                    color = palette.textDim.toComposeColor(),
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                    if (mode == AiMode.NOTES && notesSources.isNotEmpty()) {
                        item {
                            SourceList(notesSources, onOpenSource)
                        }
                    }
                }
                shownError?.let {
                    Text(
                        if (mode == AiMode.NOTES) it else stringResource(R.string.ai_error_prefix, it),
                        color = MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.size(6.dp))
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = {
                            Text(
                                stringResource(
                                    if (mode == AiMode.NOTES) R.string.notes_qa_placeholder else R.string.ai_ask_placeholder,
                                ),
                                fontSize = 13.sp,
                            )
                        },
                        maxLines = 4,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { send() }),
                    )
                    Spacer(Modifier.width(6.dp))
                    IconButton(
                        onClick = { send() },
                        enabled = input.isNotBlank() && !sending,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            XnotesIcons.send,
                            contentDescription = stringResource(R.string.ai_send),
                            tint = if (input.isNotBlank() && !sending) palette.accent.toComposeColor() else palette.disabled.toComposeColor(),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

/** The recognised handwriting: progress, the set formula on white, its source, and the actions. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InkPreview(
    busy: Boolean,
    code: String?,
    formula: Bitmap?,
    error: String?,
    color: Rgba,
    onColorChange: (Rgba) -> Unit,
    latexCopied: Boolean,
    onInsert: () -> Unit,
    onCopy: (String) -> Unit,
    onGraph: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(palette.surface.toComposeColor())
            .border(1.dp, palette.border.toComposeColor(), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.ai_latex_preview),
                color = palette.text.toComposeColor(),
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
            )
            Spacer(Modifier.weight(1f))
            if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        }
        if (busy) {
            Text(
                stringResource(R.string.ai_reading_ink),
                color = palette.textDim.toComposeColor(),
                fontSize = 12.sp,
            )
        }
        error?.let {
            Text(stringResource(R.string.ai_error_prefix, it), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        }
        val latex = code
        if (latex != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.caption_colour),
                    color = palette.textDim.toComposeColor(),
                    fontSize = 11.sp,
                )
                FORMULA_COLORS.forEach { (value, labelRes) ->
                    val selected = value == color
                    val label = stringResource(labelRes)
                    Box(
                        Modifier
                            .size(26.dp)
                            .clip(CircleShape)
                            .background(value.toComposeColor())
                            .border(
                                width = if (selected) 3.dp else 1.dp,
                                color = if (selected) palette.accent.toComposeColor() else palette.border.toComposeColor(),
                                shape = CircleShape,
                            )
                            .selectable(selected = selected, role = Role.RadioButton) { onColorChange(value) }
                            .semantics { contentDescription = label },
                    )
                }
            }
            if (formula != null) {
                // White paper under the transparent formula, as it will sit on the note.
                Box(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White)
                        .padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    LatexFormulaImage(formula, 300.dp)
                }
            }
            SelectionContainer {
                Text(
                    latex,
                    color = palette.text.toComposeColor(),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Three actions on a narrow sheet: a flow row wraps rather than clipping the last one.
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TextButton(
                    onClick = onInsert,
                    enabled = formula != null,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text(stringResource(R.string.ai_insert_note), fontSize = 12.sp)
                }
                TextButton(onClick = { onCopy(latex) }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text(stringResource(if (latexCopied) R.string.ai_copied else R.string.ai_copy_latex), fontSize = 12.sp)
                }
                TextButton(onClick = { onGraph(latex) }, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    Text(stringResource(R.string.ai_graph), fontSize = 12.sp)
                }
            }
        }
    }
}

/** Which conversation the sheet is showing: the maths tutor, or questions about the notes. */
private enum class AiMode { TUTOR, NOTES }

/** The passages the last notes answer was given, numbered as its citation markers. */
@Composable
private fun SourceList(sources: List<NotesQa.Excerpt>, onOpen: (NotesQa.Source) -> Unit) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(palette.surface.toComposeColor())
            .border(1.dp, palette.border.toComposeColor(), shape)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            stringResource(R.string.notes_qa_sources),
            color = palette.text.toComposeColor(),
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
        )
        for (excerpt in sources) {
            val title = excerpt.source.title.ifBlank { stringResource(R.string.notes_qa_untitled) }
            val line = if (excerpt.source.page > 0) {
                stringResource(R.string.notes_qa_source_page, title, excerpt.source.page)
            } else {
                title
            }
            Row(
                Modifier.fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable { onOpen(excerpt.source) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "[${excerpt.number}]",
                    color = palette.accent.toComposeColor(),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    line,
                    color = palette.text.toComposeColor(),
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** One chat turn: the user's on the right in the selection colour, the tutor's on the left. */
@Composable
private fun AiBubble(
    message: AiMessage,
    copied: Boolean,
    onCopy: () -> Unit,
    onCopyLatex: (String) -> Unit,
) {
    val palette = LocalPalette.current
    val fromUser = message.role == AiMessage.ROLE_USER
    val shape = RoundedCornerShape(12.dp)
    val ink = (if (fromUser) palette.selectionForeground else palette.text).toComposeColor()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            Modifier
                .fillMaxWidth(0.92f)
                .clip(shape)
                .background((if (fromUser) palette.selectionBackground else palette.surface).toComposeColor())
                .border(1.dp, palette.border.toComposeColor(), shape)
                .padding(10.dp),
        ) {
            LatexRichText(
                source = message.content,
                color = ink,
                onCopyLatex = if (fromUser) null else onCopyLatex,
            )
            if (!fromUser) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onCopy, contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(stringResource(if (copied) R.string.ai_copied else R.string.ai_copy), fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

/** The formula colours offered under the preview; the selected one inks both preview and insertion. */
private val FORMULA_COLORS = listOf(
    LatexEngine.INK to R.string.ai_color_black,
    Rgba(37, 99, 235) to R.string.ai_color_blue,
    Rgba(220, 38, 38) to R.string.ai_color_red,
    Rgba(22, 163, 74) to R.string.ai_color_green,
    Rgba(126, 34, 206) to R.string.ai_color_purple,
)

/** A lone short expression reads better inline; a derivation or a tall construct gets display form. */
private fun looksDisplay(code: String): Boolean =
    code.contains("\\\\") ||
        code.contains("\\begin{") ||
        code.contains("\\sum") ||
        code.contains("\\int") ||
        code.contains("\\prod") ||
        code.contains("\\lim") ||
        code.length > 56

private const val TRANSCRIBE_PROMPT =
    "Transcribe the handwritten mathematics in this image to LaTeX. Return only the LaTeX code of " +
        "the equation: no explanation, no markdown code fences, and no surrounding math delimiters. " +
        "Use standard LaTeX commands."

private const val SOLVE_PROMPT =
    "Solve the mathematics shown in this image. Explain the steps clearly and concisely, and format " +
        "all math in LaTeX using \\( ... \\) for inline math and \\[ ... \\] for display math."
