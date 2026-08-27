package io.ecsweb.core.http.files

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Route payload for static serving; built from the wildcard remainder of a
 * trailing-star route: `get("/static/" + "*") { StaticFileRequest(it.remainingPath) }`
 * (star spelled apart — Kotlin block comments nest, see ADR 0018).
 */
data class StaticFileRequest(val relativePath: String) : Component

/**
 * Serves files under [root] (ADR 0029). Misses produce an [ErrorComponent] —
 * pair with `ErrorRenderingSystem` (or the app's own renderer).
 *
 * Traversal defense is layered: the normalized resolve must stay under root
 * (catches `..`), and the *real* path (symlinks resolved) must too (catches
 * a symlink inside root pointing out). Both failures answer plain 404 —
 * never confirm to a prober that a defense fired.
 *
 * File IO runs on [Dispatchers.IO]: `Files.readAllBytes` blocks its thread,
 * and blocking belongs on the elastic IO pool, not the sized Default pool
 * the pipeline runs on.
 */
class StaticFileSystem(
    root: Path,
    private val maxFileSizeBytes: Long = DEFAULT_MAX_FILE_SIZE,
    override val priority: Int = 0,
) : System {

    private val root = root.toAbsolutePath().normalize()

    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val filter = EntityFilter(with = setOf(StaticFileRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<StaticFileRequest>(entity) ?: continue
            context.commands.attach(entity, serve(request.relativePath))
        }
    }

    private suspend fun serve(relativePath: String): Component {
        val resolved = root.resolve(relativePath).normalize()
        if (!resolved.startsWith(root)) return notFound(relativePath)

        return withContext(Dispatchers.IO) { readFile(resolved, relativePath) }
    }

    private fun readFile(resolved: Path, relativePath: String): Component = try {
        val realRoot = root.toRealPath()
        val real = resolved.toRealPath() // throws NoSuchFileException for absent files
        when {
            !real.startsWith(realRoot) -> notFound(relativePath) // symlink escape
            !Files.isRegularFile(real) -> notFound(relativePath)
            Files.size(real) > maxFileSizeBytes -> {
                logger.warn("Refusing {}: {} bytes exceeds the {} byte cap", real, Files.size(real), maxFileSizeBytes)
                notFound(relativePath)
            }
            else -> HttpResponseComponent(contentType = contentTypeFor(real), body = Files.readAllBytes(real))
        }
    } catch (e: IOException) {
        logger.debug("Static miss for '{}': {}", relativePath, e.toString())
        notFound(relativePath)
    }

    private fun notFound(relativePath: String) =
        ErrorComponent(HttpStatus.NOT_FOUND, "No such file: $relativePath")

    private fun contentTypeFor(path: Path): String =
        CONTENT_TYPES[path.fileName.toString().substringAfterLast('.', "").lowercase()]
            ?: "application/octet-stream"

    companion object {
        /** Whole files are read into memory until streaming lands (ROADMAP v0.5). */
        const val DEFAULT_MAX_FILE_SIZE: Long = 16L * 1024 * 1024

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
