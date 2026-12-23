package com.schmitzkr.grimreader.core

import com.schmitzkr.grimreader.core.panels.PanelBox
import com.schmitzkr.grimreader.core.panels.PanelPosition
import com.schmitzkr.grimreader.core.panels.WHOLE_PAGE_COVERAGE
import com.schmitzkr.grimreader.core.panels.coverage
import com.schmitzkr.grimreader.core.panels.panelStep
import com.schmitzkr.grimreader.core.panels.panelView
import com.schmitzkr.grimreader.core.panels.readingOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelReadingTest {
    private val a = PanelBox(0f, 0f, 0.5f, 0.3f)
    private val b = PanelBox(0.5f, 0f, 1f, 0.3f)
    private val c = PanelBox(0f, 0.3f, 0.5f, 0.6f)
    private val d = PanelBox(0.5f, 0.3f, 1f, 0.6f)
    private val e = PanelBox(0f, 0.6f, 1f, 1f)

    @Test fun `left to right reads rows from the top, each from the left`() {
        assertEquals(listOf(a, b, c, d, e), readingOrder(listOf(e, d, c, b, a), rtl = false))
    }

    @Test fun `right to left reads each row from the right`() {
        assertEquals(listOf(b, a, d, c, e), readingOrder(listOf(a, b, c, d, e), rtl = true))
    }

    @Test fun `panels of different heights in one row stay one row`() {
        val short = PanelBox(0f, 0.02f, 0.3f, 0.2f)
        val tall = PanelBox(0.3f, 0f, 0.7f, 0.35f)
        val mid = PanelBox(0.7f, 0.05f, 1f, 0.3f)
        val below = PanelBox(0f, 0.36f, 1f, 0.7f)
        assertEquals(listOf(short, tall, mid, below), readingOrder(listOf(below, mid, tall, short), rtl = false))
        assertEquals(listOf(mid, tall, short, below), readingOrder(listOf(below, short, mid, tall), rtl = true))
    }

    @Test fun `a tall panel beside two stacked ones is read before them, then they top to bottom`() {
        // Right to left: the tall panel is on the right.
        val tall = PanelBox(0.5f, 0f, 1f, 0.6f)
        val top = PanelBox(0f, 0f, 0.5f, 0.3f)
        val under = PanelBox(0f, 0.3f, 0.5f, 0.6f)
        val last = PanelBox(0f, 0.6f, 1f, 1f)
        assertEquals(listOf(tall, top, under, last), readingOrder(listOf(under, last, top, tall), rtl = true))
        // Left to right, mirrored.
        val tallL = PanelBox(0f, 0f, 0.5f, 0.6f)
        val topR = PanelBox(0.5f, 0f, 1f, 0.3f)
        val underR = PanelBox(0.5f, 0.3f, 1f, 0.6f)
        assertEquals(listOf(tallL, topR, underR, last), readingOrder(listOf(last, underR, topR, tallL), rtl = false))
    }

    @Test fun `slightly uneven gutters do not change the order`() {
        val x = PanelBox(0.01f, 0.31f, 0.49f, 0.6f)
        val y = PanelBox(0.51f, 0.29f, 0.99f, 0.6f)
        assertEquals(listOf(a, b, x, y), readingOrder(listOf(y, x, b, a), rtl = false))
    }

    @Test fun `coverage counts overlaps once and only inside the page area given`() {
        assertEquals(1f, coverage(listOf(a, b, c, d, e)), 1e-5f)
        assertEquals(0.5f, coverage(listOf(PanelBox(0f, 0f, 0.5f, 1f), PanelBox(0.25f, 0f, 0.5f, 1f))), 1e-5f)
        // Within margins of a tenth on each side, the same panels cover the whole content.
        val content = PanelBox(0.1f, 0.1f, 0.9f, 0.9f)
        assertEquals(1f, coverage(listOf(content), content), 1e-5f)
        assertEquals(0.64f, coverage(listOf(content)), 1e-5f)
        assertEquals(0f, coverage(emptyList()), 0f)
    }

    @Test fun `forward goes through every panel, then the whole page only when asked`() {
        var p: PanelPosition? = PanelPosition.Start
        val seen = ArrayList<PanelPosition>()
        while (p != null) { seen += p; p = panelStep(p, 3, wholePageAfter = true, forward = true) }
        assertEquals(
            listOf(PanelPosition.Start, PanelPosition.Panel(0), PanelPosition.Panel(1), PanelPosition.Panel(2), PanelPosition.End),
            seen,
        )
        assertNull(panelStep(PanelPosition.Panel(2), 3, wholePageAfter = false, forward = true))
    }

    @Test fun `back reverses forward and leaves the page from the first panel`() {
        var p: PanelPosition? = PanelPosition.End
        val seen = ArrayList<PanelPosition>()
        while (p != null) { seen += p; p = panelStep(p, 2, wholePageAfter = true, forward = false) }
        assertEquals(listOf(PanelPosition.End, PanelPosition.Panel(1), PanelPosition.Panel(0)), seen)
        assertNull(panelStep(PanelPosition.Start, 2, wholePageAfter = true, forward = false))
    }

    @Test fun `a page without panels is left at once either way`() {
        assertNull(panelStep(PanelPosition.Start, 0, wholePageAfter = true, forward = true))
        assertNull(panelStep(PanelPosition.End, 0, wholePageAfter = true, forward = false))
        assertTrue(WHOLE_PAGE_COVERAGE in 0.5f..1f)
    }

    @Test fun `a panel is scaled to fit with a margin and moved to the centre`() {
        // A 1000 × 2000 screen showing the page at that size: the top-left quarter is 500 × 1000.
        val v = panelView(PanelBox(0f, 0f, 0.5f, 0.5f), 1000f, 2000f, 1000f, 2000f, pad = 0f)
        assertEquals(2f, v.scale, 1e-4f)
        // Its centre (250, 500) is 250 left of and 500 above the screen's centre; scaled 2×.
        assertEquals(500f, v.offsetX, 1e-3f)
        assertEquals(1000f, v.offsetY, 1e-3f)
    }

    @Test fun `the margin around a panel shrinks the scale`() {
        val v = panelView(PanelBox(0.25f, 0.25f, 0.75f, 0.75f), 1000f, 1000f, 1000f, 1000f, pad = 0.25f)
        assertEquals(1.6f, v.scale, 1e-4f)
        assertEquals(0f, v.offsetX, 1e-4f)
    }

    @Test fun `scale stays between 1 and the most allowed`() {
        assertEquals(1f, panelView(PanelBox(0f, 0f, 1f, 1f), 800f, 1000f, 1000f, 1000f).scale, 0f)
        assertEquals(6f, panelView(PanelBox(0.5f, 0.5f, 0.51f, 0.51f), 1000f, 1000f, 1000f, 1000f).scale, 0f)
    }

    @Test fun `a panel at the page's edge is still centred on the screen`() {
        // A page letterboxed in a wide screen: 500 × 1000 inside 1000 × 1000, so it starts 250 from the left.
        val v = panelView(PanelBox(0f, 0f, 1f, 0.25f), 500f, 1000f, 1000f, 1000f, pad = 0f)
        assertEquals(2f, v.scale, 1e-4f)
        // The strip's centre (125) is 375 above the screen's; at 2× the page moves down 750,
        // past the 500 that would keep its top edge at the screen's.
        assertEquals(750f, v.offsetY, 1e-3f)
        assertEquals(0f, v.offsetX, 1e-3f)
        // The bottom strip, the same way up.
        assertEquals(-750f, panelView(PanelBox(0f, 0.75f, 1f, 1f), 500f, 1000f, 1000f, 1000f, pad = 0f).offsetY, 1e-3f)
    }
}
