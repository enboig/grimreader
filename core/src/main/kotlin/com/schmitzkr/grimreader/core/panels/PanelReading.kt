package com.schmitzkr.grimreader.core.panels

import kotlin.math.max
import kotlin.math.min

/**
 * Puts panels in reading order: rows from the top, and within a row, from
 * the side reading starts at. Right-to-left pages are mirrored first, so
 * one left-to-right ordering serves both directions.
 *
 * A panel joins the row being built while at least [rowOverlap] of its own
 * height lies within the row's vertical span (which grows with each panel
 * added), so a tall panel beside two stacked ones makes one row of them.
 * Inside a row, panels that share most of their width form a column,
 * read top to bottom before the next column.
 */
fun readingOrder(panels: List<PanelBox>, rtl: Boolean, rowOverlap: Float = 0.5f): List<PanelBox> {
    if (panels.size < 2) return panels
    val indexed = panels.mapIndexed { i, b -> i to if (rtl) mirror(b) else b }
    val rows = ArrayList<MutableList<Pair<Int, PanelBox>>>()
    var top = 0f
    var bottom = 0f
    for (p in indexed.sortedWith(compareBy({ it.second.y0 }, { it.second.x0 }))) {
        val b = p.second
        val inside = min(b.y1, bottom) - max(b.y0, top)
        val row = rows.lastOrNull()
        if (row != null && b.height > 0f && inside >= rowOverlap * b.height) {
            row += p
            top = min(top, b.y0)
            bottom = max(bottom, b.y1)
        } else {
            rows += mutableListOf(p)
            top = b.y0
            bottom = b.y1
        }
    }
    return rows.flatMap { row -> columns(row) }.map { panels[it.first] }
}

/** A row's panels column by column from the left, each column top to bottom. */
private fun columns(row: List<Pair<Int, PanelBox>>): List<Pair<Int, PanelBox>> {
    val cols = ArrayList<MutableList<Pair<Int, PanelBox>>>()
    val spans = ArrayList<FloatArray>()
    for (p in row.sortedBy { it.second.x0 }) {
        val b = p.second
        val i = spans.indexOfFirst { s ->
            val shared = min(b.x1, s[1]) - max(b.x0, s[0])
            shared >= 0.5f * min(b.width, s[1] - s[0])
        }
        if (i >= 0) {
            cols[i] += p
            spans[i][0] = min(spans[i][0], b.x0)
            spans[i][1] = max(spans[i][1], b.x1)
        } else {
            cols += mutableListOf(p)
            spans += floatArrayOf(b.x0, b.x1)
        }
    }
    return cols.sortedBy { c -> c.minOf { it.second.x0 } }.flatMap { c -> c.sortedBy { it.second.y0 } }
}

private fun mirror(b: PanelBox) = b.copy(x0 = 1f - b.x1, x1 = 1f - b.x0)

/** Share of [page] the [panels] cover together, overlaps counted once. */
fun coverage(panels: List<PanelBox>, page: PanelBox = PanelBox(0f, 0f, 1f, 1f)): Float {
    if (page.area <= 0f) return 0f
    val clipped = panels.mapNotNull { b ->
        PanelBox(max(b.x0, page.x0), max(b.y0, page.y0), min(b.x1, page.x1), min(b.y1, page.y1))
            .takeIf { it.width > 0f && it.height > 0f }
    }
    if (clipped.isEmpty()) return 0f
    // Exact union area over the grid the box edges make.
    val xs = clipped.flatMap { listOf(it.x0, it.x1) }.distinct().sorted()
    val ys = clipped.flatMap { listOf(it.y0, it.y1) }.distinct().sorted()
    var area = 0f
    for (i in 0 until xs.size - 1) for (j in 0 until ys.size - 1) {
        val cx = (xs[i] + xs[i + 1]) / 2
        val cy = (ys[j] + ys[j + 1]) / 2
        if (clipped.any { cx > it.x0 && cx < it.x1 && cy > it.y0 && cy < it.y1 }) {
            area += (xs[i + 1] - xs[i]) * (ys[j + 1] - ys[j])
        }
    }
    return (area / page.area).coerceIn(0f, 1f)
}

/** Panels covering at least this much of the page leave nothing to see in a last look at the whole page. */
const val WHOLE_PAGE_COVERAGE = 0.8f

/**
 * Where panel-by-panel reading stands on a page: the whole page as it
 * arrives ([Start]), one panel, or the whole page again after the last
 * panel ([End]), where a page reached by going back also arrives.
 */
sealed interface PanelPosition {
    data object Start : PanelPosition
    data class Panel(val index: Int) : PanelPosition
    data object End : PanelPosition
}

/**
 * One step through a page of [count] panels, or null when the step leaves
 * the page. Forward: panel 1 … panel N, then the whole page only when
 * [wholePageAfter] (see [WHOLE_PAGE_COVERAGE]). Back is the reverse; a
 * page arrived at going back shows whole, at [PanelPosition.End].
 */
fun panelStep(from: PanelPosition, count: Int, wholePageAfter: Boolean, forward: Boolean): PanelPosition? {
    if (count <= 0) return null
    return if (forward) when (from) {
        PanelPosition.Start -> PanelPosition.Panel(0)
        is PanelPosition.Panel -> when {
            from.index + 1 < count -> PanelPosition.Panel(from.index + 1)
            wholePageAfter -> PanelPosition.End
            else -> null
        }
        PanelPosition.End -> null
    } else when (from) {
        PanelPosition.Start -> null
        is PanelPosition.Panel -> if (from.index > 0) PanelPosition.Panel(from.index - 1) else null
        PanelPosition.End -> PanelPosition.Panel(count - 1)
    }
}

/** The zoom that frames one panel: a scale about the box's centre, then an offset, as the page's zoom applies them. */
data class PanelView(val scale: Float, val offsetX: Float, val offsetY: Float)

/**
 * Frames [panel] (normalized to the page) in a [boxW] × [boxH] screen
 * where the page is laid out at [contentW] × [contentH], centred. The scale
 * fits the panel plus [pad] of margin, within 1–[maxScale]; the offset
 * centres it on the screen, even when that moves the page's edge inside
 * the screen (a panel at the top or bottom of the page), so every panel is
 * read in the same place.
 */
fun panelView(
    panel: PanelBox,
    contentW: Float,
    contentH: Float,
    boxW: Float,
    boxH: Float,
    pad: Float = 0.05f,
    maxScale: Float = 6f,
): PanelView {
    val left0 = (boxW - contentW) / 2
    val top0 = (boxH - contentH) / 2
    val rx0 = left0 + panel.x0 * contentW
    val ry0 = top0 + panel.y0 * contentH
    val rw = max(1e-3f, panel.width * contentW)
    val rh = max(1e-3f, panel.height * contentH)
    val s = min(boxW / (rw * (1 + pad)), boxH / (rh * (1 + pad))).coerceIn(1f, maxScale)
    val dx = -((rx0 + rw / 2) - boxW / 2) * s
    val dy = -((ry0 + rh / 2) - boxH / 2) * s
    // Subtracted from 0f rather than negated: -0f would not equal 0f.
    return PanelView(s, 0f + dx, 0f + dy)
}
