package com.schmitzkr.grimreader.core.panels

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** A box on the page, normalized to 0–1 of its width and height, with the model's panel score. */
@Serializable
data class PanelBox(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val score: Float = 1f,
) {
    val width: Float get() = x1 - x0
    val height: Float get() = y1 - y0
    val area: Float get() = max(0f, width) * max(0f, height)
}

/**
 * What a model found on one page, kept before any threshold so the
 * threshold can change without running the model again.
 */
@Serializable
data class PageDetection(
    val modelId: String,
    /** Every candidate scoring at least [DETECTION_FLOOR], in page coordinates. */
    val candidates: List<PanelBox>,
    /** The page without its plain margins, for the coverage check; null when the page has none. */
    val content: PanelBox? = null,
    /** How long the model took, for comparing models. */
    val millis: Long = 0,
)

/** Candidates scoring under this are never kept, whatever the threshold. */
const val DETECTION_FLOOR = 0.1f

fun sigmoid(x: Float): Float = 1f / (1f + exp(-x))

/**
 * Turns a model's raw outputs into scored boxes on the page: the panel
 * score is the sigmoid of [panelColumn] (or the highest column), (cx, cy,
 * w, h) becomes corners clamped to the page, and a page that was turned
 * clockwise for the model ([rotated]) has its boxes turned back.
 *
 * [dets] is `[Q, 4]` and [labels] `[Q, classes]`, both flattened.
 */
fun decodeDetections(
    dets: FloatArray,
    labels: FloatArray,
    classes: Int,
    panelColumn: Int,
    rotated: Boolean,
    floor: Float = DETECTION_FLOOR,
): List<PanelBox> {
    val queries = dets.size / 4
    require(labels.size >= queries * classes) { "labels too short for $queries queries of $classes classes" }
    val out = ArrayList<PanelBox>()
    for (q in 0 until queries) {
        val logit = if (panelColumn in 0 until classes) {
            labels[q * classes + panelColumn]
        } else {
            var m = Float.NEGATIVE_INFINITY
            for (c in 0 until classes) m = max(m, labels[q * classes + c])
            m
        }
        val score = sigmoid(logit)
        if (score < floor) continue
        val cx = dets[q * 4]
        val cy = dets[q * 4 + 1]
        val w = dets[q * 4 + 2]
        val h = dets[q * 4 + 3]
        val box = PanelBox(
            (cx - w / 2).coerceIn(0f, 1f),
            (cy - h / 2).coerceIn(0f, 1f),
            (cx + w / 2).coerceIn(0f, 1f),
            (cy + h / 2).coerceIn(0f, 1f),
            score,
        )
        out += if (rotated) unrotateClockwise(box) else box
    }
    return out
}

/**
 * Where a box found on a page turned 90° clockwise lies on the page itself.
 * Turning clockwise sends page point (x, y) to (1 − y, x); this undoes it.
 */
fun unrotateClockwise(b: PanelBox): PanelBox = PanelBox(x0 = b.y0, y0 = 1f - b.x1, x1 = b.y1, y1 = 1f - b.x0, score = b.score)

/** Where a box on the page lies once the page is turned 90° clockwise; the inverse of [unrotateClockwise]. */
fun rotateClockwise(b: PanelBox): PanelBox = PanelBox(x0 = 1f - b.y1, y0 = b.x0, x1 = 1f - b.y0, y1 = b.x1, score = b.score)

fun iou(a: PanelBox, b: PanelBox): Float {
    val ix = max(0f, min(a.x1, b.x1) - max(a.x0, b.x0))
    val iy = max(0f, min(a.y1, b.y1) - max(a.y0, b.y0))
    val inter = ix * iy
    val union = a.area + b.area - inter
    return if (union <= 0f) 0f else inter / union
}

/**
 * The panels to read: candidates at or above [threshold], the [maxPanels]
 * best, without near-duplicates (a box overlapping a better one by more
 * than [maxIou] goes) and without boxes under [minArea] of the page.
 */
fun selectPanels(
    candidates: List<PanelBox>,
    threshold: Float,
    maxPanels: Int = 100,
    maxIou: Float = 0.5f,
    minArea: Float = 0.01f,
): List<PanelBox> {
    val sorted = candidates.filter { it.score >= threshold && it.area >= minArea }
        .sortedByDescending { it.score }
        .take(maxPanels)
    val kept = ArrayList<PanelBox>()
    for (b in sorted) if (kept.none { iou(it, b) > maxIou }) kept += b
    return kept
}
