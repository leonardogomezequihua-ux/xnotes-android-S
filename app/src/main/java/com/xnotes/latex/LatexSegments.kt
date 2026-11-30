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

/** The delimiters a model wraps a formula in, in the order the reply is searched for one. */
private val MATH_DELIMITERS = listOf("\\[" to "\\]", "$$" to "$$", "\\(" to "\\)")

/**
 * The first formula in a model reply, or null when the reply holds none.
 *
 * Models answer with prose however they were asked ("Here is the LaTeX: \[x^2+1\]"), wrap the
 * answer in a code fence, or obey and send the expression alone. A reply is read in that order:
 * the first `\[...\]`, `$$...$$` or `\(...\)` span, then the first fenced block, then the whole
 * reply when it is LaTeX and nothing else, then the span between the outermost braces or dollars.
 * A sentence with no formula in it — "The answer is 42" — yields null, so the caller can say so
 * instead of trying to typeset prose.
 */
fun cleanLatexReply(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return null

    for ((open, close) in MATH_DELIMITERS) {
        between(text, open, close)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    }

    // A fenced block is the model's own "here is the code" signal, so its contents are read as
    // LaTeX whatever the words around the fence say.
    firstFencedBlock(text)?.let { block ->
        val body = latexBody(block)
        if (body.isNotEmpty()) return body
    }

    val unwrapped = latexBody(text)
    if (unwrapped.isNotEmpty() && !looksLikeProse(unwrapped)) return unwrapped

    // Last resort: a formula set inside a sentence without delimiters ("so we get {x^2+1}.").
    // The marks keep a pair of price signs ("$5 and $6") from passing as maths.
    return outerMathSpan(text)?.takeIf { it.isNotEmpty() && hasMathSignal(it) && !looksLikeProse(it) }
}

/** The text between the first [open] and the [close] that follows it, or null when either is absent. */
private fun between(text: String, open: String, close: String): String? {
    val start = text.indexOf(open)
    if (start < 0) return null
    val end = text.indexOf(close, start + open.length)
    return if (end < 0) null else text.substring(start + open.length, end)
}

/**
 * The first fenced block in [text], without its fence lines, or null when there is none. Prose
 * before or after the fence is left out: the block is what the model meant to hand over.
 */
private fun firstFencedBlock(text: String): String? {
    val open = text.indexOf("```")
    if (open < 0) return null
    val start = open + 3
    val newline = text.indexOf('\n', start)
    val close = text.indexOf("```", start)
    if (newline >= 0 && (close < 0 || newline < close)) {
        // "```latex\n...\n```": the block starts on the line after the fence.
        return if (close < 0) text.substring(newline + 1) else text.substring(newline + 1, close)
    }
    if (close < 0) return null
    // "```latex x^2 ```": one line, so the first token is the fence's language, not the formula.
    val body = text.substring(start, close).trim()
    return body.substringAfter(' ', body)
}

/** The span between the first `{` or `$` and the last `}` or `$`, or null when there is no such pair. */
private fun outerMathSpan(text: String): String? {
    val start = text.indexOfFirst { it == '{' || it == '$' }
    if (start < 0) return null
    val end = text.lastIndexOfAny(charArrayOf('}', '$'))
    if (end <= start + 1) return null
    return text.substring(start + 1, end).trim()
}

/** Whether [text] carries at least one of the marks an expression is written with. */
private fun hasMathSignal(text: String): Boolean =
    text.contains('\\') || text.any { it in "^_=+-*/<>" }

/**
 * Whether [text] reads as a sentence rather than as maths: a run of four or more letters that is
 * neither a command name (`\frac`) nor inside a group (`\text{speed}`), which is how prose looks
 * and how formulas do not.
 */
private fun looksLikeProse(text: String): Boolean {
    var depth = 0
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            c == '\\' -> {
                i++
                while (i < text.length && text[i].isLetter()) i++
                continue
            }
            c == '{' -> depth++
            c == '}' -> if (depth > 0) depth--
            c.isLetter() && depth == 0 -> {
                val start = i
                while (i < text.length && text[i].isLetter()) i++
                if (i - start >= 4) return true
                continue
            }
        }
        i++
    }
    return false
}
