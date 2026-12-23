package com.schmitzkr.grimreader.data.panels

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.size.Size
import coil3.toBitmap
import com.schmitzkr.grimreader.core.panels.PageDetection
import com.schmitzkr.grimreader.core.panels.PanelBox
import com.schmitzkr.grimreader.core.panels.PanelModel
import com.schmitzkr.grimreader.core.panels.decodeDetections
import com.schmitzkr.grimreader.ui.reader.BitmapLines
import com.schmitzkr.grimreader.ui.reader.MarginTrim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.FloatBuffer
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

/**
 * Runs a panel-detection model on comic pages, on the device, on the CPU.
 *
 * One session at a time, for the model last asked for: created when first
 * needed, closed when another model is asked for, the model is deleted, or
 * the reader lets go ([release]). The session is created from the model's
 * file, so the weights never pass through the Java heap. Pages are
 * detected one at a time; each takes a few hundred milliseconds to a few
 * seconds.
 *
 * What a model found on a page is kept in memory and on disk under
 * `cacheDir/panels/<model id>/`, keyed by the page (book and page number)
 * and nothing else: boxes are kept before any threshold, and the page is
 * always detected as it comes (untrimmed), so neither setting changes what
 * is stored. One model's boxes are never read for another.
 */
@Singleton
class PanelDetector @Inject constructor(private val context: Context) {
    private val mutex = Mutex()
    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var sessionModel: String? = null
    private val memory = LruCache<String, PageDetection>(64)
    private val json = Json { ignoreUnknownKeys = true }

    /** What [model] found on the page, from the caches when it has run on it before. */
    suspend fun detect(model: PanelModel, modelFile: File, pageKey: String, url: String): PageDetection {
        val key = "${model.id}|$pageKey"
        memory.get(key)?.let { return it }
        val disk = diskFile(model.id, pageKey)
        withContext(Dispatchers.IO) { readDisk(disk) }?.takeIf { it.modelId == model.id }?.let {
            memory.put(key, it)
            return it
        }
        val bitmap = loadPage(url)
        val found = mutex.withLock {
            // Another caller may have done this page while this one waited.
            memory.get(key) ?: withContext(Dispatchers.Default) { run(model, modelFile, bitmap) }
        }
        memory.put(key, found)
        withContext(Dispatchers.IO) { writeDisk(disk, found) }
        return found
    }

    /** The cached result alone, without running anything. */
    fun cached(modelId: String, pageKey: String): PageDetection? = memory.get("$modelId|$pageKey")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** [release] without waiting, for a reader closing. */
    fun releaseSoon() {
        scope.launch { release() }
    }

    /** Closes the session, for [modelId] only when given. */
    suspend fun release(modelId: String? = null) = mutex.withLock {
        if (modelId == null || modelId == sessionModel) closeSession()
    }

    private fun closeSession() {
        session?.close()
        session = null
        sessionModel = null
    }

    /** The page as a software bitmap at most [DETECT_SIDE] on its long side, through the app's image loader (so sign-in and downloaded pages work). */
    private suspend fun loadPage(url: String): Bitmap {
        val request = ImageRequest.Builder(context)
            .data(url)
            .allowHardware(false)
            .size(Size(DETECT_SIDE, DETECT_SIDE))
            .precision(Precision.INEXACT)
            .build()
        val result = SingletonImageLoader.get(context).execute(request)
        return (result as? SuccessResult)?.image?.toBitmap() ?: throw IOException("The page could not be loaded for panel detection")
    }

