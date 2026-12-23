package com.schmitzkr.grimreader.core

import com.schmitzkr.grimreader.core.panels.PanelBox
import com.schmitzkr.grimreader.core.panels.PanelCatalog
import com.schmitzkr.grimreader.core.panels.PanelModel
import com.schmitzkr.grimreader.core.panels.PanelPackaging
import com.schmitzkr.grimreader.core.panels.customPanelModel
import com.schmitzkr.grimreader.core.panels.decodeDetections
import com.schmitzkr.grimreader.core.panels.iou
import com.schmitzkr.grimreader.core.panels.rotateClockwise
import com.schmitzkr.grimreader.core.panels.selectPanels
import com.schmitzkr.grimreader.core.panels.sigmoid
import com.schmitzkr.grimreader.core.panels.unrotateClockwise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class PanelDetectionTest {
    private fun logit(p: Float) = ln(p / (1 - p))
    private fun assertBox(expected: PanelBox, actual: PanelBox) {
        assertEquals(expected.x0, actual.x0, 1e-5f)
        assertEquals(expected.y0, actual.y0, 1e-5f)
        assertEquals(expected.x1, actual.x1, 1e-5f)
        assertEquals(expected.y1, actual.y1, 1e-5f)
    }

    @Test fun `centre boxes become corners and the panel column gives the score`() {
        val dets = floatArrayOf(0.5f, 0.25f, 0.4f, 0.5f, 0.2f, 0.8f, 0.2f, 0.2f)
        // Query 0 is a panel in column 1; query 1 only scores in column 0.
        val labels = floatArrayOf(logit(0.02f), logit(0.9f), logit(0.95f), logit(0.01f))
        val out = decodeDetections(dets, labels, classes = 2, panelColumn = 1, rotated = false)
        assertEquals(1, out.size)
        assertBox(PanelBox(0.3f, 0f, 0.7f, 0.5f), out[0])
        assertEquals(0.9f, out[0].score, 1e-4f)
    }

    @Test fun `max over columns reads the best column`() {
        val dets = floatArrayOf(0.5f, 0.5f, 0.2f, 0.2f)
        val labels = floatArrayOf(logit(0.3f), logit(0.8f), logit(0.1f))
        val out = decodeDetections(dets, labels, classes = 3, panelColumn = PanelModel.MAX_OVER_COLUMNS, rotated = false)
        assertEquals(0.8f, out.single().score, 1e-4f)
    }

    @Test fun `boxes running off the page are clamped to it`() {
        val out = decodeDetections(floatArrayOf(0.05f, 0.95f, 0.3f, 0.3f), floatArrayOf(logit(0.9f)), classes = 1, panelColumn = 0, rotated = false)
        assertBox(PanelBox(0f, 0.8f, 0.2f, 1f), out.single())
    }

    @Test fun `turning a box clockwise and back gives it back`() {
        val b = PanelBox(0.1f, 0.2f, 0.4f, 0.9f)
        assertBox(b, unrotateClockwise(rotateClockwise(b)))
        assertBox(b, rotateClockwise(unrotateClockwise(b)))
    }

    @Test fun `a box found on a page turned clockwise lands where it was on the page`() {
        // The top-left quarter of a page is the top-right quarter once the page is turned clockwise.
        assertBox(PanelBox(0.5f, 0f, 1f, 0.5f), rotateClockwise(PanelBox(0f, 0f, 0.5f, 0.5f)))
        val dets = floatArrayOf(0.75f, 0.25f, 0.5f, 0.5f)
        val out = decodeDetections(dets, floatArrayOf(logit(0.9f)), classes = 1, panelColumn = 0, rotated = true)
        assertBox(PanelBox(0f, 0f, 0.5f, 0.5f), out.single())
    }

    @Test fun `weak candidates are dropped before anything is kept`() {
        val dets = floatArrayOf(0.5f, 0.5f, 0.2f, 0.2f)
        assertTrue(decodeDetections(dets, floatArrayOf(logit(0.05f)), classes = 1, panelColumn = 0, rotated = false).isEmpty())
        assertEquals(0.5f, sigmoid(0f), 1e-6f)
    }

    @Test fun `near duplicates keep the better box`() {
        val good = PanelBox(0f, 0f, 0.5f, 0.5f, score = 0.9f)
        val dup = PanelBox(0.02f, 0.01f, 0.5f, 0.52f, score = 0.7f)
        val other = PanelBox(0.5f, 0f, 1f, 0.5f, score = 0.6f)
        assertTrue(iou(good, dup) > 0.5f)
        assertEquals(listOf(good, other), selectPanels(listOf(dup, other, good), threshold = 0.4f))
    }

    @Test fun `the threshold, the cap and tiny boxes all trim the list`() {
        val weak = PanelBox(0f, 0f, 0.5f, 0.5f, score = 0.3f)
        val tiny = PanelBox(0.6f, 0.6f, 0.65f, 0.65f, score = 0.99f)
        assertTrue(selectPanels(listOf(weak, tiny), threshold = 0.4f).isEmpty())
        val many = (0 until 10).map { PanelBox(it * 0.1f, 0f, it * 0.1f + 0.1f, 0.5f, score = 0.5f + it * 0.01f) }
        assertEquals(3, selectPanels(many, threshold = 0.4f, maxPanels = 3).size)
    }

    @Test fun `the catalog is well formed`() {
        val ids = PanelCatalog.models.map { it.id }
        assertEquals(ids.distinct(), ids)
        for (m in PanelCatalog.models) {
            assertTrue(m.id, m.sha256!!.matches(Regex("[0-9a-f]{64}")))
            assertTrue(m.id, m.url.startsWith("https://"))
            assertTrue(m.id, m.licence.isNotBlank())
            assertFalse(m.custom)
            assertEquals(m.id, m.url.endsWith(".zip"), m.packaging == PanelPackaging.ZIP)
        }
    }

    @Test fun `a model from a URL is unverified and keeps a valid hash only`() {
        val m = customPanelModel("https://example.org/x/panels.onnx.zip?dl=1", 640, 0, rotateLandscape = false, threshold = 0.5f, sha256 = "nope")
        assertTrue(m.custom)
        assertNull(m.sha256)
        assertEquals(PanelPackaging.ZIP, m.packaging)
        assertEquals("panels", m.name)
        val h = "A".repeat(64)
        assertEquals("a".repeat(64), customPanelModel("https://e.org/m.onnx", 576, 1, true, 0.4f, h).sha256)
    }
}
