package io.ecsweb.app

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.jsonBodyOrNull
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.render.HtmlRequested
import io.ecsweb.core.http.render.JsonRequested
import io.ecsweb.core.http.render.htmlEscape
import kotlinx.serialization.Serializable

/** Attached by the router when a greet route matches — a typed "do X" request. */
data class GreetRequest(val name: String) : Component

/**
 * The computed outcome, as pure domain data (ADR 0036): the business system
 * decides *what* to say, renderer systems decide how it looks.
 */
data class GreetingResult(val greeting: String, val name: String) : Component

@Serializable
data class GreetingDto(val greeting: String, val name: String)

/** Computes only — no rendering, no format knowledge. */
class GreetingSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(GreetRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val greet = context.world.get<GreetRequest>(entity) ?: continue
            context.commands.attach(entity, GreetingResult("Hello", greet.name))
        }
    }
}

/** Renders greeting results for clients that negotiated JSON (ADR 0036). */
class GreetingJsonRenderer : System {
    override val phase = ExecutionPhase.RESPONSE
    override val priority = 0
    override val filter = EntityFilter(with = setOf(GreetingResult::class, JsonRequested::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val result = context.world.get<GreetingResult>(entity) ?: continue
            context.commands.attach(entity, jsonResponse(GreetingDto(result.greeting, result.name)))
        }
    }
}

/** Same result, HTML presentation — selected purely by filter, no branching. */
class GreetingHtmlRenderer : System {
    override val phase = ExecutionPhase.RESPONSE
    override val priority = 0
    override val filter = EntityFilter(with = setOf(GreetingResult::class, HtmlRequested::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val result = context.world.get<GreetingResult>(entity) ?: continue
            val safeName = htmlEscape(result.name) // request-derived → escape (XSS)
            context.commands.attach(
                entity,
                HttpResponseComponent(
                    contentType = "text/html; charset=utf-8",
                    body = "<!doctype html><html><body><h1>${result.greeting}, $safeName!</h1></body></html>\n",
                ),
            )
        }
    }
}

/** Marker for POST /api/greet — the name arrives in the JSON body, not the path. */
data object CreateGreeting : Component

@Serializable
data class CreateGreetingDto(val name: String)

/**
 * The fused style, kept deliberately (ADR 0036: both styles coexist) — an
 * API endpoint with exactly one representation gains nothing from the
 * result/renderer split, so it computes and renders in one system.
 */
class CreateGreetingSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(CreateGreeting::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val outcome = when (val dto = request.jsonBodyOrNull<CreateGreetingDto>()) {
                null -> ErrorComponent(HttpStatus.BAD_REQUEST, """Body must be JSON like {"name":"..."}""")
                else -> jsonResponse(GreetingDto("Hello", dto.name), HttpStatus.CREATED)
            }
            context.commands.attach(entity, outcome)
        }
    }
}
