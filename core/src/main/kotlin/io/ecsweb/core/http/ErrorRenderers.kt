package io.ecsweb.core.http

import io.ecsweb.core.http.render.htmlEscape
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Turns an [ErrorComponent] into a response (ADR 0035). A strategy handed to
 * [ErrorRenderingSystem] at construction — behavior stays in the system
 * layer, so this does *not* repeat the render-lambda-on-the-component design
 * ADR 0034 rejected (that one put behavior inside data; this parameterizes a
 * system, like `StaticFileSystem(root)`).
 */
fun interface ErrorRenderer {
    fun render(error: ErrorComponent): HttpResponseComponent
}

/** Framework-provided renderers — parts on a shelf; registration stays the app's act. */
object ErrorRenderers {

    val JSON: ErrorRenderer = ErrorRenderer { error ->
        val body = buildJsonObject {
            put("status", error.status.code)
            put("message", error.message)
        }
        HttpResponseComponent(
            status = error.status,
            contentType = JSON_CONTENT_TYPE,
            body = Json.encodeToString<JsonObject>(body),
            headers = error.headers, // e.g. Allow on 405 (ADR 0038)
        )
    }

    val HTML: ErrorRenderer = ErrorRenderer { error ->
        HttpResponseComponent(
            status = error.status,
            contentType = "text/html; charset=utf-8",
            // Escaped: error messages routinely embed request input (paths,
            // params) — unescaped they'd be reflected XSS (ADR 0035).
            body = "<!doctype html><html><body><h1>${error.status.code}</h1>" +
                "<p>${htmlEscape(error.message)}</p></body></html>\n",
            headers = error.headers,
        )
    }
}
