package com.xnotes.core.graph

/**
 * Bridges the LaTeX the app's formula tools produce (and the plain algebra a user types) to the
 * grapher's parser. It rewrites the handful of constructs that mean something structurally —
 * `\frac`, `\sqrt`, `^` groups and the function names — and then hands the text to
 * [MathExpression].
 *
 * A leading label is dropped, so `y = x^2` and `f(x) = \sin(x)` graph the right-hand side. Whether
 * the result needs one dimension or two is decided from the variables it actually uses.
 */
object LatexMath {

    /** Which plane an expression lives in. */
    enum class Dimension(val kind: PlotKind) {
        /** Only x (or no variable at all). */
        TWO_D(PlotKind.EXPLICIT_2D),

        /** x and y together; plotted by the 3D view. */
        THREE_D(PlotKind.EXPLICIT_3D),
    }

    sealed interface Result {
        data class Success(val expression: MathExpression, val dimension: Dimension) : Result

        data class Failure(val message: String) : Result
    }

    /** Parses [source] and classifies it; a failure carries a message fit to show the user. */
    fun parse(source: String): Result {
        val equation = rightHandSideOf(source.trim())
        if (equation.isBlank()) return Result.Failure("Type an equation first")
        val normalized = try {
            normalize(equation)
        } catch (e: LatexSyntaxException) {
            return Result.Failure(e.message.orEmpty())
        }
        if ('=' in normalized) {
            return Result.Failure("Write only the right-hand side, as in sin(x)")
        }
        val expression = try {
            MathExpression.parse(normalized)
        } catch (e: MathSyntaxException) {
            return Result.Failure(e.message.orEmpty())
        }
        val dimension = if ("y" in expression.variables) Dimension.THREE_D else Dimension.TWO_D
        return Result.Success(expression, dimension)
    }

    /**
     * The parser's spelling of [source]: LaTeX commands replaced by names and operators, and
     * braces turned into parentheses so `x^{2}` and `\frac{x}{2}` read as groups.
     */
    fun normalize(source: String): String =
        replaceCommands(source).replace('{', '(').replace('}', ')')

    /**
     * The commands that stand for a name, an operator or nothing at all. Spacing and sizing
     * commands drop out; `\frac` and `\sqrt` are handled separately because they take arguments.
     */
    private val COMMANDS: Map<String, String> = mapOf(
        "cdot" to "*",
        "times" to "*",
        "div" to "/",
        "pi" to "pi",
        "sin" to "sin",
        "cos" to "cos",
        "tan" to "tan",
        "ln" to "ln",
        "log" to "log",
        "abs" to "abs",
        "left" to "",
        "right" to "",
        "big" to "",
        "Big" to "",
        "bigg" to "",
        "Bigg" to "",
        "bigl" to "",
        "bigr" to "",
        "Bigl" to "",
        "Bigr" to "",
        "displaystyle" to "",
        "limits" to "",
        "quad" to "",
        "qquad" to "",
    )

    /** `y = …`, `z = …`, `f(x) = …` and `g(x) = …` name the left side rather than the function. */
    private val EQUATION_LABEL = Regex("(?i)^\\s*(?:[yz]|f\\s*\\(\\s*x\\s*\\)|g\\s*\\(\\s*x\\s*\\))\\s*=")

    /** [source] without a leading `y =`, `z =`, `f(x) =` or `g(x) =`, trimmed. */
    internal fun rightHandSideOf(source: String): String = source.replaceFirst(EQUATION_LABEL, "").trim()

    private fun replaceCommands(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        while (i < source.length) {
            val c = source[i]
            if (c != '\\') {
                out.append(c)
                i++
                continue
            }
            var end = i + 1
            while (end < source.length && source[end].isLetter()) end++
            val name = source.substring(i + 1, end)
            when {
                name == "frac" || name == "dfrac" || name == "tfrac" -> {
                    val numerator = readGroup(source, end)
                        ?: throw LatexSyntaxException("\\frac needs braces, as in \\frac{x}{2}")
                    val denominator = readGroup(source, numerator.second)
                        ?: throw LatexSyntaxException("\\frac needs two braced arguments, as in \\frac{x}{2}")
                    out.append('(').append(replaceCommands(numerator.first)).append(")/(")
                        .append(replaceCommands(denominator.first)).append(')')
                    i = denominator.second
                }
                name == "sqrt" -> {
                    var cursor = end
                    while (cursor < source.length && source[cursor].isWhitespace()) cursor++
                    var root: String? = null
                    if (cursor < source.length && source[cursor] == '[') {
                        val close = source.indexOf(']', cursor)
                        if (close < 0) throw LatexSyntaxException("\\sqrt's root has no closing ']'")
                        root = source.substring(cursor + 1, close)
                        cursor = close + 1
                    }
                    val group = readGroup(source, cursor)
                        ?: throw LatexSyntaxException("\\sqrt needs braces, as in \\sqrt{x}")
                    val inner = replaceCommands(group.first)
                    if (root == null) {
                        out.append("sqrt(").append(inner).append(')')
                    } else {
                        // The n-th root is the argument to the power 1/n.
                        out.append('(').append(inner).append(")^(1/(")
                            .append(replaceCommands(root)).append("))")
                    }
                    i = group.second
                }
                name.isEmpty() -> {
                    // An escaped character (\, \; \{ \}) or a line break: spacing is dropped.
                    if (end < source.length) {
                        val escaped = source[end]
                        if (escaped == '{' || escaped == '}') out.append(escaped)
                        i = end + 1
                    } else {
                        i = end
                    }
                }
                else -> {
                    val replacement = COMMANDS[name]
                        ?: throw LatexSyntaxException("\\$name is not supported yet")
                    out.append(replacement)
                    i = end
                }
            }
        }
        return out.toString()
    }

    /**
     * Reads the braced group at or after [start]: its text with the outer braces removed, and the
     * index just past the closing brace. Null when the next non-space character is not `{`.
     */
    private fun readGroup(source: String, start: Int): Pair<String, Int>? {
        var i = start
        while (i < source.length && source[i].isWhitespace()) i++
        if (i >= source.length || source[i] != '{') return null
        var depth = 0
        val text = StringBuilder()
        for (j in i until source.length) {
            when (val c = source[j]) {
                '{' -> {
                    depth++
                    if (depth > 1) text.append(c)
                }
                '}' -> {
                    depth--
                    if (depth == 0) return text.toString() to (j + 1)
                    text.append(c)
                }
                else -> text.append(c)
            }
        }
        return null
    }
}

/** A LaTeX construct the normalizer can't rewrite; [message] says what to change. */
class LatexSyntaxException(override val message: String) : IllegalArgumentException(message)
