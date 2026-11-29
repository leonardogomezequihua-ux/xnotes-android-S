package com.xnotes.ui

import android.content.Context
import com.xnotes.core.model.KnowledgeDoc
import com.xnotes.core.model.KnowledgeLibrary
import com.xnotes.core.model.WikiLinks
import com.xnotes.core.util.DocumentKind
import com.xnotes.platform.KnowledgeScanner
import com.xnotes.platform.PdfExports
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/** At most this many documents are indexed in one pass; a storage root beyond it still opens. */
private const val MAX_DOCS = 600

/**
 * Walks the storage tree, reads the wiki links of files whose manifest changed since the last
 * index, and merges each file with its stored book, tags and manual links.
 *
 * The open note's links are taken from its live text instead of its file, so a link typed a
 * second ago is already a backlink. Call from a coroutine: the walk and the ZIP reads are IO.
 */
internal suspend fun loadKnowledgeLibrary(
    context: Context,
    editor: Editor,
    rescan: Boolean = false,
): KnowledgeLibrary {
    val root = editor.browseRoot ?: return KnowledgeLibrary.EMPTY
    // Read the live note on the caller's (main) thread; documents are not thread-safe.
    // Only an actually open note lends its live text; a closed one must keep its stored links.
    val liveKey = if (editor.noteOpen) editor.currentKnowledgeKey() else null
    val liveLinks = if (editor.noteOpen) editor.liveWikiLinks() else emptyList()
    val liveTitle = if (editor.noteOpen) editor.state.document.title else null

    return withContext(Dispatchers.IO) {
        val entities = ArrayList<Triple<BrowseEntry, DocumentKind, String>>()
        val seen = HashSet<String>()
        val stack = ArrayDeque<Pair<String, String>>()
        stack.addLast(editor.browseRootDocId(root) to "")
        while (stack.isNotEmpty() && entities.size < MAX_DOCS) {
            coroutineContext.ensureActive()
            val (docId, folder) = stack.removeLast()
            if (!seen.add(docId)) continue
            for (entry in editor.browseChildren(root, docId)) {
                if (entry.isDir) {
                    val path = if (folder.isEmpty()) entry.name else "$folder / ${entry.name}"
                    stack.addLast(editor.browseDocId(entry.documentUri) to path)
                } else {
                    val kind = DocumentKind.ofName(entry.name) ?: continue
                    entities.add(Triple(entry, kind, folder))
                    if (entities.size >= MAX_DOCS) break
                }
            }
        }

        val docs = ArrayList<KnowledgeDoc>(entities.size)
        for ((entry, kind, folder) in entities) {
            coroutineContext.ensureActive()
            val key = PdfExports.keyOf(entry.documentUri)
            val title = DocumentKind.stripSuffix(entry.name)
            val before = editor.knowledge.get(key)
            val stale = before == null || before.modified != entry.modified || before.title != title
            if (stale) {
                val links = KnowledgeScanner.wikiLinks(context, entry.documentUri, kind)
                editor.knowledge.scan(key, title, entry.modified, links)
            }
            if (key == liveKey) editor.knowledge.updateLive(key, liveTitle ?: title, liveLinks)
            val snap = editor.knowledge.get(key)
            val auto = if (key == liveKey) liveLinks else snap?.links.orEmpty()
            docs.add(
                KnowledgeDoc(
                    key = key,
                    uri = entry.documentUri,
                    title = title,
                    kind = kind,
                    book = snap?.book,
                    tags = snap?.tags.orEmpty(),
                    autoLinks = auto,
                    manualLinks = snap?.manualLinks.orEmpty(),
                    folder = folder,
                    modified = entry.modified,
                ),
            )
        }

        val books = docs.mapNotNull { it.book }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        val tags = docs.flatMap { it.tags }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        KnowledgeLibrary(
            docs = docs.sortedWith(compareBy<KnowledgeDoc> { WikiLinks.normalize(it.title) }.thenBy { it.folder }),
            books = books,
            tags = tags,
        )
    }
}
