package com.schmitzkr.grimreader.core.panels

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** A model download that could not be completed or did not match what was expected. */
class PanelModelException(message: String) : IOException(message)

/** Largest model accepted, so a wrong URL cannot fill the device. */
const val MAX_PANEL_MODEL_BYTES = 600L * 1024 * 1024

/**
 * Downloads [model] and puts its `.onnx` at [dest]: fetched to a temporary
 * file beside it, unzipped when packed in a zip (the first `.onnx` entry,
 * streamed, so no path from the zip is ever written), checked against the
 * model's SHA-256 when it has one, and only then renamed into place. A
 * cancelled or failed download leaves nothing behind.
 *
 * The [client] must not carry the server's credentials: models come from
 * public hosts. [onProgress] gets bytes downloaded and the total (0 when
 * the host does not say).
 */
suspend fun downloadPanelModel(
    client: OkHttpClient,
    model: PanelModel,
    dest: File,
    requireHttps: Boolean = true,
    onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
): Unit = withContext(Dispatchers.IO) {
    if (requireHttps && !model.url.startsWith("https://")) throw PanelModelException("Only https:// addresses are accepted")
    dest.parentFile?.mkdirs()
    val part = File(dest.parentFile, dest.name + ".part")
    val unpacked = File(dest.parentFile, dest.name + ".tmp")
    try {
        val call = client.newCall(Request.Builder().url(model.url).build())
        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { if (it is CancellationException) call.cancel() }
        val hash: String
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) throw PanelModelException("The download failed (HTTP ${response.code})")
                val body = response.body
                val total = body.contentLength().coerceAtLeast(0)
                if (total > MAX_PANEL_MODEL_BYTES) throw PanelModelException("The file is too large for a model")
                val digest = MessageDigest.getInstance("SHA-256")
                part.outputStream().use { out ->
                    copyLimited(body.byteStream(), out, if (model.packaging == PanelPackaging.ONNX) digest else null) { done ->
                        onProgress(done, total)
                    }
                }
                hash = if (model.packaging == PanelPackaging.ZIP) unzipModel(part, unpacked) else {
                    part.renameTo(unpacked) || throw PanelModelException("Could not store the model")
                    digest.hex()
                }
            }
        } finally {
            cancelHook?.dispose()
        }
        val expected = model.sha256
        if (expected != null && !expected.equals(hash, ignoreCase = true)) {
            throw PanelModelException("The downloaded model is not the expected file (checksum mismatch)")
        }
        if (dest.exists()) dest.delete()
        if (!unpacked.renameTo(dest)) throw PanelModelException("Could not store the model")
    } finally {
        part.delete()
        unpacked.delete()
    }
}

/** Streams the first `.onnx` entry of [zip] to [out], returning its SHA-256. */
private suspend fun unzipModel(zip: File, out: File): String {
    ZipInputStream(zip.inputStream().buffered()).use { z ->
        while (true) {
            val entry = z.nextEntry ?: break
            if (entry.isDirectory || !entry.name.endsWith(".onnx", ignoreCase = true)) continue
            val digest = MessageDigest.getInstance("SHA-256")
            out.outputStream().use { copyLimited(z, it, digest) {} }
            return digest.hex()
        }
    }
    throw PanelModelException("The zip holds no .onnx model")
}

private suspend fun copyLimited(input: InputStream, out: OutputStream, digest: MessageDigest?, onBytes: (Long) -> Unit) {
    val ctx = currentCoroutineContext()
    val buf = ByteArray(64 * 1024)
    var done = 0L
    var lastReport = 0L
    while (true) {
        ctx.ensureActive()
        val n = input.read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
        digest?.update(buf, 0, n)
        done += n
        if (done > MAX_PANEL_MODEL_BYTES) throw PanelModelException("The file is too large for a model")
        if (done - lastReport >= 256 * 1024) {
            lastReport = done
            onBytes(done)
        }
    }
    onBytes(done)
}

private fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(it) }

/** The SHA-256 of a file, lowercase hex. */
fun sha256Of(file: File): String {
    val d = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            d.update(buf, 0, n)
        }
    }
    return d.hex()
}
