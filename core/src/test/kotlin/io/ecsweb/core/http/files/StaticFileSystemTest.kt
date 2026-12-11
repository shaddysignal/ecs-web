package io.ecsweb.core.http.files

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpHeaders
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.RequestProcessor
import io.ecsweb.core.http.ResponseBody
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import io.ecsweb.core.http.testRequest
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull

internal class StaticFileSystemTest {

    private val root: Path = Files.createTempDirectory("static-test")
    private val outside: Path = Files.createTempDirectory("static-outside")

    private fun processor(): RequestProcessor {
        val pipeline = SystemPipeline().apply {
            register(RouterSystem(routes { get("/static/*") { StaticFileRequest(it.remainingPath) } }))
            register(StaticFileSystem(root))
            register(ErrorRenderingSystem())
            register(NotFoundSystem())
        }
        return RequestProcessor(pipeline)
    }

    @AfterTest
    fun cleanup() {
        outside.toFile().deleteRecursively()
        root.toFile().deleteRecursively()
    }

    @Test
    fun `serves a file as a streamed FileBody with content type and cache headers`() = runBlocking {
        root.resolve("css").createDirectories()
        root.resolve("css/app.css").writeText("body{}")

        val response = processor().process(testRequest("/static/css/app.css"))

        assertEquals(HttpStatus.OK, response.status)
        assertEquals("text/css", response.contentType)
        val body = assertIs<ResponseBody.FileBody>(response.body, "files must stream, not load")
        assertEquals(6, body.sizeBytes)
        assertNotNull(response.headers["etag"])
        assertNotNull(response.headers["last-modified"])
    }

    @Test
    fun `matching if-none-match answers 304 with no body`() = runBlocking {
        root.resolve("a.txt").writeText("hello")
        val processor = processor()

        val first = processor.process(testRequest("/static/a.txt"))
        val etag = assertNotNull(first.headers["etag"])

        val second = processor.process(
            testRequest("/static/a.txt", headers = HttpHeaders.of("If-None-Match" to etag)),
        )

        assertEquals(HttpStatus.NOT_MODIFIED, second.status)
        assertEquals(0, second.body.sizeBytes)
        assertEquals(etag, second.headers["etag"], "304 must repeat the validator")
    }

    @Test
    fun `stale if-none-match serves the file again`() = runBlocking {
        root.resolve("a.txt").writeText("hello")

        val response = processor().process(
            testRequest("/static/a.txt", headers = HttpHeaders.of("If-None-Match" to "\"old\"")),
        )

        assertEquals(HttpStatus.OK, response.status)
        assertIs<ResponseBody.FileBody>(response.body)
    }

    @Test
    fun `legacy rfc-850 if-modified-since dates are honored (ADR 0047)`() = runBlocking {
        root.resolve("a.txt").writeText("hello")
        val mtime = java.nio.file.Files.getLastModifiedTime(root.resolve("a.txt")).toMillis()
        // RFC 850 format ("Sunday, 06-Nov-94 08:49:37 GMT") — RFC 9110 requires
        // accepting it; the pre-v0.9 java.time parser silently rejected it.
        val rfc850 = java.text.SimpleDateFormat("EEEE, dd-MMM-yy HH:mm:ss 'GMT'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }
            .format(java.util.Date(mtime + 2_000))

        val response = processor().process(
            testRequest("/static/a.txt", headers = HttpHeaders.of("If-Modified-Since" to rfc850)),
        )

        assertEquals(HttpStatus.NOT_MODIFIED, response.status, "legacy date formats must revalidate")
    }

    @Test
    fun `if-modified-since after mtime answers 304`() = runBlocking {
        root.resolve("a.txt").writeText("hello")
        val first = processor().process(testRequest("/static/a.txt"))
        val lastModified = assertNotNull(first.headers["last-modified"])

        val second = processor().process(
            testRequest("/static/a.txt", headers = HttpHeaders.of("If-Modified-Since" to lastModified)),
        )

        assertEquals(HttpStatus.NOT_MODIFIED, second.status)
    }

    @Test
    fun `unknown extension falls back to octet-stream`() = runBlocking {
        root.resolve("blob.weird").writeText("abc")

        val response = processor().process(testRequest("/static/blob.weird"))

        assertEquals("application/octet-stream", response.contentType)
        assertEquals(3, response.body.sizeBytes)
    }

    @Test
    fun `missing file is 404`() = runBlocking {
        val response = processor().process(testRequest("/static/nope.txt"))

        assertEquals(HttpStatus.NOT_FOUND, response.status)
    }

    @Test
    fun `dot-dot traversal answers 404, not the file`() = runBlocking {
        outside.resolve("secret.txt").writeText("secret")

        val relative = root.relativize(outside).toString()
        val response = processor().process(testRequest("/static/$relative/secret.txt"))

        assertEquals(HttpStatus.NOT_FOUND, response.status, "traversal must not leak, and not 403 either")
    }

    @Test
    fun `a symlink pointing outside the root answers 404`() = runBlocking {
        outside.resolve("secret.txt").writeText("secret")
        Files.createSymbolicLink(root.resolve("link.txt"), outside.resolve("secret.txt"))

        val response = processor().process(testRequest("/static/link.txt"))

        assertEquals(HttpStatus.NOT_FOUND, response.status, "normalize() alone would have served this")
    }
}
