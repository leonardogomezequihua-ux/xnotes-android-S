package com.xnotes.platform

import com.xnotes.core.model.WikiLinks
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The lightweight study index, kept beside the app's other config files as
 * `filesDir/config/knowledge_graph.json`. It never touches a `.xnote` bundle: a document is
 * identified by its canonical storage key, and the entry only says which chapter and tags it
 * belongs to, the wiki links it holds, and the file time those links were read at.
 *
 * A file changed since [Snapshot.modified] is read again; the reader only pays for the ZIP's
 * manifest, not the note's pages or assets. Writes are batched on a background thread because a
 * first scan fills many entries at once.
 */
class KnowledgeGraphStore(private val store: JsonStore) {

    data class Snapshot(
        val key: String,
        val title: String,
        val book: String?,
        val tags: List<String>,
        val links: List<String>,
        val manualLinks: List<String>,
        val modified: Long,
    )

    private class Entry(
        var title: String,
        var book: String?,
        var tags: List<String>,
        var links: List<String>,
        var manual: List<String>,
        var modified: Long,
    )

    private val docs: LinkedHashMap<String, Entry> = load()
    private val writer = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "knowledge-graph").apply { isDaemon = true }
    }
    private var scheduled = false

    private fun load(): LinkedHashMap<String, Entry> {
        val out = LinkedHashMap<String, Entry>()
        val all = store.read().optJSONObject(KEY_DOCS) ?: return out
        for (key in all.keys()) {
            val j = all.optJSONObject(key) ?: continue
            out[key] = Entry(
                title = j.optString("title", ""),
                book = j.optString("book", "").takeIf { it.isNotBlank() },
                tags = strings(j.optJSONArray("tags")),
                links = strings(j.optJSONArray("links")),
                manual = strings(j.optJSONArray("manual")),
                modified = j.optLong("modified", 0L),
            )
        }
        return out
    }

    @Synchronized
    fun get(key: String): Snapshot? = docs[key]?.let { snapshot(key, it) }

    /** Every entry, by title then key, for menus and pickers. */
    @Synchronized
    fun all(): List<Snapshot> = docs.entries
        .map { (key, e) -> snapshot(key, e) }
        .sortedWith(compareBy<Snapshot> { it.title.lowercase() }.thenBy { it.key })

    /** The chapter names and tags in use, for suggestions. */
    @Synchronized
    fun vocabularies(): Pair<List<String>, List<String>> {
        val books = docs.values.mapNotNull { it.book }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        val tags = docs.values.flatMap { it.tags }.groupingBy { it }.eachCount()
            .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key }
        return books to tags
    }

    /** Records the links read from a file at [modified]; false when the entry was already current. */
    @Synchronized
    fun scan(key: String, title: String, modified: Long, links: List<String>): Boolean {
        val e = docs[key]
        if (e != null && e.modified == modified && e.title == title) return false
        val entry = e ?: Entry(title, null, emptyList(), emptyList(), emptyList(), modified).also { docs[key] = it }
        entry.title = title
        entry.links = cleanLinks(links)
        entry.modified = modified
        writeSoon()
        return true
    }

    /**
     * The open note's links, read from the live document. They do not stamp [modified], so the
     * next scan still re-reads the file once it changes on disk.
     */
    @Synchronized
    fun updateLive(key: String, title: String, links: List<String>) {
        val e = docs.getOrPut(key) { Entry(title, null, emptyList(), emptyList(), emptyList(), 0L) }
        val cleaned = cleanLinks(links)
        if (e.title == title && e.links == cleaned) return
        e.title = title
        e.links = cleaned
        writeSoon()
    }

    @Synchronized
    fun setBook(key: String, title: String, book: String?) {
        val e = docs.getOrPut(key) { Entry(title, null, emptyList(), emptyList(), emptyList(), 0L) }
        e.title = title
        e.book = book?.trim()?.takeIf { it.isNotEmpty() }
        writeSoon()
    }

    @Synchronized
    fun setTags(key: String, title: String, tags: List<String>) {
        val e = docs.getOrPut(key) { Entry(title, null, emptyList(), emptyList(), emptyList(), 0L) }
        e.title = title
        e.tags = tags.mapNotNull { WikiLinks.normalizeTag(it) }.distinct()
        writeSoon()
    }

    @Synchronized
    fun setManualLinks(key: String, title: String, links: List<String>) {
        val e = docs.getOrPut(key) { Entry(title, null, emptyList(), emptyList(), emptyList(), 0L) }
        e.title = title
        e.manual = cleanLinks(links)
        writeSoon()
    }

    /** Forgets entries whose key no longer belongs to the tree (a deleted or moved note). */
    @Synchronized
    fun removeMatching(predicate: (String) -> Boolean) {
        if (docs.keys.removeAll(predicate)) writeSoon()
    }

    @Synchronized
    fun clear() {
        docs.clear()
        writeSoon()
    }

    /** Write any pending change now, for pause/destroy. */
    fun flush() {
        val col: JSONObject
        synchronized(this) {
            scheduled = false
            col = snapshotJson()
        }
        store.write(col)
    }

    private fun snapshot(key: String, e: Entry) = Snapshot(
        key = key,
        title = e.title,
        book = e.book,
        tags = e.tags,
        links = e.links,
        manualLinks = e.manual,
        modified = e.modified,
    )

    private fun cleanLinks(links: List<String>): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (raw in links) {
            val target = WikiLinks.target(raw) ?: continue
            if (seen.add(WikiLinks.normalize(target))) {
                out.add(target)
                if (out.size == WikiLinks.MAX_LINKS) break
            }
        }
        return out
    }

    // Called with the lock held.
    private fun writeSoon() {
        if (scheduled) return
        scheduled = true
        writer.schedule({ flush() }, WRITE_DELAY_MS, TimeUnit.MILLISECONDS)
    }

    // Called with the lock held.
    private fun snapshotJson(): JSONObject {
        val docsJson = JSONObject()
        for ((key, e) in docs) {
            docsJson.put(
                key,
                JSONObject()
                    .put("title", e.title)
                    .put("book", e.book ?: "")
                    .put("tags", JSONArray(e.tags))
                    .put("links", JSONArray(e.links))
                    .put("manual", JSONArray(e.manual))
                    .put("modified", e.modified),
            )
        }
        return JSONObject().put("format", FORMAT).put(KEY_DOCS, docsJson)
    }

    private fun strings(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        val out = ArrayList<String>(a.length())
        for (i in 0 until a.length()) a.optString(i, "").takeIf { it.isNotBlank() }?.let { out.add(it) }
        return out
    }

    private companion object {
        const val FORMAT = 1
        const val KEY_DOCS = "docs"
        const val WRITE_DELAY_MS = 400L
    }
}
