package com.xnotes.graph

import com.xnotes.core.model.KnowledgeDoc
import com.xnotes.core.model.KnowledgeLibrary
import com.xnotes.core.util.DocumentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnowledgeGraphBuilderTest {

    private fun doc(
        key: String,
        title: String,
        auto: List<String> = emptyList(),
        manual: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        book: String? = null,
    ) = KnowledgeDoc(
        key = key,
        uri = "content://test/$key",
        title = title,
        kind = DocumentKind.NOTE,
        book = book,
        tags = tags,
        autoLinks = auto,
        manualLinks = manual,
    )

    @Test fun resolvesWikiLinksAndCreatesConcepts() {
        val library = KnowledgeLibrary(
            docs = listOf(
                doc("a", "Álgebra", auto = listOf("Cálculo", "Teorema de Bayes")),
                doc("b", "Cálculo"),
            ),
            books = emptyList(),
            tags = emptyList(),
        )
        val graph = KnowledgeGraphBuilder.build(library, includeTagLinks = false)
        assertEquals(3, graph.nodes.size)
        assertTrue(graph.nodes.any { it.kind == NodeKind.CONCEPT && it.title == "Teorema de Bayes" })
        val a = graph.nodes.first { it.title == "Álgebra" }
        val b = graph.nodes.first { it.title == "Cálculo" }
        assertTrue(graph.edges.any { it.from == a.id && it.to == b.id && it.kind == EdgeKind.LINK })
        assertTrue(graph.edges.any { it.kind == EdgeKind.LINK && (graph.byId[it.to]?.kind == NodeKind.CONCEPT || graph.byId[it.from]?.kind == NodeKind.CONCEPT) })
        assertEquals(2, graph.byId.getValue(a.id).degree)
    }

    @Test fun manualLinksOutrankDetectedOnes() {
        val library = KnowledgeLibrary(
            docs = listOf(doc("a", "A", auto = listOf("B"), manual = listOf("B")), doc("b", "B")),
            books = emptyList(),
            tags = emptyList(),
        )
        val graph = KnowledgeGraphBuilder.build(library, includeTagLinks = false)
        assertEquals(1, graph.edges.size)
        assertEquals(EdgeKind.MANUAL, graph.edges.single().kind)
    }

    @Test fun tagLinksJoinNotesInARingOnlyWhenAsked() {
        val library = KnowledgeLibrary(
            docs = listOf(
                doc("a", "A", tags = listOf("tema")),
                doc("b", "B", tags = listOf("tema")),
                doc("c", "C", tags = listOf("tema")),
            ),
            books = emptyList(),
            tags = listOf("tema"),
        )
        val off = KnowledgeGraphBuilder.build(library, includeTagLinks = false)
        assertEquals(0, off.edges.size)
        val on = KnowledgeGraphBuilder.build(library, includeTagLinks = true)
        assertEquals(3, on.edges.size)
        assertTrue(on.edges.all { it.kind == EdgeKind.TAG })
        assertNotNull(on.byId["doc:c"])
    }

    @Test fun aChapterGetsAStableHue() {
        assertEquals(KnowledgeGraphBuilder.bookHue("Cálculo"), KnowledgeGraphBuilder.bookHue("Cálculo"), 0f)
        assertTrue(KnowledgeGraphBuilder.bookHue("Cálculo") >= 0f)
        assertEquals(-1f, KnowledgeGraphBuilder.bookHue(null), 0f)
    }
}
