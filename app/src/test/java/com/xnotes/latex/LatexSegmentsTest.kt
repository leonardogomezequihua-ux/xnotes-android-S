package com.xnotes.latex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatexSegmentsTest {

    @Test fun inlineAndDisplayDelimitersBecomeFormulas() {
        val segments = parseLatexSegments("Let \\(x^2\\) then\n\\[y = 1\\]")
        assertEquals(4, segments.size)
        assertEquals("Let ", segments[0].text)
        assertEquals("x^2", segments[1].latex)
        assertTrue(!segments[1].display)
        assertEquals(" then\n", segments[2].text)
        assertEquals("y = 1", segments[3].latex)
        assertTrue(segments[3].display)
    }

    @Test fun dollarDisplayDelimitersBecomeFormulas() {
        val segments = parseLatexSegments("Answer: $$\\frac{1}{2}$$")
        assertEquals(2, segments.size)
        assertEquals("Answer: ", segments[0].text)
        assertEquals("\\frac{1}{2}", segments[1].latex)
        assertTrue(segments[1].display)
    }

    @Test fun anUnclosedDelimiterStaysText() {
        val segments = parseLatexSegments("half \\(x + 1")
        assertEquals(1, segments.size)
        assertNull(segments[0].latex)
        assertEquals("half \\(x + 1", segments[0].text)
    }

    @Test fun aReplyIsReducedToPureLatex() {
        assertEquals("x^2", cleanLatexReply("```latex\nx^2\n```"))
        assertEquals("x^2", cleanLatexReply("\\[x^2\\]"))
        assertEquals("x^2", cleanLatexReply("\\(x^2\\)"))
        assertEquals("x^2", cleanLatexReply("\$\$x^2\$\$"))
    }

    @Test fun aConversationalReplyYieldsItsFormula() {
        assertEquals("x^2 + 1", cleanLatexReply("Here is the LaTeX: \\[ x^2 + 1 \\]"))
        assertEquals("\\int_0^1 x dx", cleanLatexReply("\$\$\\int_0^1 x dx\$\$"))
        assertEquals("a+b", cleanLatexReply("So the sum is \\(a+b\\), as you can see."))
        assertEquals("x^2", cleanLatexReply("Here you go:\n```latex\nx^2\n```\nHope that helps!"))
    }

    @Test fun aReplyWithoutAFormulaIsNull() {
        assertNull(cleanLatexReply("La respuesta es 42"))
        assertNull(cleanLatexReply(""))
    }

    @Test fun bareLatexFromAnObedientModelSurvives() {
        assertEquals("x^2 + 1", cleanLatexReply("x^2 + 1"))
        assertEquals("\\frac{1}{2}", cleanLatexReply("\\frac{1}{2}"))
    }

    @Test fun proseAroundAFormulaIsKept() {
        val segments = parseLatexSegments("First simplify, then \\(a+b\\).")
        assertEquals(3, segments.size)
        assertEquals("First simplify, then ", segments[0].text)
        assertEquals("a+b", segments[1].latex)
        assertEquals(".", segments[2].text)
    }
}
