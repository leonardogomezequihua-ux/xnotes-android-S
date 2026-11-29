package com.xnotes.graph

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.core.model.KnowledgeLibrary
import com.xnotes.ui.EmptyKnowledge
import com.xnotes.ui.Editor
import com.xnotes.ui.KnowledgeChip
import com.xnotes.ui.KnowledgeTopBar
import com.xnotes.ui.knowledgeColor
import com.xnotes.ui.loadKnowledgeLibrary
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import com.xnotes.ui.icons.XnotesIcons
import kotlin.math.max
import kotlin.math.min

private const val MIN_SCALE = 0.15f
private const val MAX_SCALE = 3.2f
private const val LABEL_SCALE = 0.62f

/**
 * The Obsidian-style knowledge graph: a force-directed canvas whose nodes are notes and concepts.
 *
 * Everything is drawn in one [Canvas]. Pan, pinch-zoom and individual node drags are handled by a
 * single pointer session so a drag that starts on a node never pans the view, and a tap only
 * opens a note when the finger did not travel. The simulation runs on the frame clock and stops
 * once it is still, so an idle graph costs nothing.
 */
@Composable
fun KnowledgeGraphScreen(
    editor: Editor,
    onOpenFile: (String) -> Unit,
    onBackToHome: () -> Unit,
    sidebarOpen: Boolean,
    onShowSidebar: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    var refresh by remember { mutableIntStateOf(0) }
    val library by produceState<KnowledgeLibrary?>(null, editor.browseRoot, refresh) {
        value = if (editor.browseRoot == null) KnowledgeLibrary.EMPTY
        else loadKnowledgeLibrary(context, editor, rescan = refresh > 0)
    }
    var query by remember { mutableStateOf("") }
    var bookFilter by remember { mutableStateOf<String?>(null) }
    var tagFilters by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showTagLinks by remember { mutableStateOf(true) }
    var bookMenu by remember { mutableStateOf(false) }

    val graph = remember(library) {
        val lib = library
        if (lib == null || lib.docs.isEmpty()) null
        else {
            // Tag edges are always laid out; the toggle only hides them, so positions stay put.
            val data = KnowledgeGraphBuilder.build(lib, includeTagLinks = true)
            ForceGraph(data.nodes, data.edges)
        }
    }
    var sizePx by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var tick by remember { mutableIntStateOf(0) }
    var dragging by remember { mutableStateOf<String?>(null) }
    var fittedFor by remember { mutableStateOf<ForceGraph?>(null) }

    val nodes = graph?.nodes.orEmpty()
    val matches = remember(query, graph) {
        val q = query.trim()
        if (q.isEmpty() || graph == null) emptySet()
        else graph.nodes.filter { it.node.title.contains(q, ignoreCase = true) }.map { it.node.id }.toSet()
    }

    fun bookOk(node: GraphNode): Boolean = when {
        bookFilter == null -> true
        bookFilter!!.isEmpty() -> node.book.isNullOrBlank()
        else -> node.book == bookFilter
    }

    fun tagOk(node: GraphNode): Boolean =
        tagFilters.isEmpty() || node.tags.any { it in tagFilters }

    fun visible(node: GraphNode): Boolean = bookOk(node) && tagOk(node)

    fun fit() {
        val g = graph ?: return
        if (g.nodes.isEmpty() || sizePx == IntSize.Zero) return
        val b = g.bounds()
        val pad = 90f
        val w = b[2] - b[0] + pad * 2
        val h = b[3] - b[1] + pad * 2
        val next = min(sizePx.width / max(w, 1f), sizePx.height / max(h, 1f)).coerceIn(MIN_SCALE, MAX_SCALE)
        scale = next
        pan = Offset(-(b[0] + b[2]) / 2f * next, -(b[1] + b[3]) / 2f * next)
    }

    fun centerOn(id: String) {
        val body = graph?.body(id) ?: return
        pan = Offset(-body.x * scale, -body.y * scale)
        graph?.reheat(0.5f)
    }

    LaunchedEffect(graph, sizePx) {
        if (graph != null && fittedFor !== graph && sizePx != IntSize.Zero && graph.nodes.isNotEmpty()) {
            fit()
            fittedFor = graph
        }
    }

    LaunchedEffect(graph) {
        val g = graph ?: return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            if (!g.isSettled) {
                g.step(keepingHot = dragging != null)
                tick++
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        KnowledgeTopBar(
            title = stringResource(R.string.knowledge_graph),
            subtitle = library?.let {
                stringResource(R.string.graph_stats, it.docs.size, graph?.links?.size ?: 0)
            },
            onBack = onBackToHome,
            sidebarOpen = sidebarOpen,
            onShowSidebar = onShowSidebar,
        ) {
            if (library != null) {
                IconButton(onClick = { refresh++ }) {
                    Icon(XnotesIcons.refresh, stringResource(R.string.rescan_library), tint = palette.accent.toComposeColor(), modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { fit() }) {
                    Icon(XnotesIcons.fit, stringResource(R.string.fit_to_screen), tint = palette.accent.toComposeColor(), modifier = Modifier.size(20.dp))
                }
            }
        }

        // Search and the filters that decide which parts of the map are lit.
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(R.string.search_graph), fontSize = 13.sp) },
                leadingIcon = { Icon(XnotesIcons.search, null, modifier = Modifier.size(18.dp)) },
                trailingIcon = if (query.isEmpty()) null else { { IconButton(onClick = { query = "" }) { Icon(XnotesIcons.close, stringResource(R.string.clear), modifier = Modifier.size(18.dp)) } } },
                textStyle = TextStyle(fontSize = 13.sp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = {
                focus.clearFocus()
                nodes.firstOrNull { it.node.id in matches }?.let { centerOn(it.node.id) }
            }, enabled = matches.isNotEmpty()) {
                Icon(XnotesIcons.next, stringResource(R.string.go_to_match), tint = palette.accent.toComposeColor(), modifier = Modifier.size(20.dp))
            }
        }

        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                KnowledgeChip(
                    bookFilter?.let { if (it.isEmpty()) stringResource(R.string.unfiled) else it } ?: stringResource(R.string.all_books),
                    selected = bookFilter != null,
                    onClick = { bookMenu = true },
                )
                DropdownMenu(expanded = bookMenu, onDismissRequest = { bookMenu = false }) {
                    com.xnotes.ui.ChoiceMenuItem(bookFilter == null, onClick = { bookMenu = false; bookFilter = null }) { fg ->
                        Text(stringResource(R.string.all_books), color = fg)
                    }
                    for (book in library?.books.orEmpty()) {
                        com.xnotes.ui.ChoiceMenuItem(bookFilter == book, onClick = { bookMenu = false; bookFilter = book }) { fg ->
                            Text(book, color = fg)
                        }
                    }
                    com.xnotes.ui.ChoiceMenuItem(bookFilter == "", onClick = { bookMenu = false; bookFilter = "" }) { fg ->
                        Text(stringResource(R.string.unfiled), color = fg)
                    }
                }
            }
            KnowledgeChip(
                stringResource(R.string.tag_links),
                selected = showTagLinks,
                onClick = { showTagLinks = !showTagLinks },
            )
            for (tag in library?.tags.orEmpty().take(14)) {
                KnowledgeChip(
                    "#$tag",
                    selected = tag in tagFilters,
                    onClick = { tagFilters = if (tag in tagFilters) tagFilters - tag else tagFilters + tag },
                )
            }
            if (tagFilters.isNotEmpty()) {
                KnowledgeChip(stringResource(R.string.clear), onClick = { tagFilters = emptySet() })
            }
        }

        Box(Modifier.fillMaxSize().background(palette.bg.toComposeColor()).onSizeChanged { sizePx = it }) {
            when {
                library == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.height(12.dp))
                        Text(stringResource(R.string.indexing_notes), color = palette.textDim.toComposeColor(), fontSize = 13.sp)
                    }
                }
                nodes.isEmpty() -> EmptyKnowledge(
                    icon = XnotesIcons.graph,
                    title = stringResource(R.string.graph_empty),
                    hint = stringResource(R.string.graph_empty_hint),
                )
                else -> {
                    val textMeasurer = rememberTextMeasurer(cacheSize = 512)
                    val labelStyle = TextStyle(fontSize = 11.sp, color = palette.text.toComposeColor())
                    val conceptStyle = TextStyle(fontSize = 11.sp, color = palette.textDim.toComposeColor())
                    val edgeDim = palette.textDim.toComposeColor()
                    val accent = palette.accent.toComposeColor()

                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .pointerInput(graph) {
                                val g = graph ?: return@pointerInput
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val center = Offset(size.width / 2f, size.height / 2f)

                                    fun toWorld(p: Offset): Offset = (p - center - pan) / scale
                                    fun hitAt(p: Offset): ForceGraph.Body? {
                                        var best: ForceGraph.Body? = null
                                        var bestDistance = Float.MAX_VALUE
                                        for (body in g.nodes) {
                                            if (!visible(body.node)) continue
                                            val sp = center + pan + Offset(body.x * scale, body.y * scale)
                                            val d = (p - sp).getDistance()
                                            val reach = max(body.radius * scale, 17.dp.toPx()) + 6.dp.toPx()
                                            if (d <= reach && d < bestDistance) {
                                                bestDistance = d
                                                best = body
                                            }
                                        }
                                        return best
                                    }

                                    val hit = hitAt(down.position)
                                    if (hit != null) {
                                        dragging = hit.node.id
                                        var last = down.position
                                        var moved = 0f
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            if (!change.pressed) break
                                            val delta = change.position - last
                                            moved += delta.getDistance()
                                            last = change.position
                                            if (moved > 5.dp.toPx()) {
                                                val world = toWorld(change.position)
                                                g.pin(hit.node.id, world.x, world.y)
                                                change.consume()
                                            }
                                        }
                                        dragging = null
                                        if (moved <= 5.dp.toPx()) {
                                            g.release(hit.node.id)
                                            val uri = hit.node.uri
                                            if (uri != null) onOpenFile(uri)
                                            else editor.say(context.getString(R.string.concept_no_note, hit.node.title))
                                        } else {
                                            g.release(hit.node.id)
                                        }
                                    } else {
                                        var moved = 0f
                                        var multi = false
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val pressed = event.changes.filter { it.pressed }
                                            if (pressed.isEmpty()) break
                                            if (pressed.size > 1) multi = true
                                            val zoom = event.calculateZoom()
                                            if (zoom != 1f) {
                                                val centroid = event.calculateCentroid(useCurrent = true)
                                                val old = scale
                                                val next = (old * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
                                                val k = next / old
                                                pan = pan * k + (centroid - center) * (1f - k)
                                                scale = next
                                                event.changes.forEach { if (it.pressed) it.consume() }
                                            }
                                            val move = event.calculatePan()
                                            if (move != Offset.Zero) {
                                                pan += move
                                                moved += move.getDistance()
                                                event.changes.forEach { if (it.pressed) it.consume() }
                                            }
                                        }
                                        if (!multi && moved < 6.dp.toPx()) focus.clearFocus()
                                    }
                                }
                            },
                    ) {
                        val g = graph ?: return@Canvas
                        // Read the frame signal in the draw phase: the simulation mutates plain
                        // floats, so a state read here is what schedules the next frame.
                        @Suppress("UNUSED_EXPRESSION")
                        tick

                        val center = Offset(size.width / 2f, size.height / 2f)
                        fun screen(b: ForceGraph.Body): Offset = center + pan + Offset(b.x * scale, b.y * scale)

                        // Edges first, so nodes sit over them.
                        for (edge in g.links) {
                            if (edge.kind == EdgeKind.TAG && !showTagLinks) continue
                            val a = edge.a
                            val b = edge.b
                            if (!visible(a.node) || !visible(b.node)) continue
                            val lit = if (matches.isEmpty()) 1f else {
                                val m = (a.node.id in matches) || (b.node.id in matches)
                                if (m) 1f else 0.12f
                            }
                            val color = when (edge.kind) {
                                EdgeKind.LINK -> accent.copy(alpha = 0.42f * lit)
                                EdgeKind.MANUAL -> accent.copy(alpha = 0.7f * lit)
                                EdgeKind.TAG -> edgeDim.copy(alpha = 0.26f * lit)
                            }
                            drawLine(
                                color = color,
                                start = screen(a),
                                end = screen(b),
                                strokeWidth = if (edge.kind == EdgeKind.TAG) 1f else 1.4f,
                                pathEffect = if (edge.kind == EdgeKind.TAG) PathEffect.dashPathEffect(floatArrayOf(5f, 7f)) else null,
                            )
                        }

                        // Nodes and their labels.
                        var labels = 0
                        for (body in g.nodes) {
                            val node = body.node
                            if (!visible(node)) continue
                            val p = screen(body)
                            val r = (body.radius * scale).coerceIn(3.5f, 34f)
                            val matched = node.id in matches
                            val dim = if (matches.isNotEmpty() && !matched) 0.18f else 1f
                            val color = knowledgeColor(node.book, node.kind, palette)
                            if (node.kind == NodeKind.CONCEPT) {
                                drawCircle(color = color.copy(alpha = 0.35f * dim), radius = r, center = p, style = androidx.compose.ui.graphics.drawscope.Stroke(1.6f))
                                drawCircle(color = color.copy(alpha = 0.6f * dim), radius = max(1.5f, r * 0.22f), center = p)
                            } else {
                                drawCircle(color = color.copy(alpha = 0.9f * dim), radius = r, center = p)
                                drawCircle(color = Color.White.copy(alpha = 0.55f * dim), radius = max(1.5f, r * 0.28f), center = p)
                            }
                            if (matched || node.id == dragging) {
                                drawCircle(color = accent, radius = r + 5f, center = p, style = androidx.compose.ui.graphics.drawscope.Stroke(2.2f))
                            }

                            val showLabel = matched || scale >= LABEL_SCALE || node.id == dragging || node.degree >= 4
                            if (showLabel && labels < 160) {
                                labels++
                                val layout = textMeasurer.measure(
                                    AnnotatedString(node.title),
                                    style = if (node.kind == NodeKind.CONCEPT) conceptStyle else labelStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    constraints = Constraints(maxWidth = 190),
                                )
                                drawText(
                                    layout,
                                    topLeft = Offset(p.x - layout.size.width / 2f, p.y + r + 3f),
                                    alpha = if (dim < 1f) 0.25f else 0.92f,
                                )
                            }
                        }
                    }

                    // Zoom and fit, in reach of a thumb.
                    Column(
                        Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        GraphButton(XnotesIcons.plus, stringResource(R.string.zoom_in)) {
                            scale = (scale * 1.25f).coerceAtMost(MAX_SCALE)
                        }
                        GraphButton(XnotesIcons.minus, stringResource(R.string.zoom_out)) {
                            scale = (scale / 1.25f).coerceAtLeast(MIN_SCALE)
                        }
                        GraphButton(XnotesIcons.fit, stringResource(R.string.fit_to_screen)) { fit() }
                    }

                    // A quiet key: the chapter's colour, and the legend for unfiled kinds.
                    Row(
                        Modifier.align(Alignment.BottomStart).padding(start = 14.dp, bottom = 14.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val books = library?.books.orEmpty().take(5)
                        for (book in books) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(knowledgeColor(book, NodeKind.NOTE, palette)))
                                Spacer(Modifier.width(4.dp))
                                Text(book, color = palette.textDim.toComposeColor(), fontSize = 10.sp, maxLines = 1)
                            }
                        }
                        if (books.isEmpty()) {
                            Text(stringResource(R.string.graph_hint), color = palette.textDim.toComposeColor(), fontSize = 10.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GraphButton(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val palette = LocalPalette.current
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(38.dp).clip(CircleShape).background(palette.surfaceHi.toComposeColor()),
    ) {
        Icon(icon, description, tint = palette.text.toComposeColor(), modifier = Modifier.size(18.dp))
    }
}
