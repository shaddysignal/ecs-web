package io.ecsweb.core.http

import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val JSON_CONTENT_TYPE: String = "application/json; charset=utf-8"

/**
 * Decodes the request body as [T]. Throws on malformed input — prefer
 * [jsonBodyOrNull] in systems, pairing null with an [ErrorComponent] so the
 * client gets a 400 instead of the pipeline failing with a 500 (ADR 0022).
 */
inline fun <reified T> HttpRequestComponent.jsonBody(): T = Json.decodeFromString(bodyText)

/** Decodes the request body as [T], or null when the body isn't valid [T]. */
inline fun <reified T> HttpRequestComponent.jsonBodyOrNull(): T? = try {
    Json.decodeFromString<T>(bodyText)
} catch (@Suppress("SwallowedException") e: SerializationException) {
    null // the null IS the signal; the caller decides how to answer the client
} catch (@Suppress("SwallowedException") e: IllegalArgumentException) {
    null // thrown when the JSON is valid but not a valid T
}

/**
 * Builds an [HttpResponseComponent] with [value] serialized as JSON (ADR 0019).
 * Inline + reified so the serializer is resolved at the call site — which is
 * why the serialization runtime is an `api` dependency of this module.
 */
inline fun <reified T> jsonResponse(
    value: T,
    status: HttpStatus = HttpStatus.OK,
): HttpResponseComponent = HttpResponseComponent(status, JSON_CONTENT_TYPE, Json.encodeToString(value))
