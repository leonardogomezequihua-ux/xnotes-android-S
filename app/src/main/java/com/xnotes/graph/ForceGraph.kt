package com.xnotes.graph

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A small force-directed layout: linked notes pull together, every pair pushes apart, and a weak
 * pull to the origin keeps the cloud on screen. Positions are in world units, not pixels; the
 * screen transform belongs to the canvas. The simulation cools down ([alpha]) until it is still,
 * and any drag, filter change or new note [reheat]s it.
 */
class ForceGraph(
    nodes: List<GraphNode>,
    edges: List<GraphEdge>,
) {

    class Body(val node: GraphNode) {
        var x: Float = 0f
        var y: Float = 0f
        var vx: Float = 0f
        var vy: Float = 0f
        var pinned: Boolean = false
        val radius: Float = 15f + min(9f, node.degree * 1.6f)
    }

    /** A drawn relationship, kept so the canvas knows which pair each spring joins. */
    class Link(val a: Body, val b: Body, val kind: EdgeKind)

    private val bodies: MutableList<Body> = ArrayList(nodes.size)
    private val index: HashMap<String, Body> = HashMap(nodes.size)
    private val springs: List<Spring>
    val links: List<Link>
    /** 1 while hot, 0 once still; the canvas runs frames only while this is above [SETTLED]. */
    var alpha: Float = 1f
        private set
    val isSettled: Boolean get() = alpha < SETTLED
    val nodes: List<Body> get() = bodies

    private class Spring(val a: Body, val b: Body, val rest: Float)

    init {
        // A golden-angle spiral seeds a stable, evenly spread start with no randomness.
        nodes.forEachIndexed { i, node ->
            val body = Body(node)
            val angle = i * 2.3999632f
            val r = 30f + sqrt(i + 0.5f) * 78f
            body.x = kotlin.math.cos(angle) * r
            body.y = kotlin.math.sin(angle) * r
            bodies.add(body)
            index[node.id] = body
        }
        links = edges.mapNotNull { e ->
            val a = index[e.from] ?: return@mapNotNull null
            val b = index[e.to] ?: return@mapNotNull null
            if (a === b) null else Link(a, b, e.kind)
        }
        springs = links.map { Spring(it.a, it.b, restOf(it.kind)) }
    }

    fun body(id: String): Body? = index[id]

    /** Runs one tick; [alpha] cools unless [keepingHot] (a finger is holding a node). */
    fun step(keepingHot: Boolean = false) {
        if (bodies.isEmpty()) {
            alpha = 0f
            return
        }
        val a = alpha

        // Pairwise repulsion, with a positional nudge that also separates overlapping nodes.
        for (i in bodies.indices) {
            val bi = bodies[i]
            for (j in i + 1 until bodies.size) {
                val bj = bodies[j]
                var dx = bj.x - bi.x
                var dy = bj.y - bi.y
                var d2 = dx * dx + dy * dy
                if (d2 < 1e-4f) {
                    // Exactly coincident bodies get a deterministic direction from their order.
                    dx = 0.01f * (j - i)
                    dy = 0.01f
                    d2 = dx * dx + dy * dy
                }
                val d = sqrt(d2)
                val minD = bi.radius + bj.radius + 8f
                if (d < minD) {
                    val push = (minD - d) * 0.5f
                    val nx = dx / d
                    val ny = dy / d
                    if (!bi.pinned) { bi.x -= nx * push; bi.y -= ny * push }
                    if (!bj.pinned) { bj.x += nx * push; bj.y += ny * push }
                }
                // F = k / d², clamped so close pairs do not fling apart.
                val f = REPULSION * a / max(d2, 900f)
                val fx = dx / d * f
                val fy = dy / d * f
                bi.vx -= fx
                bi.vy -= fy
                bj.vx += fx
                bj.vy += fy
            }
        }

        for (s in springs) {
            val dx = s.b.x - s.a.x
            val dy = s.b.y - s.a.y
            val d = max(sqrt(dx * dx + dy * dy), 0.01f)
            val f = (d - s.rest) * SPRING * a
            val fx = dx / d * f
            val fy = dy / d * f
            s.a.vx += fx
            s.a.vy += fy
            s.b.vx -= fx
            s.b.vy -= fy
        }

        for (b in bodies) {
            if (b.pinned) continue
            b.vx -= b.x * CENTER * a
            b.vy -= b.y * CENTER * a
            b.vx *= DAMPING
            b.vy *= DAMPING
            val speed = sqrt(b.vx * b.vx + b.vy * b.vy)
            if (speed > MAX_SPEED) {
                b.vx = b.vx / speed * MAX_SPEED
                b.vy = b.vy / speed * MAX_SPEED
            }
            b.x = (b.x + b.vx).coerceIn(-LIMIT, LIMIT)
            b.y = (b.y + b.vy).coerceIn(-LIMIT, LIMIT)
        }

        alpha = if (keepingHot) max(alpha, 0.45f) else max(alpha * COOLING, 0f)
    }

    fun reheat(to: Float = 0.9f) {
        alpha = max(alpha, to.coerceIn(0f, 1f))
    }

    /** Holds [id] at a world position; the finger owns it until [release]. */
    fun pin(id: String, x: Float, y: Float) {
        val b = body(id) ?: return
        b.pinned = true
        b.x = x.coerceIn(-LIMIT, LIMIT)
        b.y = y.coerceIn(-LIMIT, LIMIT)
        b.vx = 0f
        b.vy = 0f
        reheat(0.6f)
    }

    fun release(id: String) {
        body(id)?.pinned = false
        reheat()
    }

    /** World bounds of every body, with its radius, for a fit-to-screen transform. */
    fun bounds(): FloatArray {
        if (bodies.isEmpty()) return floatArrayOf(-1f, -1f, 1f, 1f)
        var left = Float.MAX_VALUE
        var top = Float.MAX_VALUE
        var right = -Float.MAX_VALUE
        var bottom = -Float.MAX_VALUE
        for (b in bodies) {
            left = min(left, b.x - b.radius)
            top = min(top, b.y - b.radius)
            right = max(right, b.x + b.radius)
            bottom = max(bottom, b.y + b.radius)
        }
        return floatArrayOf(left, top, right, bottom)
    }

    companion object {
        private const val SETTLED = 0.02f
        private const val REPULSION = 16000f
        private const val SPRING = 0.012f
        private const val CENTER = 0.0025f
        private const val DAMPING = 0.86f
        private const val MAX_SPEED = 26f
        private const val COOLING = 0.984f
        private const val LIMIT = 6000f

        private fun restOf(kind: EdgeKind): Float = when (kind) {
            EdgeKind.LINK -> 120f
            EdgeKind.MANUAL -> 130f
            EdgeKind.TAG -> 185f
        }

        /** Distance between two bodies, for tests and hit-testing. */
        fun distance(a: Body, b: Body): Float = sqrt(abs(a.x - b.x) * abs(a.x - b.x) + abs(a.y - b.y) * abs(a.y - b.y))
    }
}
