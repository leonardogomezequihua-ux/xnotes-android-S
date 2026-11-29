package com.xnotes.platform

import android.content.Context
import android.net.Uri
import com.xnotes.core.model.WikiLinks
import com.xnotes.core.util.DocumentKind
import java.io.ByteArrayOutputStream

/**
 * Reads the wiki links out of a note's stored manifest without opening the note.
 *
 * Both `.xnote` and `.xcanvas` keep every text box's text in `manifest.json`, so the ZIP is
 * streamed only until that entry ends. A PDF carries no xnotes manifest, and its annotations are
 * not note text, so it contributes no automatic links (it can still be filed and linked by hand).
 */
object KnowledgeScanner {

    /** Manifest bytes read at most; text after this is ignored in very large notes. */
    private const val MAX_MANIFEST_BYTES = 3 * 1024 * 1024

    fun wikiLinks(context: Context, uri: String, kind: DocumentKind): List<String> {
        if (kind == DocumentKind.PDF) return emptyList()
        return runCatching {
            context.contentResolver.openInputStream(Uri.parse(uri))?.use { input ->
                java.util.zip.ZipInputStream(input).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        if (entry.name == "manifest.json") {
                            val bytes = readCapped(zip, MAX_MANIFEST_BYTES)
                            return@runCatching WikiLinks.extract(String(bytes, Charsets.UTF_8))
                        }
                        entry = zip.nextEntry
                    }
                    emptyList()
                }
            } ?: emptyList()
        }.getOrDefault(emptyList())
    }

    /** Up to [cap] bytes of [input]; the manifest is UTF-8, and a cut tail costs at most one link. */
    private fun readCapped(input: java.io.InputStream, cap: Int): ByteArray {
        val out = ByteArrayOutputStream(minOf(cap, 64 * 1024))
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (total < cap) {
            val n = input.read(buf, 0, minOf(buf.size, cap - total))
            if (n < 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }
}
