package com.xnotes.graph

import com.xnotes.core.model.KnowledgeDoc
import com.xnotes.core.model.KnowledgeLibrary
import com.xnotes.core.model.WikiLinks
import com.xnotes.core.util.DocumentKind
import kotlin.math.abs

/** What a graph node stands for. */
enum class NodeKind { NOTE, CANVAS, PDF, CONCEPT }

/** Why two nodes are joined. */
enum class EdgeKind { LINK, MANUAL, TAG }

data class GraphNode(
    val id: String,
    val title: String,
    val kind: NodeKind,
    val book: String? = null,
    val tags: List<String> = emptyList(),
    /** The note's storage URI; null for a concept nobody has written yet. */
    val uri: String? = null,
    val folder: String = "",
    /** Number of edges touching this node, filled in by the builder. */
    val degree: Int = 0,
)

data class GraphEdge(val from: String, val to: String, val kind: EdgeKind)

data class GraphData(val nodes: List<GraphNode>, val edges: List<GraphEdge>) {
    val byId: Map<String, GraphNode> = nodes.associateBy { it.id }
    val isEmpty: Boolean get() = nodes.isEmpty()
    companion object { val EMPTY = GraphData(emptyList(), emptyList()) }
}

/**
 * Turns the flat knowledge index into the graph the canvas draws.
 *
 * Links resolve by note title, case- and whitespace-insensitively. A link to a title no note
 * carries becomes a concept node, so `[[Teorema de Bayes]]` is visible before the note exists,
 * exactly as an unresolved link reads in Obsidian. Duplicate titles resolve deterministically to
 * the first note by folder and key.
 *
 * Tag relationships are optional: with [includeTagLinks] on, notes sharing a tag are joined in a
 * ring (n−1 edges) instead of a complete graph, so a tag used by thirty notes does not bury the
 * canvas under four hundred lines.
 */
object KnowledgeGraphBuilder {

    private const val MAX_NODES = 500
    private const val MAX_EDGES = 5000

    fun build(library: KnowledgeLibrary, includeTagLinks: Boolean): GraphData {
        if (library.docs.isEmpty()) return GraphData.EMPTY

        val byTitle = library.docs
            .sortedWith(compareBy({ it.folder.lowercase() }, { it.title.lowercase() }, { it.key }))
            .groupBy { WikiLinks.normalize(it.title) }

        val nodes = LinkedHashMap<String, GraphNode>()
        for (doc in library.docs.take(MAX_NODES)) {
            nodes[docId(doc)] = GraphNode(
                id = docId(doc),
                title = doc.title,
                kind = doc.kind.nodeKind(),
                book = doc.book,
                tags = doc.tags,
                uri = doc.uri,
                folder = doc.folder,
            )
        }

        // One edge per pair: a manual link outranks a detected one, and both outrank a tag edge.
        val edges = LinkedHashMap<Pair<String, String>, GraphEdge>()

        fun addEdge(a: String, b: String, kind: EdgeKind) {
            if (a == b || edges.size >= MAX_EDGES) return
            val pair = if (a < b) a to b else b to a
            val old = edges[pair]
            if (old == null || rank(kind) < rank(old.kind)) edges[pair] = GraphEdge(pair.first, pair.second, kind)
        }

        fun resolve(title: String): GraphNode? {
            val found = byTitle[WikiLinks.normalize(title)]?.firstOrNull() ?: return null
            return nodes[docId(found)]
        }

        fun concept(title: String): GraphNode {
            val id = "concept:" + WikiLinks.normalize(title)
            return nodes.getOrPut(id) {
                GraphNode(id = id, title = title, kind = NodeKind.CONCEPT)
            }
        }

        for (doc in library.docs.take(MAX_NODES)) {
            val from = docId(doc)
            if (nodes[from] == null) continue
            for (title in doc.autoLinks) {
                val target = resolve(title)
                addEdge(from, target?.id ?: concept(title).id, EdgeKind.LINK)
            }
            for (title in doc.manualLinks) {
                val target = resolve(title)
                addEdge(from, target?.id ?: concept(title).id, EdgeKind.MANUAL)
            }
        }

        if (includeTagLinks) {
            val byTag = HashMap<String, MutableList<String>>()
            for (doc in library.docs.take(MAX_NODES)) {
                for (tag in doc.tags) byTag.getOrPut(tag) { ArrayList() }.add(docId(doc))
            }
            for ((_, ids) in byTag) {
                val unique = ids.distinct()
                if (unique.size < 2) continue
                // A ring keeps the constellation readable; with two notes it is the single edge.
                for (i in unique.indices) {
                    addEdge(unique[i], unique[(i + 1) % unique.size], EdgeKind.TAG)
                }
            }
        }

        val degrees = HashMap<String, Int>()
        for (edge in edges.values) {
            degrees[edge.from] = (degrees[edge.from] ?: 0) + 1
            degrees[edge.to] = (degrees[edge.to] ?: 0) + 1
        }
        val withDegrees = nodes.values.map { it.copy(degree = degrees[it.id] ?: 0) }
        return GraphData(withDegrees, edges.values.toList())
    }

    private fun docId(doc: KnowledgeDoc) = "doc:${doc.key}"

    private fun rank(kind: EdgeKind) = when (kind) {
        EdgeKind.MANUAL -> 0
        EdgeKind.LINK -> 1
        EdgeKind.TAG -> 2
    }

    private fun DocumentKind.nodeKind() = when (this) {
        DocumentKind.NOTE -> NodeKind.NOTE
        DocumentKind.CANVAS -> NodeKind.CANVAS
        DocumentKind.PDF -> NodeKind.PDF
    }

    /** A stable colour hue for a chapter name, in degrees. */
    fun bookHue(book: String?): Float {
        if (book.isNullOrBlank()) return -1f
        var h = 0
        for (c in book) h = h * 31 + c.code
        return (abs(h) % 360).toFloat()
    }
}
