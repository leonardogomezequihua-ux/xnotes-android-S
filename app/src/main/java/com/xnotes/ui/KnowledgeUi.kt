package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.model.KnowledgeDoc
import com.xnotes.core.model.WikiLinks
import com.xnotes.core.util.DocumentKind
import com.xnotes.graph.NodeKind
import com.xnotes.platform.PdfExports
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.Palette
import com.xnotes.ui.theme.toComposeColor

/** A note the knowledge dialog edits, whether it came from the explorer or the open editor. */
internal data class KnowledgeTarget(val key: String, val uri: String?, val title: String)

internal fun entryTarget(entry: BrowseEntry): KnowledgeTarget = KnowledgeTarget(
    key = PdfExports.keyOf(entry.documentUri),
    uri = entry.documentUri,
    title = DocumentKind.stripSuffix(entry.name),
)

internal fun openNoteTarget(editor: Editor): KnowledgeTarget? {
    if (!editor.noteOpen) return null
    val uri = editor.currentUri ?: return null
    return KnowledgeTarget(PdfExports.keyOf(uri), uri, editor.state.document.title)
}

/** A note's colour: its chapter's hue when filed, else the colour of its kind. */
internal fun knowledgeColor(book: String?, kind: NodeKind, palette: Palette): Color {
    val hue = com.xnotes.graph.KnowledgeGraphBuilder.bookHue(book)
    if (hue < 0f) return kindColor(kind, palette)
    return Color.hsv(hue, if (palette.isDark) 0.58f else 0.66f, if (palette.isDark) 0.92f else 0.68f)
}

internal fun kindColor(kind: NodeKind, palette: Palette): Color = when (kind) {
    NodeKind.NOTE -> palette.accent.toComposeColor()
    NodeKind.CANVAS -> Color(0xFF2FA79C)
    NodeKind.PDF -> Color(0xFFE06C5B)
    NodeKind.CONCEPT -> palette.textDim.toComposeColor()
}

internal fun kindIcon(kind: DocumentKind) = when (kind) {
    DocumentKind.NOTE -> XnotesIcons.bookOpen
    DocumentKind.CANVAS -> XnotesIcons.canvas
    DocumentKind.PDF -> XnotesIcons.pdfFile
}

