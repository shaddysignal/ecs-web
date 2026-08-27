package io.ecsweb.app

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.ErrorRenderers
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.cors.CorsPolicy
import io.ecsweb.core.http.cors.CorsSystem
import io.ecsweb.core.http.files.StaticFileRequest
import io.ecsweb.core.http.files.StaticFileSystem
import io.ecsweb.core.http.auth.AuthGuardSystem
import io.ecsweb.core.http.auth.AuthRequired
import io.ecsweb.core.http.render.FormatNegotiationSystem
import io.ecsweb.core.http.render.HtmlRequested
import io.ecsweb.core.http.session.InMemorySessionStore
import io.ecsweb.core.http.session.SessionSystem
import java.nio.file.Path
import kotlin.io.path.isDirectory
import io.ecsweb.core.http.metrics.MetricsEndpointSystem
import io.ecsweb.core.http.metrics.MetricsRecordingSystem
import io.ecsweb.core.http.metrics.MetricsRegistry
import io.ecsweb.core.http.metrics.MetricsRequest
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes

private const val PORT = 8080

fun main() {
    // Depends on the working directory (gradle :app:run vs an installed dist).
    val staticRoot = sequenceOf(Path.of("app/public"), Path.of("public"))
        .firstOrNull { it.isDirectory() }

    // Routes translate URLs into typed components; the systems below never see a URL.
    val appRoutes = routes {
        get("/greet") { GreetRequest("World") }
        get("/greet/{name}") { GreetRequest(it.param("name") ?: "World") }
        get("/health") { HealthRequest }
        get("/metrics") { MetricsRequest }
        post("/login") { LoginRequest }
        get("/me", AuthRequired) { MeRequest }
        post("/logout", AuthRequired) { LogoutRequest }
        group("/api") {
            post("/greet") { CreateGreeting }
        }
        // The DSL is plain Kotlin — routes can be conditional data.
        if (staticRoot != null) {
            get("/static/*") { StaticFileRequest(it.remainingPath) }
        }
    }

    val metrics = MetricsRegistry()
    val sessions = InMemorySessionStore()
    val pipeline = SystemPipeline().apply {
        register(CorsSystem(CorsPolicy.allowAll())) // demo policy; real apps enumerate origins
        register(FormatNegotiationSystem())
        register(RouterSystem(appRoutes))
        register(SessionSystem(sessions))
        register(AuthGuardSystem())
        register(LoginSystem(sessions))
        register(MeSystem())
        register(LogoutSystem(sessions))
        register(GreetingSystem())
        register(CreateGreetingSystem())
        register(HealthSystem())
        register(MetricsEndpointSystem(metrics))
        staticRoot?.let { register(StaticFileSystem(it)) }
        // Renderers: result components become responses per negotiated format.
        register(GreetingJsonRenderer())
        register(GreetingHtmlRenderer())
        register(ErrorRenderingSystem()) // JSON default
        register(
            ErrorRenderingSystem(       // HTML errors when the client negotiated HTML
                priority = ErrorRenderingSystem.RENDER_LAST + 1_000,
                filter = EntityFilter(with = setOf(ErrorComponent::class, HtmlRequested::class)),
                renderer = ErrorRenderers.HTML,
            ),
        )
        register(NotFoundSystem())
        register(MetricsRecordingSystem(metrics))
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
