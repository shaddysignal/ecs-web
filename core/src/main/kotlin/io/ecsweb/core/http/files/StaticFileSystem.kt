package io.ecsweb.core.http.files

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpHeaders
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.ResponseBody
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Route payload for static serving; built from the wildcard remainder of a
 * trailing-star route: `get("/static/" + "*") { StaticFileRequest(it.remainingPath) }`
 * (star spelled apart — Kotlin block comments nest, see ADR 0018).
 */
data class StaticFileRequest(val relativePath: String) : Component

/**
 * Serves files under [root] (ADR 0029) as streamed [ResponseBody.FileBody]s
 * (ADR 0031) — file bytes never pass through system memory, so there is no
 * size cap any more. Misses produce an [ErrorComponent] — pair with
 * `ErrorRenderingSystem` (or the app's own renderer).
 *
 * Conditional requests (ADR 0032): responses carry `ETag` (size + mtime) and
 * `Last-Modified`; a matching `If-None-Match` — or, absent that,
 * `If-Modified-Since` — answers 304 with no body.
 *
 * Traversal defense is layered: the normalized resolve must stay under root
 * (catches `..`), and the *real* path (symlinks resolved) must too (catches
 * a symlink inside root pointing out). Both failures answer plain 404 —
 * never confirm to a prober that a defense fired.
 *
 * Metadata IO runs on [Dispatchers.IO]: stat calls block, and blocking
 * belongs on the elastic IO pool, not the sized Default pool.
 */
class StaticFileSystem(
    root: Path,
    override val priority: Int = 0,
) : System {

    private val root = root.toAbsolutePath().normalize()

    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val filter = EntityFilter(with = setOf(StaticFileRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val fileRequest = context.world.get<StaticFileRequest>(entity) ?: continue
            val httpRequest = context.world.get<HttpRequestComponent>(entity)
            context.commands.attach(entity, serve(fileRequest.relativePath, httpRequest))
        }
    }

    private suspend fun serve(relativePath: String, request: HttpRequestComponent?): Component {
        val resolved = root.resolve(relativePath).normalize()
        if (!resolved.startsWith(root)) return notFound(relativePath)

        return withContext(Dispatchers.IO) { respond(resolved, relativePath, request) }
    }

    private fun respond(resolved: Path, relativePath: String, request: HttpRequestComponent?): Component = try {
        val realRoot = root.toRealPath()
        val real = resolved.toRealPath() // throws NoSuchFileException for absent files
        when {
            !real.startsWith(realRoot) -> notFound(relativePath) // symlink escape
            !Files.isRegularFile(real) -> notFound(relativePath)
            else -> fileResponse(real, request)
        }
    } catch (e: IOException) {
        logger.debug("Static miss for '{}': {}", relativePath, e.toString())
        notFound(relativePath)
    }

    private fun fileResponse(real: Path, request: HttpRequestComponent?): HttpResponseComponent {
        val attrs = Files.readAttributes(real, BasicFileAttributes::class.java)
        val mtimeMillis = attrs.lastModifiedTime().toMillis()
        val etag = "\"${attrs.size()}-$mtimeMillis\""
        val cacheHeaders = HttpHeaders.of(
            "ETag" to etag,
            "Last-Modified" to RFC_1123.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(mtimeMillis), GMT)),
        )
        return if (notModified(request, etag, mtimeMillis)) {
            // 304: headers only — the client's cached copy is still good.
            HttpResponseComponent(
                status = HttpStatus.NOT_MODIFIED,
                contentType = contentTypeFor(real),
                body = ResponseBody.EMPTY,
                headers = cacheHeaders,
            )
        } else {
            HttpResponseComponent(
                contentType = contentTypeFor(real),
                body = ResponseBody.FileBody(real, attrs.size()),
                headers = cacheHeaders,
            )
        }
    }

    private fun notModified(request: HttpRequestComponent?, etag: String, mtimeMillis: Long): Boolean {
        val ifNoneMatch = request?.headers?.get("if-none-match")
        val ifModifiedSince = request?.headers?.get("if-modified-since")
        return when {
            request == null -> false
            // If-None-Match takes precedence over If-Modified-Since (RFC 9110 §13.1.3).
            ifNoneMatch != null -> ifNoneMatch == etag
            ifModifiedSince == null -> false
            else -> sinceCoversMtime(ifModifiedSince, mtimeMillis)
        }
    }

    private fun sinceCoversMtime(ifModifiedSince: String, mtimeMillis: Long): Boolean = try {
        val sinceMillis = ZonedDateTime.parse(ifModifiedSince, RFC_1123).toInstant().toEpochMilli()
        // HTTP dates have second granularity; compare at that resolution.
        mtimeMillis / MILLIS_PER_SECOND <= sinceMillis / MILLIS_PER_SECOND
    } catch (e: DateTimeParseException) {
        logger.debug("Unparseable If-Modified-Since '{}': {}", ifModifiedSince, e.toString())
        false
    }

    private fun notFound(relativePath: String) =
        ErrorComponent(HttpStatus.NOT_FOUND, "No such file: $relativePath")

    private fun contentTypeFor(path: Path): String =
        CONTENT_TYPES[path.fileName.toString().substringAfterLast('.', "").lowercase()]
            ?: "application/octet-stream"

    companion object {
        private const val MILLIS_PER_SECOND = 1_000L
        private val GMT = ZoneId.of("GMT")
        private val RFC_1123 = DateTimeFormatter.RFC_1123_DATE_TIME

        // Own table over Files.probeContentType: that one is installation-
        // dependent (returns null on minimal containers) — determinism wins.
        private val CONTENT_TYPES = mapOf(
            "html" to "text/html; charset=utf-8",
            "css" to "text/css",
            "js" to "text/javascript",
            "json" to "application/json",
            "txt" to "text/plain; charset=utf-8",
            "svg" to "image/svg+xml",
            "png" to "image/png",
            "jpg" to "image/jpeg",
            "jpeg" to "image/jpeg",
            "gif" to "image/gif",
            "ico" to "image/x-icon",
            "woff2" to "font/woff2",
            "pdf" to "application/pdf",
        )

        private val logger = org.slf4j.LoggerFactory.getLogger(StaticFileSystem::class.java)
    }
}