/** A compact rounded label, optionally removable or clickable. */
@Composable
internal fun KnowledgeChip(
    text: String,
    selected: Boolean = false,
    color: Color? = null,
    onRemove: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val palette = LocalPalette.current
    val edge = color ?: palette.border.toComposeColor()
    val fill = when {
        selected -> palette.selectionBackground.toComposeColor()
        color != null -> color.copy(alpha = 0.16f)
        else -> palette.surfaceHi.toComposeColor()
    }
    Row(
        Modifier
            .clip(CircleShape)
            .background(fill)
            .border(1.dp, if (selected) palette.accent.toComposeColor() else edge.copy(alpha = 0.55f), CircleShape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = 10.dp, end = if (onRemove != null) 2.dp else 10.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = if (selected) palette.selectionForeground.toComposeColor() else palette.text.toComposeColor(),
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (onRemove != null) {
            IconButton(onClick = onRemove, modifier = Modifier.size(24.dp)) {
                Icon(XnotesIcons.close, stringResource(R.string.remove), tint = palette.textDim.toComposeColor(), modifier = Modifier.size(13.dp))
            }
        }
    }
}

/** The slim bar shared by Books and the graph: back to Home, the title, actions, and the drawer button. */
@Composable
internal fun KnowledgeTopBar(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(44.dp)) {
            Icon(XnotesIcons.prev, stringResource(R.string.back_to_home), tint = palette.text.toComposeColor(), modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.text.toComposeColor(), fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) {
                Text(subtitle, color = palette.textDim.toComposeColor(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        actions()
        if (!sidebarOpen) {
            IconButton(onClick = onShowSidebar, modifier = Modifier.size(44.dp)) {
                Icon(XnotesIcons.menu, stringResource(R.string.show_sidebar), tint = palette.text.toComposeColor(), modifier = Modifier.size(22.dp))
            }
        }
    }
}

/** A small field label over a group in the dialogs and panels. */
@Composable
internal fun KnowledgeLabel(text: String) {
    Text(
        text,
        color = LocalPalette.current.textDim.toComposeColor(),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.3.sp,
        modifier = Modifier.padding(start = 2.dp),
    )
}

/**
 * Files [target] under a book, gives it tags, and links it to other notes or to concepts. The
 * wiki links already written in the note are shown for reference but are never edited here: they
 * belong to the note's own text, and are re-read from it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookTagsDialog(
    editor: Editor,
    target: KnowledgeTarget,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
) {
    val palette = LocalPalette.current
    val snap = remember(target.key) { editor.knowledge.get(target.key) }
    val vocab = remember(target.key) { editor.knowledge.vocabularies() }
    val known = remember(target.key) {
        editor.knowledge.all().filter { it.key != target.key && it.title.isNotBlank() }
    }
    val detected = remember(target.key) {
        if (editor.noteOpen && editor.currentKnowledgeKey() == target.key) editor.liveWikiLinks() else snap?.links.orEmpty()
    }

    var book by remember(target.key) { mutableStateOf(snap?.book.orEmpty()) }
    var tags by remember(target.key) { mutableStateOf(snap?.tags.orEmpty()) }
    var manual by remember(target.key) { mutableStateOf(snap?.manualLinks.orEmpty()) }
    var tagInput by remember(target.key) { mutableStateOf("") }
    var linkInput by remember(target.key) { mutableStateOf("") }

    fun addTag(raw: String) {
        val tag = WikiLinks.normalizeTag(raw) ?: return
        if (tags.none { it == tag }) tags = tags + tag
        tagInput = ""
    }

    fun addLink(raw: String) {
        val typed = raw.trim()
        if (typed.isEmpty()) return
        val exact = known.firstOrNull { WikiLinks.normalize(it.title) == WikiLinks.normalize(typed) }
        val value = exact?.title ?: WikiLinks.target(typed) ?: return
        if (manual.none { WikiLinks.normalize(it) == WikiLinks.normalize(value) }) manual = manual + value
        linkInput = ""
    }

    val matches = remember(linkInput, known) {
        val q = WikiLinks.normalize(linkInput)
        if (q.isEmpty()) emptyList() else known.filter { WikiLinks.normalize(it.title).contains(q) }.take(6)
    }

    val save = {
        editor.knowledge.setBook(target.key, target.title, book)
        editor.knowledge.setTags(target.key, target.title, tags)
        editor.knowledge.setManualLinks(target.key, target.title, manual)
        editor.knowledge.flush()
        onSaved()
        onDismiss()
    }

    SheetDialog(
        title = stringResource(R.string.book_and_tags),
        text = target.title,
        width = 360.dp,
        onDismiss = onDismiss,
        foot = { ConfirmButtons(stringResource(R.string.save), onCancel = onDismiss, onConfirm = save) },
    ) {
        KnowledgeLabel(stringResource(R.string.book_or_subject))
        DialogField(book, { book = it }, placeholder = stringResource(R.string.book_hint))
        if (vocab.first.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (b in vocab.first.filter { it != book }.take(8)) {
                    KnowledgeChip(b, onClick = { book = b })
                }
                if (book.isNotBlank()) {
                    KnowledgeChip(stringResource(R.string.clear), onClick = { book = "" })
                }
            }
        }

        Spacer(Modifier.size(2.dp))
        KnowledgeLabel(stringResource(R.string.tags))
        if (tags.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (tag in tags) {
                    KnowledgeChip("#$tag", selected = true, onRemove = { tags = tags - tag })
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                DialogField(
                    tagInput, { tagInput = it },
                    placeholder = stringResource(R.string.tag_hint),
                    onDone = { addTag(tagInput) },
                )
            }
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = { addTag(tagInput) }, enabled = tagInput.isNotBlank()) {
                Icon(XnotesIcons.plus, stringResource(R.string.add), tint = palette.accent.toComposeColor(), modifier = Modifier.size(20.dp))
            }
        }
        val suggestions = vocab.second.filter { it !in tags }.take(10)
        if (suggestions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (tag in suggestions) KnowledgeChip("#$tag", onClick = { addTag(tag) })
            }
        }

        Spacer(Modifier.size(2.dp))
        KnowledgeLabel(stringResource(R.string.linked_notes))
        if (manual.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (link in manual) {
                    val exists = known.any { WikiLinks.normalize(it.title) == WikiLinks.normalize(link) }
                    KnowledgeChip(
                        if (exists) "[[$link]]" else "[[$link]] · ${stringResource(R.string.concept)}",
                        color = if (exists) null else palette.textDim.toComposeColor(),
                        onRemove = { manual = manual - link },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                DialogField(
                    linkInput, { linkInput = it },
                    placeholder = stringResource(R.string.link_hint),
                    onDone = { addLink(linkInput) },
                )
            }
            Spacer(Modifier.width(6.dp))
            IconButton(onClick = { addLink(linkInput) }, enabled = linkInput.isNotBlank()) {
                Icon(XnotesIcons.plus, stringResource(R.string.add), tint = palette.accent.toComposeColor(), modifier = Modifier.size(20.dp))
            }
        }
        for (doc in matches) {
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small)
                    .clickable { addLink(doc.title) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(XnotesIcons.bookOpen, null, tint = palette.textDim.toComposeColor(), modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(8.dp))
                Text(doc.title, color = palette.text.toComposeColor(), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        Spacer(Modifier.size(2.dp))
        KnowledgeLabel(stringResource(R.string.detected_links))
        if (detected.isEmpty()) {
            Text(stringResource(R.string.no_detected_links), color = palette.textDim.toComposeColor(), fontSize = 12.sp)
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (link in detected) KnowledgeChip("[[$link]]", color = palette.textDim.toComposeColor())
            }
        }
        Text(
            stringResource(R.string.detected_links_hint),
            color = palette.textDim.toComposeColor(),
            fontSize = 11.sp,
        )
    }
}

/** The node kind of a stored document, for the graph's legends and colours. */
internal fun KnowledgeDoc.nodeKind(): NodeKind = when (kind) {
    DocumentKind.NOTE -> NodeKind.NOTE
    DocumentKind.CANVAS -> NodeKind.CANVAS
    DocumentKind.PDF -> NodeKind.PDF
}
