package com.xnotes.platform

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject

/**
 * One page's recognised text, kept beside the app's config so it survives a restart: [page] is
 * 1-based as the reader counts pages, [uri] is the note's SAF identity (empty for a note with no
 * file), and [source] says whether the whole page or a selection produced it.
 */
data class NoteOcrEntry(
    val uri: String,
    val title: String,
    val page: Int,
    val text: String,
    val updated: Long,
    val source: String,
)

/** An OCR request waiting to be read: the cropped image, where it came from, and how to save it. */
class OcrRequest(
    val bitmap: Bitmap,
    val uri: String,
    val title: String,
    val page: Int,
    /** A page read replaces that page's text; a selection read adds to it. */
    val replace: Boolean,
)

/**
 * The text an AI vision model has read out of the user's pages, indexed by note and page under
 * `filesDir/config/note_ocr.json`. It is what "Ask notes" searches when it needs a passage that
 * only exists as handwriting or inside a photographed page.
 *
 * Kept deliberately simple: the text is stored as read, one entry per note page, and a newer read
 * of the same page replaces or extends it. No vectors, no model, no network.
 */
class NoteOcrStore(private val store: JsonStore) {

    val entries = mutableStateListOf<NoteOcrEntry>()

    init {
        entries.addAll(readEntries())
    }

    /** How many pages have text, for the panel's hint. */
    val pageCount: Int get() = entries.size

    /**
     * Re-read the file. Each split pane owns a store, so the pane answering a question must see
     * what the other pane OCR'd after this one was built.
     */
    fun refresh() {
        val fresh = readEntries()
        if (fresh != entries) {
            entries.clear()
            entries.addAll(fresh)
        }
    }

    fun textFor(uri: String, page: Int): String? =
        entries.firstOrNull { it.uri == uri && it.page == page }?.text

    /**
     * Save [text] for [uri]'s [page]. [replace] swaps the page's text (a whole-page read);
     * otherwise the new text is added after what is already there, since a selection is one part
     * of a page. Identical text is not appended twice.
     */
    fun put(
        uri: String,
        title: String,
        page: Int,
        text: String,
        replace: Boolean,
        source: String,
    ) {
        val clean = text.trim().take(MAX_PAGE_CHARS)
        if (clean.isEmpty()) return
        val at = entries.indexOfFirst { it.uri == uri && it.page == page }
        val now = System.currentTimeMillis()
        if (at >= 0) {
            val previous = entries[at]
            val body = if (replace || previous.text.contains(clean)) clean else previous.text + "\n\n" + clean
            entries[at] = previous.copy(title = title, text = body, updated = now, source = source)
        } else {
            entries.add(
                0,
                NoteOcrEntry(
                    uri = uri,
                    title = title,
                    page = page,
                    text = clean,
                    updated = now,
                    source = source,
                ),
            )
            while (entries.size > MAX_ENTRIES) entries.removeAt(entries.lastIndex)
        }
        save()
    }

    // --- persistence ---

    private fun readEntries(): List<NoteOcrEntry> {
        val array = store.read().optJSONArray(KEY_ENTRIES) ?: return emptyList()
        val out = ArrayList<NoteOcrEntry>(array.length())
        for (i in 0 until array.length()) {
            val json = array.optJSONObject(i) ?: continue
            val text = json.optString("text", "")
            if (text.isBlank()) continue
            out += NoteOcrEntry(
                uri = json.optString("uri", ""),
                title = json.optString("title", ""),
                page = json.optInt("page", 0).coerceAtLeast(0),
                text = text,
                updated = json.optLong("updated", 0L),
                source = json.optString("source", SOURCE_PAGE),
            )
        }
        return out
    }

    private fun save() {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("uri", entry.uri)
                    .put("title", entry.title)
                    .put("page", entry.page)
                    .put("text", entry.text)
                    .put("updated", entry.updated)
                    .put("source", entry.source),
            )
        }
        store.write(JSONObject().put("format", FORMAT).put(KEY_ENTRIES, array))
    }

    companion object {
        const val SOURCE_PAGE = "page"
        const val SOURCE_SELECTION = "selection"

        private const val FORMAT = 1
        private const val KEY_ENTRIES = "entries"

        /**
         * A page longer than this is almost certainly not a page. The cap keeps one runaway model
         * reply from filling the index (and every Ask-notes request that follows it).
         */
        private const val MAX_PAGE_CHARS = 20_000
        private const val MAX_ENTRIES = 2_000
    }
}
