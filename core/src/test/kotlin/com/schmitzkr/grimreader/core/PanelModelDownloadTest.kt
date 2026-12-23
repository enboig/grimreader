package com.schmitzkr.grimreader.core

import com.schmitzkr.grimreader.core.panels.PanelModel
import com.schmitzkr.grimreader.core.panels.PanelModelException
import com.schmitzkr.grimreader.core.panels.PanelPackaging
import com.schmitzkr.grimreader.core.panels.downloadPanelModel
import com.schmitzkr.grimreader.core.panels.sha256Of
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PanelModelDownloadTest {
    private val server = MockWebServer()
    private val client = OkHttpClient()
    private lateinit var dir: File
    private val bytes = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    @Before fun setUp() {
        server.start()
        dir = Files.createTempDirectory("panel-models").toFile()
    }

    @After fun tearDown() {
        server.shutdown()
        dir.deleteRecursively()
    }

    private fun model(path: String, packaging: PanelPackaging = PanelPackaging.ONNX, sha: String? = hash) =
        PanelModel(id = "m", name = "m", description = "", url = server.url(path).toString(), packaging = packaging, sha256 = sha, inputSize = 576)

    private fun zipOf(vararg entries: Pair<String, ByteArray>): Buffer {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z -> for ((name, data) in entries) { z.putNextEntry(ZipEntry(name)); z.write(data); z.closeEntry() } }
        return Buffer().write(out.toByteArray())
    }

    @Test fun `a raw model is checked and put in place`() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val dest = File(dir, "panel-models/m.onnx")
        var last = 0L
        downloadPanelModel(client, model("/m.onnx"), dest, requireHttps = false) { done, _ -> last = done }
        assertArrayEquals(bytes, dest.readBytes())
        assertEquals(bytes.size.toLong(), last)
        assertEquals(hash, sha256Of(dest))
        assertEquals(listOf("m.onnx"), dest.parentFile.list()!!.toList())
    }

    @Test fun `a zipped model is unpacked from its onnx entry`() = runBlocking {
        server.enqueue(MockResponse().setBody(zipOf("README.txt" to "hi".toByteArray(), "nested/model.onnx" to bytes)))
        val dest = File(dir, "m.onnx")
        downloadPanelModel(client, model("/m.onnx.zip", PanelPackaging.ZIP), dest, requireHttps = false)
        assertArrayEquals(bytes, dest.readBytes())
        assertEquals(listOf("m.onnx"), dir.list()!!.toList())
    }

    @Test fun `a file that does not match its checksum is thrown away`() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val dest = File(dir, "m.onnx")
        try {
            downloadPanelModel(client, model("/m.onnx", sha = "0".repeat(64)), dest, requireHttps = false)
            fail("expected a checksum mismatch")
        } catch (e: PanelModelException) {
            assertTrue(e.message!!.contains("checksum"))
        }
        assertFalse(dest.exists())
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun `a model without a checksum is kept as it came`() = runBlocking {
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        val dest = File(dir, "m.onnx")
        downloadPanelModel(client, model("/m.onnx", sha = null), dest, requireHttps = false)
        assertTrue(dest.exists())
    }

    @Test fun `a zip without a model and a failed request both leave nothing`() = runBlocking {
        server.enqueue(MockResponse().setBody(zipOf("a.txt" to bytes)))
        server.enqueue(MockResponse().setResponseCode(404))
        val dest = File(dir, "m.onnx")
        for (m in listOf(model("/a.zip", PanelPackaging.ZIP), model("/missing.onnx"))) {
            try {
                downloadPanelModel(client, m, dest, requireHttps = false)
                fail("expected a failure")
            } catch (e: PanelModelException) {
                // expected
            }
        }
        assertTrue(dir.list()!!.isEmpty())
    }

    @Test fun `plain http is refused unless allowed`() = runBlocking {
        try {
            downloadPanelModel(client, model("/m.onnx"), File(dir, "m.onnx"))
            fail("expected http to be refused")
        } catch (e: PanelModelException) {
            assertEquals(0, server.requestCount)
        }
    }
}
