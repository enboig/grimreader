package com.schmitzkr.grimreader.core.panels

import kotlinx.serialization.Serializable

/** How a model file is published. */
@Serializable
enum class PanelPackaging {
    /** The `.onnx` file itself. */
    ONNX,
    /** A zip holding one `.onnx` file. */
    ZIP,
}

/**
 * A panel-detection model the reader can download and run. Every model here
 * is an RF-DETR-style detector: one float32 `input` of `[1, 3, S, S]`
 * (stretched, ImageNet-normalized, CHW), and two outputs, `dets`
 * `[1, Q, 4]` as normalized (cx, cy, w, h) and `labels` `[1, Q, C]` as
 * logits per class.
 */
@Serializable
data class PanelModel(
    val id: String,
    val name: String,
    val description: String,
    val url: String,
    val packaging: PanelPackaging = PanelPackaging.ONNX,
    /** SHA-256 of the final `.onnx` (after unzipping), lowercase hex; null for an unverified custom model. */
    val sha256: String? = null,
    /** Bytes to download, to show before downloading; 0 when unknown. */
    val downloadBytes: Long = 0,
    /** The side S of the square input. */
    val inputSize: Int,
    /** The `labels` column holding the panel score, or [MAX_OVER_COLUMNS]. */
    val panelColumn: Int = MAX_OVER_COLUMNS,
    /** Pages wider than tall are turned 90° clockwise before detection (the model was trained on them that way). */
    val rotateLandscape: Boolean = false,
    val defaultThreshold: Float = 0.4f,
    /** A rough speed note for the list. */
    val speed: String = "",
    /** Licence and attribution, shown with the model and kept wherever it is redistributed. */
    val licence: String = "",
    /** Licence is clear, but the model is not yet known to suit this use; shown as such. */
    val experimental: Boolean = false,
    /** Added by the user from a URL: nothing about it has been checked. */
    val custom: Boolean = false,
) {
    companion object {
        /** Read the panel score as the highest of all the columns. */
        const val MAX_OVER_COLUMNS = -1
    }
}

/**
 * The models offered for download. Only models whose weights carry a
 * permissive licence are listed (no AGPL or non-commercial terms), so the
 * app stays distributable through free-software stores.
 *
 * The panel column of each was checked by running it on public-domain
 * comic pages: where the model card does not say, the unused column never
 * scored above 0.01 while the one given here outlined the panels.
 *
 * TODO: before this ships, mirror these files on GrimReader's own releases
 * (with their LICENSE, NOTICE and attribution) instead of linking to the
 * original release pages.
 */
