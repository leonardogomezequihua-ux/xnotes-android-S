package com.xnotes.core.graph

import kotlin.math.E
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * A parsed math expression: `y = f(x)` today, `z = f(x, y)` for the 3D view, and a constant
 * function for either. Parsing is a recursive-descent pass over a tokenized string, so what the
 * user typed is read exactly once and evaluated per sample afterwards.
 *
 * The grammar, loosest binding first:
 *
 * ```
 * expression := term (('+' | '-') term)*
 * term       := unary (('*' | '/') unary | unary)*     // the bare unary is implicit multiplication
 * unary      := ('-' | '+') unary | power
 * power      := primary ('^' unary)?                   // right associative, binds tighter than '-'
 * primary    := number | name | '(' expression ')'
 * ```
 *
 * Implicit multiplication covers `2x`, `(x+1)(x-1)`, `2pi` and `3sin(x)`. Names are read as a
 * product of letters when they are not a function or a whole constant, so `xy` is `x*y` and
 * `2pix` is `2*pi*x`. Trigonometry is in radians; [log] is base ten and [ln] natural.
 */
class MathExpression internal constructor(
    private val root: Expr,
    /** The free variables the expression actually uses, in the order they first appear. */
    val variables: Set<String>,
) {

    /**
     * Evaluates the expression at one point. Out-of-domain inputs follow IEEE doubles:
     * `sqrt(-1)`, `ln(-1)` and `0/0` are NaN, `1/0` is infinite, and the sampler breaks the curve
     * on either rather than throwing.
     */
    fun evaluate(x: Double, y: Double = 0.0): Double = root.eval(x, y)

    companion object {
        /** Longer input than this is refused rather than parsed; equations are never this long. */
        const val MAX_SOURCE_LENGTH = 2_000

        /**
         * Parses [source] in the syntax [LatexMath] normalizes to.
         *
         * @throws MathSyntaxException when the text is not a complete, well-formed expression.
         */
        fun parse(source: String): MathExpression {
            if (source.length > MAX_SOURCE_LENGTH) {
                throw MathSyntaxException("The equation is too long", MAX_SOURCE_LENGTH)
            }
            return Parser(tokenize(source)).parse()
        }
    }
}

/** A syntax error in an equation, carrying the character offset it was found at. */
class MathSyntaxException(detail: String, val position: Int) :
    IllegalArgumentException("$detail (at character ${position + 1})")

/** The functions a name may call, all taking one argument. */
private val FUNCTION_NAMES = setOf("sin", "cos", "tan", "sqrt", "abs", "ln", "log")

/** The most parentheses one expression may nest before the parser gives up. */
private const val MAX_DEPTH = 64

/** One node of a parsed expression. Immutable; [eval] is the whole of its behaviour. */
internal sealed interface Expr {

    fun eval(x: Double, y: Double): Double

    class Num(private val value: Double) : Expr {
        override fun eval(x: Double, y: Double): Double = value
    }

    /** A free variable: index 0 is x, index 1 is y. */
    class Variable(private val index: Int) : Expr {
        override fun eval(x: Double, y: Double): Double = if (index == 0) x else y
    }

    class Negate(private val operand: Expr) : Expr {
        override fun eval(x: Double, y: Double): Double = -operand.eval(x, y)
    }

    class Binary(private val op: Char, private val left: Expr, private val right: Expr) : Expr {
        override fun eval(x: Double, y: Double): Double {
            val a = left.eval(x, y)
            val b = right.eval(x, y)
            return when (op) {
                '+' -> a + b
                '-' -> a - b
                '*' -> a * b
                '/' -> a / b
                else -> a.pow(b)
            }
        }
    }

    class Call(private val name: String, private val argument: Expr) : Expr {
        override fun eval(x: Double, y: Double): Double {
            val value = argument.eval(x, y)
            return when (name) {
                "sin" -> sin(value)
                "cos" -> cos(value)
                "tan" -> tan(value)
                "sqrt" -> sqrt(value)
                "abs" -> abs(value)
                "ln" -> ln(value)
                "log" -> log10(value)
                else -> Double.NaN
            }
        }
    }
}

private enum class Kind { NUMBER, NAME, PLUS, MINUS, STAR, SLASH, CARET, LEFT, RIGHT, END }

private class Token(val kind: Kind, val text: String, val value: Double, val position: Int)

/** Splits [source] into numbers, names and single-character operators, ending with [Kind.END]. */
private fun tokenize(source: String): List<Token> {
    val tokens = ArrayList<Token>()
    var i = 0
    while (i < source.length) {
        val c = source[i]
        when {
            c.isWhitespace() -> i++
            c.isDigit() || c == '.' -> {
                val start = i
                while (i < source.length && (source[i].isDigit() || source[i] == '.')) i++
                val text = source.substring(start, i)
                val value = text.toDoubleOrNull() ?: throw MathSyntaxException("'$text' is not a number", start)
                tokens += Token(Kind.NUMBER, text, value, start)
            }
            c.isLetter() -> {
                val start = i
                while (i < source.length && source[i].isLetter()) i++
                tokens += Token(Kind.NAME, source.substring(start, i), 0.0, start)
            }
            else -> {
                val kind = when (c) {
                    '+' -> Kind.PLUS
                    '-', '−' -> Kind.MINUS
                    '*', '×', '·' -> Kind.STAR
                    '/', '÷' -> Kind.SLASH
                    '^' -> Kind.CARET
                    '(' -> Kind.LEFT
                    ')' -> Kind.RIGHT
                    else -> throw MathSyntaxException("'$c' is not supported", i)
                }
                tokens += Token(kind, c.toString(), 0.0, i)
                i++
            }
        }
    }
    tokens += Token(Kind.END, "end of expression", 0.0, source.length)
    return tokens
}

