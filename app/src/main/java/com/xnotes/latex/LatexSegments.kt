package com.xnotes.latex

/** A run of a reply: either plain text ([latex] null) or a formula to set. */
data class LatexSegment(
    val text: String = "",
    val latex: String? = null,
    /** An equation on its own line (`\[...\]`, `$$...$$`) rather than inline (`\(...\)`). */
    val display: Boolean = false,
)

/**
 * Split [source] into plain runs and the LaTeX between `\(...\)`, `\[...\]` and `$$...$$`.
 * An unclosed delimiter is left as ordinary text, so a half-typed formula never swallows the rest
 * of a reply. Single `$...$` is deliberately not treated as math: a tutor replying about prices
 * would otherwise lose text.
 */
fun parseLatexSegments(source: String): List<LatexSegment> {
    if (source.isEmpty()) return emptyList()
    val out = ArrayList<LatexSegment>()
    val plain = StringBuilder()
    var i = 0
    fun flushPlain() {
        if (plain.isNotEmpty()) {
            out += LatexSegment(text = plain.toString())
            plain.setLength(0)
        }
    }
    while (i < source.length) {
        val open = when {
            source.startsWith("$$", i) -> "$$"
            source.startsWith("\\[", i) -> "\\["
            source.startsWith("\\(", i) -> "\\("
            else -> null
        }
        if (open == null) {
            plain.append(source[i])
            i++
            continue
        }
        val close = when (open) {
            "$$" -> "$$"
            "\\[" -> "\\]"
            else -> "\\)"
        }
        val end = source.indexOf(close, i + open.length)
        if (end < 0) {
            // Unclosed: keep the delimiter as text and carry on.
            plain.append(source[i])
            i++
            continue
        }
        val body = source.substring(i + open.length, end).trim()
        i = end + close.length
        if (body.isEmpty()) continue
        flushPlain()
        out += LatexSegment(latex = body, display = open != "\\(")
    }
    flushPlain()
    return out
}

/**
 * The LaTeX inside [source], without one pair of enclosing delimiters. A reply that ignored the
 * instruction and wrapped its answer in `$$` or a code fence still renders.
 */
fun latexBody(source: String): String {
    var value = source.trim()
    if (value.startsWith("```")) {
        val newline = value.indexOf('\n')
        if (newline >= 0) value = value.substring(newline + 1)
        if (value.endsWith("```")) value = value.dropLast(3)
        value = value.trim()
    }
    val pairs = listOf("\\[" to "\\]", "\\(" to "\\)", "$$" to "$$", "$" to "$")
    for ((open, close) in pairs) {
        if (value.length > open.length + close.length &&
            value.startsWith(open) && value.endsWith(close)
        ) {
            return value.substring(open.length, value.length - close.length).trim()
        }
    }
    return value
}

/** A model reply reduced to pure LaTeX: no prose fences, no delimiters. */
fun cleanLatexReply(raw: String): String = latexBody(raw)
