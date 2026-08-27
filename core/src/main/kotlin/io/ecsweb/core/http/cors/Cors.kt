package io.ecsweb.core.http.cors

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.HttpHeaders
import io.ecsweb.core.http.HttpMethod
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus

/**
 * Cross-origin policy (ADR 0039). `allowedOrigins` holds exact origins
 * (`https://app.example.com`) or the wildcard `"*"`.
 */
data class CorsPolicy(
    val allowedOrigins: Set<String>,
    val allowedMethods: Set<HttpMethod> = setOf(
        HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT, HttpMethod.DELETE, HttpMethod.PATCH,
    ),
    val allowedHeaders: Set<String> = setOf("Content-Type", "Authorization", "X-Request-Id"),
    val allowCredentials: Boolean = false,
    val maxAgeSeconds: Long = 3_600,
) {
    init {
        // The fetch spec forbids the combination; browsers reject it anyway —
        // failing at construction beats silently broken credentialed requests.
        require(!(allowCredentials && WILDCARD in allowedOrigins)) {
            "allowCredentials cannot be combined with the wildcard origin"
        }
    }

    companion object {
        const val WILDCARD = "*"

        fun allowAll(): CorsPolicy = CorsPolicy(setOf(WILDCARD))
    }
}

/**
 * CORS headers the transport must add to whatever response the pipeline
 * produces — carried as data because the response doesn't exist yet when
 * the CORS decision is made (ADR 0039). Merged by [RequestProcessor]
 * *after* the pipeline, so even error and 304 responses carry them.
 */
data class CorsHeadersComponent(val headers: HttpHeaders) : Component

/**
 * PRE_ROUTING CORS enforcement (ADR 0039):
 *
 * - A **preflight** (OPTIONS + `Access-Control-Request-Method`) from an
 *   allowed origin is answered directly with 204 + the grant headers —
 *   the router yields to already-answered entities.
 * - A **simple request** from an allowed origin gets a
 *   [CorsHeadersComponent] merged into its eventual response.
 * - A disallowed origin gets *no CORS headers at all* — the browser blocks
 *   it; the server neither errors nor confirms the policy's shape.
 */
class CorsSystem(
    private val policy: CorsPolicy,
    override val priority: Int = 0,
) : System {
    override val phase = ExecutionPhase.PRE_ROUTING
    override val filter = EntityFilter(with = setOf(HttpRequestComponent::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val outcome = context.world.get<HttpRequestComponent>(entity)?.let(::decide) ?: continue
            context.commands.attach(entity, outcome)
        }
    }

    /** Null = not cross-origin, or origin not allowed (silence, not error). */
    private fun decide(request: HttpRequestComponent): io.ecsweb.core.ecs.Component? {
        val origin = request.headers["origin"] ?: return null
        if (!originAllowed(origin)) return null
        return if (isPreflight(request)) {
            preflightResponse(request, origin)
        } else {
            CorsHeadersComponent(grantHeaders(origin))
        }
    }

    private fun originAllowed(origin: String): Boolean =
        CorsPolicy.WILDCARD in policy.allowedOrigins || origin in policy.allowedOrigins

    private fun isPreflight(request: HttpRequestComponent): Boolean =
        request.method == HttpMethod.OPTIONS &&
            request.headers["access-control-request-method"] != null

    private fun grantHeaders(origin: String): HttpHeaders {
        val echoOrigin = if (CorsPolicy.WILDCARD in policy.allowedOrigins && !policy.allowCredentials) {
            CorsPolicy.WILDCARD
        } else {
            origin
        }
        // Vary: caches must not serve one origin's grant to another.
        return if (policy.allowCredentials) {
            HttpHeaders.of(
                "Access-Control-Allow-Origin" to echoOrigin,
                "Vary" to "Origin",
                "Access-Control-Allow-Credentials" to "true",
            )
        } else {
            HttpHeaders.of("Access-Control-Allow-Origin" to echoOrigin, "Vary" to "Origin")
        }
    }

    private fun preflightResponse(request: HttpRequestComponent, origin: String): HttpResponseComponent {
        val requestedHeaders = request.headers["access-control-request-headers"]
        val preflightExtras = HttpHeaders.of(
            "Access-Control-Allow-Methods" to policy.allowedMethods.joinToString(", ") { it.name },
            "Access-Control-Allow-Headers" to (requestedHeaders ?: policy.allowedHeaders.joinToString(", ")),
            "Access-Control-Max-Age" to policy.maxAgeSeconds.toString(),
        )
        return HttpResponseComponent(
            status = HttpStatus.NO_CONTENT,
            headers = grantHeaders(origin) + preflightExtras,
        )
    }
}
