package com.xnotes.core.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The local half of Ask notes: which passages a question selects, and how they are cited. */
class NotesQaTest {

    private fun doc(uri: String, title: String, page: Int, text: String) =
        NotesQa.Document(uri, title, page, text)

    @Test fun accentsDoNotStopAMatch() {
        val passages = NotesQa.passages(
            listOf(
                doc("a", "Biology", 4, "La fotosíntesis convierte la luz en energía química."),
                doc("b", "Algebra", 2, "Una matriz inversa se calcula con la adjunta."),
            ),
        )
        val hits = NotesQa.retrieve("¿Qué es la fotosintesis?", passages)

        assertEquals(1, hits.size)
        assertEquals(1, hits[0].number)
        assertEquals(4, hits[0].source.page)
        assertEquals("Biology", hits[0].source.title)
        assertTrue(hits[0].text.contains("fotosíntesis"))
    }

    @Test fun aQuestionWithNoMatchingTermReturnsNothing() {
        val passages = NotesQa.passages(listOf(doc("a", "Biology", 4, "La célula vegetal.")))

        assertTrue(NotesQa.retrieve("¿Cuánto mide el Everest?", passages).isEmpty())
        assertTrue(NotesQa.retrieve("de la", passages).isEmpty())
    }

    @Test fun onePageCannotFillEveryCitation() {
        val paragraphs = (1..5).joinToString("\n\n") { "Párrafo $it sobre la matriz identidad." }
        val passages = NotesQa.passages(listOf(doc("a", "Algebra", 7, paragraphs)))

        val hits = NotesQa.retrieve("matriz", passages)

        assertEquals("at most three passages from one page", 3, hits.size)
        assertEquals(listOf(1, 2, 3), hits.map { it.number })
    }

    @Test fun thePromptNumbersEveryExcerptWithItsPage() {
        val passages = NotesQa.passages(listOf(doc("a", "Biology", 4, "La fotosíntesis ocurre en el cloroplasto.")))
        val hits = NotesQa.retrieve("fotosíntesis", passages)

        val prompt = NotesQa.prompt("¿Dónde ocurre?", hits)

        assertTrue(prompt.contains("[1] Biology, page 4"))
        assertTrue(prompt.endsWith("Question: ¿Dónde ocurre?"))
        assertTrue(NotesQa.SYSTEM_PROMPT.contains("square brackets"))
    }
}
