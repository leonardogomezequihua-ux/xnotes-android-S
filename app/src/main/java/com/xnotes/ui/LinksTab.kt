package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
 * The note's connections while studying: its chapter and tags, the notes it links to, and the
 * notes linking back to it. Links are read from the note's live text, so one just typed appears
 * without closing the editor; the backlinks come from the stored index of the rest of the folder.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LinksTab(editor: Editor) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val target = openNoteTarget(editor)
    var tick by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<KnowledgeTarget?>(null) }
    val liveLinks = remember(editor.contentVersion, target?.key) { editor.liveWikiLinks() }
    val library by produceState<KnowledgeLibrary?>(null, editor.browseRoot, target?.key, tick) {
        value = if (editor.browseRoot == null) null else loadKnowledgeLibrary(context, editor)
    }
    val snap = remember(target?.key, tick) { target?.key?.let { editor.knowledge.get(it) } }
    val known = target?.let { library?.byKey?.get(it.key) }
    val book = known?.book ?: snap?.book
    val tags = known?.tags ?: snap?.tags.orEmpty()

    if (target == null) {
        Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.links_no_note),
                color = palette.textDim.toComposeColor(),
                fontSize = 13.sp,
            )
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Chapter and tags, with the way to edit them.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.connections_of),
                color = palette.text.toComposeColor(),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { editing = target }, modifier = Modifier.size(30.dp)) {
                Icon(XnotesIcons.edit, stringResource(R.string.book_and_tags), tint = palette.accent.toComposeColor(), modifier = Modifier.size(15.dp))
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(MaterialTheme.shapes.small).background(knowledgeColor(book, com.xnotes.graph.NodeKind.NOTE, palette)))
            Spacer(Modifier.width(6.dp))
            Text(
                book ?: stringResource(R.string.unfiled),
                color = palette.text.toComposeColor(),
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (tags.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (tag in tags) KnowledgeChip("#$tag")
            }
        }

        SectionLabel(stringResource(R.string.links_to), liveLinks.size)
        if (liveLinks.isEmpty()) {
            Text(stringResource(R.string.no_links_yet), color = palette.textDim.toComposeColor(), fontSize = 12.sp)
        }
        for (link in liveLinks) {
            val doc = library?.byTitle?.get(WikiLinks.normalize(link))?.firstOrNull()
            LinkRow(
                title = doc?.title ?: link,
                subtitle = doc?.folder?.takeIf { it.isNotBlank() },
                concept = doc == null,
                onClick = doc?.let { d -> { editor.openInPane?.invoke(d.uri) } },
            )
        }

        SectionLabel(stringResource(R.string.linked_from), library?.let { lib ->
            lib.docs.count { it.key != target.key && it.links.any { l -> WikiLinks.normalize(l) == WikiLinks.normalize(target.title) } }
        })
        when {
            library == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 1.5.dp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.indexing_notes), color = palette.textDim.toComposeColor(), fontSize = 12.sp)
            }
            else -> {
                val backlinks = library!!.docs.filter {
                    it.key != target.key && it.links.any { l -> WikiLinks.normalize(l) == WikiLinks.normalize(target.title) }
                }
                if (backlinks.isEmpty()) {
                    Text(stringResource(R.string.no_backlinks), color = palette.textDim.toComposeColor(), fontSize = 12.sp)
                }
                for (doc in backlinks) {
                    LinkRow(
                        title = doc.title,
                        subtitle = doc.folder.takeIf { it.isNotBlank() },
                        concept = false,
                        onClick = { editor.openInPane?.invoke(doc.uri) },
                    )
                }
            }
        }

        Text(
            stringResource(R.string.links_hint),
            color = palette.textDim.toComposeColor(),
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 4.dp),
        )
    }

    editing?.let { opened ->
        BookTagsDialog(editor, opened, onDismiss = { editing = null }, onSaved = { tick++ })
    }
}

@Composable
private fun SectionLabel(text: String, count: Int?) {
    val palette = LocalPalette.current
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, color = palette.textDim.toComposeColor(), fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (count != null && count > 0) Text(count.toString(), color = palette.textDim.toComposeColor(), fontSize = 11.sp)
    }
}

@Composable
private fun LinkRow(title: String, subtitle: String?, concept: Boolean, onClick: (() -> Unit)?) {
    val palette = LocalPalette.current
    Row(
        Modifier.fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (concept) XnotesIcons.tag else XnotesIcons.bookOpen,
            null,
            tint = if (concept) palette.textDim.toComposeColor() else palette.accent.toComposeColor(),
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (concept) "[[$title]]" else title,
                color = if (concept) palette.textDim.toComposeColor() else palette.text.toComposeColor(),
                fontSize = 12.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Text(subtitle, color = palette.textDim.toComposeColor(), fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (onClick != null) {
            Icon(XnotesIcons.next, null, tint = palette.textDim.toComposeColor(), modifier = Modifier.size(14.dp))
        }
    }
}
