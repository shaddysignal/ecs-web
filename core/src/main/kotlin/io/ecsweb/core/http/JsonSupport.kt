package io.ecsweb.core.http

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val JSON_CONTENT_TYPE: String = "application/json; charset=utf-8"

/**
 * Builds an [HttpResponseComponent] with [value] serialized as JSON (ADR 0019).
 * Inline + reified so the serializer is resolved at the call site — which is
 * why the serialization runtime is an `api` dependency of this module.
 */
inline fun <reified T> jsonResponse(
    value: T,
    status: HttpStatus = HttpStatus.OK,
): HttpResponseComponent = HttpResponseComponent(status, JSON_CONTENT_TYPE, Json.encodeToString(value))