    private fun run(model: PanelModel, modelFile: File, page: Bitmap): PageDetection {
        val start = SystemClock.elapsedRealtime()
        val s = sessionFor(model, modelFile)
        val inputName = s.inputNames.first()
        val inputInfo = s.inputInfo[inputName]?.info as? TensorInfo
        if (inputInfo != null && inputInfo.type != OnnxJavaType.FLOAT) {
            throw IOException("This model takes ${inputInfo.type} input; only float32 models are supported")
        }
        val rotated = model.rotateLandscape && page.width > page.height
        val pixels = readPixels(page, rotated, model.inputSize)
        val size = model.inputSize.toLong()
        val e = env!!
        val out = OnnxTensor.createTensor(e, pixels, longArrayOf(1, 3, size, size)).use { input ->
            s.run(mapOf(inputName to input)).use { result ->
                // Named dets and labels in every model so far; matched by shape otherwise (dets ends in 4).
                val tensors = result.map { it.value as OnnxTensor }
                val names = result.map { it.key }
                val detsAt = names.indexOf("dets").takeIf { it >= 0 } ?: tensors.indexOfFirst { it.info.shape.last() == 4L }
                val labelsAt = names.indexOf("labels").takeIf { it >= 0 } ?: tensors.indices.first { it != detsAt }
                val dets = tensors[detsAt].floatArray()
                val labelsTensor = tensors[labelsAt]
                val classes = labelsTensor.info.shape.last().toInt()
                decodeDetections(dets, labelsTensor.floatArray(), classes, model.panelColumn, rotated)
            }
        }
        val millis = SystemClock.elapsedRealtime() - start
        Log.d(TAG, "${model.id}: ${out.size} candidates in $millis ms")
        return PageDetection(modelId = model.id, candidates = out, content = contentBounds(page), millis = millis)
    }

    private fun sessionFor(model: PanelModel, file: File): OrtSession {
        session?.takeIf { sessionModel == model.id }?.let { return it }
        closeSession()
        val e = env ?: OrtEnvironment.getEnvironment().also { env = it }
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(min(4, Runtime.getRuntime().availableProcessors()).coerceAtLeast(1))
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return e.createSession(file.absolutePath, opts).also {
            session = it
            sessionModel = model.id
        }
    }

    private fun OnnxTensor.floatArray(): FloatArray {
        val b = floatBuffer
        return FloatArray(b.remaining()).also { b.get(it) }
    }

    private fun diskFile(modelId: String, pageKey: String): File {
        val name = MessageDigest.getInstance("SHA-1").digest(pageKey.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, "panels/$modelId"), "$name.json")
    }

    private fun readDisk(f: File): PageDetection? =
        if (!f.exists()) null else runCatching { json.decodeFromString<PageDetection>(f.readText()) }.getOrNull()

    private fun writeDisk(f: File, d: PageDetection) {
        runCatching {
            f.parentFile?.mkdirs()
            f.writeText(json.encodeToString(d))
        }.onFailure { Log.w(TAG, "Could not cache panels", it) }
    }

    private companion object {
        const val TAG = "PanelDetector"
        /** Long side of the page handed to detection: models take 384–576 px, so more is wasted work. */
        const val DETECT_SIDE = 1024
        val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val STD = floatArrayOf(0.229f, 0.224f, 0.225f)
    }

    /**
     * The model's input: the page turned clockwise when [rotate], stretched
     * to S × S (no letterbox), transparency flattened onto white, scaled to
     * 0–1 and normalized with the ImageNet mean and deviation, as planes of
     * red, green and blue (CHW).
     */
    private fun readPixels(page: Bitmap, rotate: Boolean, side: Int): FloatBuffer {
        val turned = if (rotate) {
            Bitmap.createBitmap(page, 0, 0, page.width, page.height, Matrix().apply { postRotate(90f) }, true)
        } else page
        val scaled = Bitmap.createScaledBitmap(turned, side, side, true)
        val px = IntArray(side * side)
        scaled.getPixels(px, 0, side, 0, 0, side, side)
        if (scaled !== turned && scaled !== page) scaled.recycle()
        if (turned !== page) turned.recycle()
        val plane = side * side
        val out = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val c = px[i]
            val a = ((c ushr 24) and 0xFF) / 255f
            for (ch in 0 until 3) {
                val v = ((c shr (16 - 8 * ch)) and 0xFF) / 255f
                val flat = v * a + (1f - a)
                out[ch * plane + i] = (flat - MEAN[ch]) / STD[ch]
            }
        }
        return FloatBuffer.wrap(out)
    }

    /** The page inside its plain margins, normalized, for the coverage check; null when it has none. */
    private fun contentBounds(page: Bitmap): PanelBox? {
        val b = MarginTrim.bounds(BitmapLines(page)) ?: return null
        return PanelBox(
            b.left.toFloat() / page.width,
            b.top.toFloat() / page.height,
            b.right.toFloat() / page.width,
            b.bottom.toFloat() / page.height,
        )
    }
}
