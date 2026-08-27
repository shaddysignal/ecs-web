package io.ecsweb.core.http.render

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.HttpRequestComponent

enum class ResponseFormat { JSON, HTML }

/**
 * Format markers (ADR 0036). Filters dispatch on component *types*, never
 * values — so "the client wants HTML" is promoted from a value to a type,
 * and renderers select purely by filter: `with = {SomeResult, HtmlRequested}`.
 * (The same value→type move ADR 0034's route markers made.)
 */
data object JsonRequested : Component

data object HtmlRequested : Component

/**
 * Decides the response format once, early, for everyone (ADR 0036).
 * Precedence: `?format=` query param → `format` cookie → `Accept` header →
 * [defaultFormat]. The marker it attaches is visible from ROUTING onward.
 *
 * Accept handling is deliberately naive (substring, no q-values): full
 * content negotiation is a spec of its own; this covers the browser-vs-API
 * split, which is what the parameter and cookie escape hatches are for.
 */
class FormatNegotiationSystem(
    override val priority: Int = 0,
    private val defaultFormat: ResponseFormat = ResponseFormat.JSON,
) : System {
    override val phase = ExecutionPhase.PRE_ROUTING
    override val filter = EntityFilter(
        with = setOf(HttpRequestComponent::class),
        without = setOf(JsonRequested::class, HtmlRequested::class),
    )

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val marker = when (decide(request)) {
                ResponseFormat.JSON -> JsonRequested
                ResponseFormat.HTML -> HtmlRequested
            }
            context.commands.attach(entity, marker)
        }
    }

    private fun decide(request: HttpRequestComponent): ResponseFormat =
        parse(request.queryParam("format"))
            ?: parse(request.cookie("format"))
            ?: parseAccept(request.headers["accept"])
            ?: defaultFormat

    private fun parse(value: String?): ResponseFormat? = when (value?.lowercase()) {
        "json" -> ResponseFormat.JSON
        "html" -> ResponseFormat.HTML
        else -> null
    }

    private fun parseAccept(accept: String?): ResponseFormat? = when {
        accept == null -> null
        "text/html" in accept -> ResponseFormat.HTML
        "application/json" in accept -> ResponseFormat.JSON
        else -> null
    }
}

/**
 * Minimal HTML entity escaping for text interpolated into markup. Anything
 * echoing request-derived strings into HTML must pass through this —
 * reflected XSS is one unescaped error message away (ADR 0035/0036).
 */
fun htmlEscape(text: String): String = buildString(text.length) {
    for (ch in text) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&#39;")
            else -> append(ch)
        }
    }
}
