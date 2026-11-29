package com.xnotes.core.model

import com.xnotes.core.util.DocumentKind
import java.util.Locale

/**
 * Wiki-link syntax shared by the note scanner, the graph and the backlinks panel.
 *
 * `[[Target]]`, `[[Target|label]]` and `[[Target#heading]]` all link to the note or concept
 * named Target. Single brackets, bare `#tags` and Markdown links are not links. Matching is
 * case- and whitespace-insensitive, as in Obsidian.
 */
object WikiLinks {

    /** Most links kept from one note; a runaway page cannot flood the graph. */
    const val MAX_LINKS = 200

    /** Longest link target kept, in characters. */
    const val MAX_TARGET = 160

    private val PATTERN = Regex("""\[\[([^\[\]\n]{1,160})]]""")
    private val SPACES = Regex("""\s+""")

    /** The link targets written in [text], cleaned, deduplicated and in first-seen order. */
    fun extract(text: String): List<String> {
        if (text.indexOf("[[") < 0) return emptyList()
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (m in PATTERN.findAll(text)) {
            val target = target(m.groupValues[1]) ?: continue
            if (seen.add(normalize(target))) {
                out.add(target)
                if (out.size == MAX_LINKS) break
            }
        }
        return out
    }

    /** [raw] reduced to the target, or null when it names nothing (an empty or heading-only link). */
    fun target(raw: String): String? {
        var s = raw.substringBefore('|')
        s = s.substringBefore('#')
        s = SPACES.replace(s, " ").trim().trim('|').trim()
        if (s.isEmpty()) return null
        return s.take(MAX_TARGET)
    }

    /** The comparison form of a title: case folded, inner whitespace collapsed, trimmed. */
    fun normalize(title: String): String = SPACES.replace(title.trim(), " ").lowercase(Locale.ROOT)

    /**
     * The stored form of a tag: no leading `#`, lower case, and spaces joined with hyphens so a
     * multi-word tag stays one token. Returns null for an empty tag.
     */
    fun normalizeTag(raw: String): String? {
        val s = raw.trim().trimStart('#').trim()
        if (s.isEmpty()) return null
        return SPACES.replace(s, "-").lowercase(Locale.ROOT).take(MAX_TARGET)
    }

    /** Tags written inline in [text], as `#tag` at a word start; cleaned like [normalizeTag]. */
    fun inlineTags(text: String): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        var i = 0
        while (i < text.length) {
            if (text[i] == '#' && (i == 0 || text[i - 1].isWhitespace() || text[i - 1] in "([{")) {
                var j = i + 1
                while (j < text.length && (text[j].isLetterOrDigit() || text[j] == '_' || text[j] == '-' || text[j] == '/')) j++
                // Letters and digits include accents in Kotlin; a lone '#' before punctuation is not a tag.
                if (j > i + 1) {
                    val tag = normalizeTag(text.substring(i, j))
                    if (tag != null && seen.add(tag)) out.add(tag)
                    i = j
                    continue
                }
            }
            i++
        }
        return out
    }
}

/**
 * A note as the knowledge layer sees it: its identity on disk, the chapter it belongs to, its
 * tags, and the links it holds (detected in its text plus the ones the reader added by hand).
 */
data class KnowledgeDoc(
    val key: String,
    val uri: String,
    val title: String,
    val kind: DocumentKind,
    val book: String? = null,
    val tags: List<String> = emptyList(),
    val autoLinks: List<String> = emptyList(),
    val manualLinks: List<String> = emptyList(),
    /** Folders between the storage root and the note, for disambiguating same-named notes. */
    val folder: String = "",
    val modified: Long = 0,
) {
    val links: List<String> get() = autoLinks + manualLinks
}

/** Everything the Books and Graph views draw from, built once per scan. */
data class KnowledgeLibrary(
    val docs: List<KnowledgeDoc>,
    /** Chapter names in use, sorted. */
    val books: List<String>,
    /** Tags in use, most-used first. */
    val tags: List<String>,
) {
    val byKey: Map<String, KnowledgeDoc> = docs.associateBy { it.key }
    val byTitle: Map<String, List<KnowledgeDoc>> = docs.groupBy { WikiLinks.normalize(it.title) }

    companion object {
        val EMPTY = KnowledgeLibrary(emptyList(), emptyList(), emptyList())
    }
}
