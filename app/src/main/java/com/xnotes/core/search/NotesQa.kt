package com.xnotes.core.search

import java.text.Normalizer
import java.util.Locale

/**
 * "Ask notes": keyword retrieval over text already read out of the user's pages, then a prompt
 * that makes the model answer from those passages only and cite them by number.
 *
 * No embeddings and no second model: the passages are short, the questions are specific, and a
 * term-frequency ranking keeps the whole feature local and predictable. Every excerpt keeps the
 * note title and page it came from so the answer can link back to the page.
 */
object NotesQa {

    /** Text from one note page, ready to be split into passages. [page] is 1-based; 0 means no page. */
    data class Document(val uri: String, val title: String, val page: Int, val text: String)

    /** Where a passage lives, and what a citation opens. */
    data class Source(val uri: String, val title: String, val page: Int)

    data class Passage(val source: Source, val text: String)

    /** A passage that made the cut, numbered as the model must cite it. */
    data class Excerpt(val number: Int, val source: Source, val text: String)

    /**
     * Split [documents] into passages of a few hundred characters at paragraph and sentence
     * boundaries, so a retrieved passage is a readable thought rather than half a page.
     */
    fun passages(documents: List<Document>): List<Passage> {
        val out = ArrayList<Passage>()
        for (doc in documents) {
            if (doc.text.isBlank()) continue
            val source = Source(doc.uri, doc.title, doc.page)
            for (chunk in chunks(doc.text)) out += Passage(source, chunk)
        }
        return out
    }

    /**
     * The passages most likely to answer [question]. Terms that appear in a note's title weigh
     * more, repeated terms weigh a little more, and an exact phrase match weighs most. A passage
     * with no matching term is never sent: saying "not in the notes" is better than guessing.
     *
     * At most [max] excerpts, and never more than a few from one page, so one dense page cannot
     * crowd out the rest of the notes.
     */
    fun retrieve(
        question: String,
        passages: List<Passage>,
        max: Int = 8,
        budget: Int = 7_000,
    ): List<Excerpt> {
        val folded = fold(question)
        // Two letters matter (pH, IA, KV), so only the stoplist keeps grammar words out.
        val terms = WORD.findAll(folded)
            .map { it.value }
            .filter { it.length >= 2 && it !in STOP_WORDS }
            .distinct()
            .toList()
        if (terms.isEmpty() || passages.isEmpty()) return emptyList()

        val scored = passages.mapNotNull { passage ->
            val body = fold(passage.text)
            val title = fold(passage.source.title)
            var score = 0
            for (term in terms) {
                val hits = count(body, term)
                if (hits > 0) score += 1 + minOf(hits, 4)
                if (title.contains(term)) score += 3
            }
            if (terms.size > 1 && body.contains(folded)) score += 4
            if (score == 0) null else passage to score
        }.sortedByDescending { it.second }

        val picked = ArrayList<Excerpt>(max)
        val perPage = HashMap<String, Int>()
        var used = 0
        for ((passage, _) in scored) {
            if (picked.size >= max) break
            val key = passage.source.uri + "\u0000" + passage.source.page
            val already = perPage[key] ?: 0
            if (already >= 3) continue
            if (used + passage.text.length > budget) continue
            picked += Excerpt(picked.size + 1, passage.source, passage.text)
            perPage[key] = already + 1
            used += passage.text.length
        }
        return picked
    }

    /** The turn sent to the model: numbered excerpts, then the question. */
    fun prompt(question: String, excerpts: List<Excerpt>): String = buildString {
        appendLine("Excerpts from the user's notes:")
        appendLine()
        for (excerpt in excerpts) {
            val page = if (excerpt.source.page > 0) ", page ${excerpt.source.page}" else ""
            appendLine("[${excerpt.number}] ${excerpt.source.title}$page")
            appendLine(excerpt.text)
            appendLine()
        }
        append("Question: ")
        append(question)
    }

    /**
     * Rules the model cannot get from the excerpts: answer only from them, cite with the excerpt
     * numbers, and admit when the notes do not contain the answer.
     */
    const val SYSTEM_PROMPT =
        "You answer questions using only the numbered excerpts from the user's own notes. " +
            "Cite the excerpts you use with their numbers in square brackets, like [1] or [2][3]. " +
            "Never cite a number that is not in the excerpts. If the excerpts do not contain the " +
            "answer, say so plainly instead of filling the gap from general knowledge. " +
            "Answer in the language of the question, concisely, and set any mathematics in LaTeX."

