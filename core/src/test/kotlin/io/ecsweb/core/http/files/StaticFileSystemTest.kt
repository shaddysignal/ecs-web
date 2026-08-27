package io.ecsweb.core.http.files

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.RequestProcessor
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import io.ecsweb.core.http.testRequest
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

internal class StaticFileSystemTest {

    private val root: Path = Files.createTempDirectory("static-test")
    private val outside: Path = Files.createTempDirectory("static-outside")

    private fun processor(maxFileSize: Long = StaticFileSystem.DEFAULT_MAX_FILE_SIZE): RequestProcessor {
        val pipeline = SystemPipeline().apply {
            register(RouterSystem(routes { get("/static/*") { StaticFileRequest(it.remainingPath) } }))
            register(StaticFileSystem(root, maxFileSize))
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
    fun `serves a file with its content type`() = runBlocking {
        root.resolve("css").createDirectories()
        root.resolve("css/app.css").writeText("body{}")

        val response = processor().process(testRequest("/static/css/app.css"))

        assertEquals(HttpStatus.OK, response.status)
        assertEquals("text/css", response.contentType)
        assertEquals("body{}", response.bodyText)
    }

    @Test
    fun `unknown extension falls back to octet-stream`() = runBlocking {
        root.resolve("blob.weird").writeBytes(byteArrayOf(1, 2, 3))

        val response = processor().process(testRequest("/static/blob.weird"))

        assertEquals("application/octet-stream", response.contentType)
        assertEquals(3, response.body.size)
    }

    @Test
    fun `missing file is 404`() = runBlocking {
        val response = processor().process(testRequest("/static/nope.txt"))

        assertEquals(HttpStatus.NOT_FOUND, response.status)
    }

    @Test
    fun `dot-dot traversal answers 404, not the file`() = runBlocking {
        outside.resolve("secret.txt").writeText("secret")

        val relative = root.relativize(outside).toString() // e.g. ../static-outside123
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

    @Test
    fun `a file above the size cap answers 404`() = runBlocking {
        root.resolve("big.txt").writeText("x".repeat(64))

        val response = processor(maxFileSize = 16).process(testRequest("/static/big.txt"))

        assertEquals(HttpStatus.NOT_FOUND, response.status)
    }
}