/** One parse of one token list; discarded once the [MathExpression] is built. */
private class Parser(private val tokens: List<Token>) {

    private var index = 0
    private var depth = 0
    private val variables = LinkedHashSet<String>()

    private val peek: Token get() = tokens[index]

    fun parse(): MathExpression {
        val root = expression()
        if (peek.kind != Kind.END) throw MathSyntaxException("Unexpected '${peek.text}'", peek.position)
        return MathExpression(root, variables.toSet())
    }

    private fun advance(): Token = tokens[index++]

    private fun expression(): Expr {
        var left = term()
        while (true) {
            left = when (peek.kind) {
                Kind.PLUS -> {
                    advance()
                    Expr.Binary('+', left, term())
                }
                Kind.MINUS -> {
                    advance()
                    Expr.Binary('-', left, term())
                }
                else -> return left
            }
        }
    }

    private fun term(): Expr {
        var left = unary()
        while (true) {
            val token = peek
            left = when {
                token.kind == Kind.STAR -> {
                    advance()
                    Expr.Binary('*', left, unary())
                }
                token.kind == Kind.SLASH -> {
                    advance()
                    Expr.Binary('/', left, unary())
                }
                // A factor written straight after another is multiplied: 2x, (x+1)(x-1), 3sin(x).
                token.kind == Kind.NUMBER || token.kind == Kind.NAME || token.kind == Kind.LEFT ->
                    Expr.Binary('*', left, unary())
                else -> return left
            }
        }
    }

    private fun unary(): Expr = when (peek.kind) {
        Kind.MINUS -> {
            advance()
            Expr.Negate(unary())
        }
        Kind.PLUS -> {
            advance()
            unary()
        }
        else -> power()
    }

    private fun power(): Expr {
        val base = primary()
        if (peek.kind == Kind.CARET) {
            advance()
            // The exponent goes through unary(), so 2^-1 parses and 2^3^2 groups to the right.
            return Expr.Binary('^', base, unary())
        }
        return base
    }

    private fun primary(): Expr {
        val token = advance()
        return when (token.kind) {
            Kind.NUMBER -> Expr.Num(token.value)
            Kind.NAME -> name(token)
            Kind.LEFT -> {
                if (depth >= MAX_DEPTH) {
                    throw MathSyntaxException("Parentheses are nested too deeply", token.position)
                }
                depth++
                val inner = expression()
                expectRight()
                depth--
                inner
            }
            Kind.RIGHT -> throw MathSyntaxException("Unexpected ')'", token.position)
            Kind.END -> throw MathSyntaxException("The equation ends too early", token.position)
            else -> throw MathSyntaxException("'${token.text}' can't start a value here", token.position)
        }
    }

    private fun expectRight() {
        if (peek.kind != Kind.RIGHT) throw MathSyntaxException("Missing a closing ')'", peek.position)
        advance()
    }

    private fun name(token: Token): Expr {
        val raw = token.text
        val name = raw.lowercase()
        if (name in FUNCTION_NAMES) {
            if (peek.kind != Kind.LEFT) {
                throw MathSyntaxException("'$name' needs parentheses, as in $name(x)", token.position)
            }
            advance()
            val argument = expression()
            expectRight()
            return Expr.Call(name, argument)
        }
        val product = nameProduct(raw)
            ?: throw MathSyntaxException("Unknown variable or function '$raw'", token.position)
        // x(x+1) and pi(x) are products rather than calls.
        if (peek.kind == Kind.LEFT) {
            advance()
            val inner = expression()
            expectRight()
            return Expr.Binary('*', product, inner)
        }
        return product
    }

    /**
     * Reads [raw] as a product of the pieces an equation may name without spaces: the constants
     * pi and e, and the variables x and y. Null means some other name, which the caller refuses.
     */
    private fun nameProduct(raw: String): Expr? {
        val text = raw.lowercase()
        var result: Expr? = null
        var i = 0
        while (i < text.length) {
            val piece: Expr = when {
                text.startsWith("pi", i) -> {
                    i += 2
                    Expr.Num(PI)
                }
                text.startsWith("π", i) -> {
                    i += 1
                    Expr.Num(PI)
                }
                text[i] == 'x' -> {
                    i += 1
                    variables += "x"
                    Expr.Variable(0)
                }
                text[i] == 'y' -> {
                    i += 1
                    variables += "y"
                    Expr.Variable(1)
                }
                text[i] == 'e' -> {
                    i += 1
                    Expr.Num(E)
                }
                else -> return null
            }
            result = if (result == null) piece else Expr.Binary('*', result, piece)
        }
        return result
    }
}