    // --- text handling ---

    /** A passage is about one idea: short enough to cite, long enough to be worth citing. */
    private const val CHUNK_CHARS = 800

    private val WORD = Regex("[\\p{L}\\p{N}]+")

    /** Lowercase, accents removed, so "ecuación" and "ecuacion" rank together. */
    private fun fold(text: String): String =
        Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(ACCENTS, "")

    private val ACCENTS = Regex("\\p{Mn}+")

    /** Non-overlapping occurrences; enough to reward repetition without counting substrings twice. */
    private fun count(haystack: String, needle: String): Int {
        var at = haystack.indexOf(needle)
        var n = 0
        while (at >= 0) {
            n++
            at = haystack.indexOf(needle, at + needle.length)
        }
        return n
    }

    /**
     * Paragraphs first; a paragraph longer than [CHUNK_CHARS] is cut at the last sentence end
     * (or space) before the limit, so chunks stay grammatical.
     */
    private fun chunks(text: String): List<String> {
        val out = ArrayList<String>()
        for (paragraph in text.split(PARAGRAPH).map { it.trim() }.filter { it.isNotEmpty() }) {
            if (paragraph.length <= CHUNK_CHARS) {
                out += paragraph
                continue
            }
            var start = 0
            while (start < paragraph.length) {
                var end = minOf(paragraph.length, start + CHUNK_CHARS)
                if (end < paragraph.length) {
                    val boundary = boundaryBefore(paragraph, start, end)
                    if (boundary > start) end = boundary
                }
                out += paragraph.substring(start, end).trim()
                start = end
                while (start < paragraph.length && paragraph[start].isWhitespace()) start++
            }
        }
        return out.filter { it.isNotBlank() }
    }

    /** The last sentence end, or else the last space, in [start, end); [start] if there is none. */
    private fun boundaryBefore(text: String, start: Int, end: Int): Int {
        for (i in end - 1 downTo start + CHUNK_CHARS / 2) {
            if (text[i] in SENTENCE_ENDS) return i + 1
        }
        for (i in end downTo start + CHUNK_CHARS / 2) {
            if (text[i - 1].isWhitespace()) return i
        }
        return start
    }

    private val PARAGRAPH = Regex("\\n\\s*\\n")
    private val SENTENCE_ENDS = charArrayOf('.', '!', '?', ';', '\n', '。', '？', '！')

    /**
     * Words that carry the grammar rather than the question, in the two languages these notes are
     * most often written in. Keeping them out stops "what is the..." from matching everything.
     */
    private val STOP_WORDS = setOf(
        // Spanish, including the two-letter words that would otherwise match everything
        "el", "la", "lo", "un", "al", "se", "su", "es", "en", "de", "da", "di", "no", "si",
        "mi", "tu", "ya", "ni", "me", "te", "le", "nos", "os", "y", "o", "a", "e", "u",
        "que", "los", "las", "del", "una", "uno", "unos", "unas", "por", "para", "con", "sin",
        "como", "cómo", "cuando", "cuándo", "donde", "dónde", "porque", "sobre", "entre", "este",
        "esta", "estos", "estas", "ese", "esa", "esos", "esas", "hay", "ser", "son", "fue", "era",
        "sus", "mis", "tus", "mas", "más", "pero", "sino", "todo", "toda", "todos", "todas", "cual",
        "cuál", "cuales", "cuáles", "quien", "quién", "quienes", "qué", "cuyo", "cuya", "muy",
        "también", "tambien", "solo", "sólo", "desde", "hasta", "según", "segun", "otra", "otro",
        // English
        "an", "as", "at", "be", "by", "do", "if", "in", "is", "it", "my", "of", "on", "or",
        "so", "to", "up", "us", "we", "he", "she",
        "the", "and", "for", "are", "was", "were", "you", "your", "with", "this", "that", "these",
        "those", "from", "have", "has", "had", "does", "did", "what", "when", "where", "which",
        "who", "whom", "why", "how", "can", "could", "should", "would", "about", "into", "than",
        "then", "them", "they", "there", "here", "its", "our", "not", "but", "all", "any", "some",
        "will", "just", "been", "being", "also", "more", "most", "such", "only", "own", "same",
    )
}