object PanelCatalog {
    val models: List<PanelModel> = listOf(
        PanelModel(
            id = "manga-panel-forkger-med576",
            name = "Manga Panel Detector, RF-DETR Medium",
            description = "Trained on Manga109-s single pages. Also found slanted panels on Western comic pages in testing.",
            url = "https://huggingface.co/forkger/manga-panel-rfdetr/resolve/main/manga-panel-rfdetr-med-576.onnx",
            sha256 = "38d42cd9717359914aa40376ec554c7741e4abf37c989ce8a16e6c7c9bc37a29",
            downloadBytes = 120_592_688,
            inputSize = 576,
            panelColumn = 1,
            defaultThreshold = 0.40f,
            speed = "Slower (medium model)",
            licence = "Apache-2.0. Panel detection by Manga Panel Detector (forkger), trained on Manga109-s.",
        ),
        PanelModel(
            id = "manga-panel-m109s-fp16",
            name = "RF-DETR Medium, Manga109-s (fp16)",
            description = "Trained on Manga109-s double-page spreads. Half-size weights for phones.",
            url = "https://github.com/IMJXXL/manga-panel-rfdetr-manga109s/releases/download/v1.0.0/selftrain-fp16.onnx",
            sha256 = "bd1dd33f37a015531ae957589f592de1e5e208426097e0479757c549fe07c111",
            downloadBytes = 60_124_731,
            inputSize = 576,
            panelColumn = 0,
            rotateLandscape = true,
            defaultThreshold = 0.40f,
            speed = "About 1 s a page on a recent phone",
            licence = "Apache-2.0, trained on Manga109-s.",
        ),
        PanelModel(
            id = "manga-panel-m109s-fp32",
            name = "RF-DETR Medium, Manga109-s (fp32)",
            description = "The same model at full precision: the same boxes in testing, twice the size.",
            url = "https://github.com/IMJXXL/manga-panel-rfdetr-manga109s/releases/download/v1.0.0/selftrain-fp32.onnx",
            sha256 = "7e889bdec756b8d5b7f5a1578edfc8246c76260cc2d731ce9fc990ee565f3122",
            downloadBytes = 114_190_186,
            inputSize = 576,
            panelColumn = 0,
            rotateLandscape = true,
            defaultThreshold = 0.40f,
            speed = "Slower (medium model)",
            licence = "Apache-2.0, trained on Manga109-s.",
        ),
        PanelModel(
            id = "rf-detr-nano-comics",
            name = "RF-DETR Nano, comics and manga",
            description = "Small and fast. Experimental, for testing: its training data is not documented.",
            url = "https://github.com/Snd-R/komelia-onnxruntime/releases/download/model/rf-detr-nano.onnx.zip",
            packaging = PanelPackaging.ZIP,
            sha256 = "232551517f1ee9f06da018edcab986686a4756c3a23f2aa9d25fc7feb8637e74",
            downloadBytes = 99_691_757,
            inputSize = 384,
            panelColumn = 1,
            defaultThreshold = 0.50f,
            speed = "Fast (nano model)",
            licence = "Apache-2.0 (repository licence); training data not documented.",
            experimental = true,
        ),
        PanelModel(
            id = "rf-detr-med-comics",
            name = "RF-DETR Medium, comics and manga",
            description = "Larger companion of the nano model. Experimental, for testing: its training data is not documented.",
            url = "https://github.com/Snd-R/komelia-onnxruntime/releases/download/model/rf-detr-med.onnx.zip",
            packaging = PanelPackaging.ZIP,
            sha256 = "e959252609ac05ef58de685df8eee639eda6ef65131559e8bb27c981d2463f52",
            downloadBytes = 111_639_310,
            inputSize = 576,
            panelColumn = 1,
            defaultThreshold = 0.50f,
            speed = "Slower (medium model)",
            licence = "Apache-2.0 (repository licence); training data not documented.",
            experimental = true,
        ),
    )

    fun byId(id: String): PanelModel? = models.firstOrNull { it.id == id }
}

/** A model the user adds from a URL. Its id is derived from the URL, so adding the same one twice replaces it. */
fun customPanelModel(
    url: String,
    inputSize: Int,
    panelColumn: Int,
    rotateLandscape: Boolean,
    threshold: Float,
    sha256: String?,
): PanelModel {
    val trimmed = url.trim()
    val file = trimmed.substringAfterLast('/').substringBefore('?').ifBlank { "model" }
    return PanelModel(
        id = "custom-" + trimmed.hashCode().toUInt().toString(16),
        name = file.removeSuffix(".zip").removeSuffix(".onnx"),
        description = "Added from a URL. Unverified.",
        url = trimmed,
        packaging = if (file.endsWith(".zip", ignoreCase = true)) PanelPackaging.ZIP else PanelPackaging.ONNX,
        sha256 = sha256?.trim()?.lowercase()?.takeIf { it.matches(SHA256) },
        inputSize = inputSize,
        panelColumn = panelColumn,
        rotateLandscape = rotateLandscape,
        defaultThreshold = threshold,
        licence = "Unknown: check the model's own licence.",
        custom = true,
    )
}

private val SHA256 = Regex("[0-9a-f]{64}")
