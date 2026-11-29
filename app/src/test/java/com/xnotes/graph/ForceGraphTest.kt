package com.xnotes.graph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForceGraphTest {

    private fun node(id: String, degree: Int = 1) =
        GraphNode(id = id, title = id, kind = NodeKind.NOTE, degree = degree)

    @Test fun settlesAndKeepsEveryPositionFinite() {
        val graph = ForceGraph(
            listOf(node("a", 1), node("b", 2), node("c", 2), node("d", 1)),
            listOf(
                GraphEdge("a", "b", EdgeKind.LINK),
                GraphEdge("b", "c", EdgeKind.LINK),
                GraphEdge("c", "d", EdgeKind.LINK),
            ),
        )
        repeat(900) { graph.step() }
        assertTrue(graph.isSettled)
        for (body in graph.nodes) {
            assertTrue(body.x.isFinite())
            assertTrue(body.y.isFinite())
            assertTrue(kotlin.math.abs(body.x) <= 6000f)
        }
    }

    @Test fun overlappingBodiesSeparate() {
        val graph = ForceGraph(listOf(node("a"), node("b")), emptyList())
        // Both start on the spiral; force them onto the same point first.
        graph.pin("a", 0f, 0f)
        graph.pin("b", 0f, 0f)
        graph.release("a")
        graph.release("b")
        repeat(200) { graph.step() }
        val a = graph.body("a")!!
        val b = graph.body("b")!!
        assertTrue(ForceGraph.distance(a, b) > a.radius + b.radius)
    }

    @Test fun aPinnedNodeStaysWhereTheFingerPutIt() {
        val graph = ForceGraph(listOf(node("a")), emptyList())
        graph.pin("a", 120f, -80f)
        repeat(100) { graph.step(keepingHot = true) }
        assertEquals(120f, graph.body("a")!!.x, 0.001f)
        assertEquals(-80f, graph.body("a")!!.y, 0.001f)
        assertFalse(graph.isSettled)
    }

    @Test fun aChainPullsLinkedNotesTogether() {
        val graph = ForceGraph(
            listOf(node("a"), node("b"), node("c")),
            listOf(GraphEdge("a", "b", EdgeKind.LINK), GraphEdge("b", "c", EdgeKind.LINK)),
        )
        repeat(500) { graph.step() }
        val a = graph.body("a")!!
        val b = graph.body("b")!!
        val c = graph.body("c")!!
        assertTrue(ForceGraph.distance(a, b) < ForceGraph.distance(a, c))
    }
}
