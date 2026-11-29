package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.model.KnowledgeDoc
import com.xnotes.core.model.KnowledgeLibrary
import com.xnotes.core.model.WikiLinks
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/**
 * The study shelf: notes grouped by the book or subject they were filed under, with a tag filter
 * across the top. It is the folder tree read the other way round — a chapter is not a place on
 * disk, so a note can be moved between folders without leaving its book.
 */
@Composable
internal fun BooksScreen(
    editor: Editor,
    onOpenFile: (String) -> Unit,
    onBackToHome: () -> Unit,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    val library by produceState<KnowledgeLibrary?>(null, editor.browseRoot, tick) {
        value = if (editor.browseRoot == null) KnowledgeLibrary.EMPTY
        else loadKnowledgeLibrary(context, editor, rescan = tick > 0)
    }
    var query by remember { mutableStateOf("") }
    var selectedTags by remember { mutableStateOf<Set<String>>(emptySet()) }
    var collapsed by remember { mutableStateOf<Set<String>>(emptySet()) }
    var editing by remember { mutableStateOf<KnowledgeTarget?>(null) }

    val docs = library?.docs.orEmpty().filter { doc ->
        val q = query.trim()
        (q.isEmpty() || doc.title.contains(q, ignoreCase = true) || doc.folder.contains(q, ignoreCase = true) ||
            doc.tags.any { it.contains(q, ignoreCase = true) }) &&
            (selectedTags.isEmpty() || doc.tags.any { it in selectedTags })
    }
    val grouped = docs.groupBy { it.book?.takeIf { b -> b.isNotBlank() } }.toList()
        .sortedWith { a, b ->
            when {
                a.first == null -> if (b.first == null) 0 else 1
                b.first == null -> -1
                else -> a.first!!.compareTo(b.first!!, ignoreCase = true)
            }
        }

    Column(Modifier.fillMaxSize()) {
        KnowledgeTopBar(
            title = stringResource(R.string.books),
            subtitle = library?.let { stringResource(R.string.books_subtitle, it.books.size, it.docs.size) },
            onBack = onBackToHome,
            sidebarOpen = sidebarOpen,
            onShowSidebar = onShowSidebar,
        ) {
            if (library != null) {
                IconButton(onClick = { tick++ }) {
                    Icon(XnotesIcons.refresh, stringResource(R.string.rescan_library), tint = palette.accent.toComposeColor(), modifier = Modifier.size(20.dp))
                }
            }
        }

        if (library == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.indexing_notes), color = palette.textDim.toComposeColor(), fontSize = 13.sp)
                }
            }
            return@Column
        }

        if (library!!.docs.isEmpty()) {
            EmptyKnowledge(
                icon = XnotesIcons.bookOpen,
                title = stringResource(R.string.books_empty),
                hint = stringResource(R.string.books_hint),
            )
            return@Column
        }

        val tags = library!!.tags
        if (tags.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                KnowledgeChip(
                    stringResource(R.string.all_tags),
                    selected = selectedTags.isEmpty(),
                    onClick = { selectedTags = emptySet() },
                )
                for (tag in tags.take(30)) {
                    KnowledgeChip(
                        "#$tag",
                        selected = tag in selectedTags,
                        onClick = { selectedTags = if (tag in selectedTags) selectedTags - tag else selectedTags + tag },
                    )
                }
            }
        }

        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (grouped.isEmpty()) {
                item {
                    Text(
                        if (query.isBlank()) stringResource(R.string.no_notes_filtered)
                        else stringResource(R.string.no_notes_match, query),
                        color = palette.textDim.toComposeColor(),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            for ((book, bookDocs) in grouped) {
                val sectionKey = book.orEmpty()
                val open = sectionKey !in collapsed || query.isNotBlank() || selectedTags.isNotEmpty()
                item(key = "book:$sectionKey") {
                    BookHeader(
                        book = book,
                        count = bookDocs.size,
                        open = open,
                        onClick = { collapsed = if (sectionKey in collapsed) collapsed - sectionKey else collapsed + sectionKey },
                    )
                }
                if (open) {
                    items(bookDocs, key = { it.key }) { doc ->
                        NoteRow(
                            doc = doc,
                            onOpen = { onOpenFile(doc.uri) },
                            onEdit = { editing = KnowledgeTarget(doc.key, doc.uri, doc.title) },
                        )
                    }
                }
            }
        }
    }

    editing?.let { target ->
        BookTagsDialog(editor, target, onDismiss = { editing = null }, onSaved = { tick++ })
    }
}

@Composable
private fun BookHeader(book: String?, count: Int, open: Boolean, onClick: () -> Unit) {
    val palette = LocalPalette.current
    val color = knowledgeColor(book, com.xnotes.graph.NodeKind.NOTE, palette)
    Row(
        Modifier.fillMaxWidth().clip(androidx.compose.material3.MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(
            book ?: stringResource(R.string.unfiled),
            color = palette.text.toComposeColor(),
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(count.toString(), color = palette.textDim.toComposeColor(), fontSize = 12.sp)
        Spacer(Modifier.width(4.dp))
        Icon(
            if (open) XnotesIcons.chevronDown else XnotesIcons.next,
            null,
            tint = palette.textDim.toComposeColor(),
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun NoteRow(doc: KnowledgeDoc, onOpen: () -> Unit, onEdit: () -> Unit) {
    val palette = LocalPalette.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(androidx.compose.material3.MaterialTheme.shapes.medium)
            .clickable(onClick = onOpen)
            .padding(start = 24.dp, end = 2.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(kindIcon(doc.kind), null, tint = palette.textDim.toComposeColor(), modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(doc.title, color = palette.text.toComposeColor(), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = buildString {
                if (doc.folder.isNotBlank()) append(doc.folder)
                if (doc.links.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(doc.links.size).append(" ")
                    append(if (doc.links.size == 1) "link" else "links")
                }
            }
            if (sub.isNotEmpty()) Text(sub, color = palette.textDim.toComposeColor(), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (doc.tags.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (tag in doc.tags.take(3)) Text("#$tag", color = palette.accent.toComposeColor(), fontSize = 11.sp)
                    if (doc.tags.size > 3) Text("+${doc.tags.size - 3}", color = palette.textDim.toComposeColor(), fontSize = 11.sp)
                }
            }
        }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.size(36.dp)) {
                Icon(XnotesIcons.more, stringResource(R.string.more), tint = palette.textDim.toComposeColor(), modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                MenuItem(stringResource(R.string.open), XnotesIcons.bookOpen, onClick = { menu = false; onOpen() })
                MenuItem(stringResource(R.string.book_and_tags), XnotesIcons.tag, onClick = { menu = false; onEdit() })
            }
        }
    }
}

@Composable
internal fun EmptyKnowledge(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, hint: String) {
    val palette = LocalPalette.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, null, tint = palette.textDim.toComposeColor(), modifier = Modifier.size(34.dp))
            Text(title, color = palette.text.toComposeColor(), fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(hint, color = palette.textDim.toComposeColor(), fontSize = 13.sp)
        }
    }
}
