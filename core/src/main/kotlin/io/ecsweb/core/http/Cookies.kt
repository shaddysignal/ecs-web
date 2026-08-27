package io.ecsweb.core.http

import io.ecsweb.core.ecs.Component

/**
 * A cookie to set on the response (ADR 0041). Defaults are the safe ones:
 * `HttpOnly` on (script access is the exception, not the rule), `SameSite=Lax`
 * (the modern browser default, explicit here), path `/`.
 */
data class ResponseCookie(
    val name: String,
    val value: String,
    /** Null = session cookie (dies with the browser); 0 = delete now. */
    val maxAgeSeconds: Long? = null,
    val path: String = "/",
    val domain: String? = null,
    val httpOnly: Boolean = true,
    val secure: Boolean = false,
    val sameSite: SameSite = SameSite.LAX,
) {
    enum class SameSite { STRICT, LAX, NONE }
}

/**
 * Cookies for the response, as data on the entity — the CORS pattern
 * (ADR 0039) again: a cookie-setting system (session refresh, preferences)
 * usually isn't the system that builds the response, and the response may
 * not exist yet. [RequestProcessor] merges these onto the final response
 * post-pipeline, so they survive error renders and 304s.
 *
 * One-component-per-type applies: a single system should own this component
 * per request (in practice: the session layer).
 */
data class ResponseCookiesComponent(val cookies: List<ResponseCookie>) : Component
