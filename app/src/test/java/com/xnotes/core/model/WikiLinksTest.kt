package com.xnotes.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WikiLinksTest {

    @Test fun extractsTargetsAliasesAndHeadings() {
        val links = WikiLinks.extract(
            "See [[Álgebra Lineal]], [[Teorema de Bayes|Bayes]] and [[Cálculo#Límites]].",
        )
        assertEquals(listOf("Álgebra Lineal", "Teorema de Bayes", "Cálculo"), links)
    }

    @Test fun ignoresPlainBracketsAndCode() {
        assertTrue(WikiLinks.extract("array[0] and [[unclosed").isEmpty())
        assertTrue(WikiLinks.extract("[[ ]] and [[#only a heading]]").isEmpty())
    }

    @Test fun deduplicatesIgnoringCaseAndSpacing() {
        val links = WikiLinks.extract("[[Nota]] [[nota]] [[  NOTA  ]] [[Otra]]")
        assertEquals(listOf("Nota", "Otra"), links)
    }

    @Test fun capsTheNumberOfLinks() {
        val text = (1..300).joinToString(" ") { "[[Nota $it]]" }
        assertEquals(WikiLinks.MAX_LINKS, WikiLinks.extract(text).size)
    }

    @Test fun normalizesTitlesForMatching() {
        assertEquals("teorema de bayes", WikiLinks.normalize("  Teorema   de BAYES "))
        assertNull(WikiLinks.target("   "))
    }

    @Test fun normalizesTags() {
        assertEquals("teorema", WikiLinks.normalizeTag("#Teorema"))
        assertEquals("álgebra-lineal", WikiLinks.normalizeTag("  Álgebra Lineal "))
        assertNull(WikiLinks.normalizeTag("#"))
    }

    @Test fun findsInlineTagsAtWordStarts() {
        assertEquals(
            listOf("teorema", "ejercicio-3"),
            WikiLinks.inlineTags("Un #teorema y el #ejercicio-3, no a#b ni #."),
        )
    }
}
