package io.ecsweb.app

import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.auth.AuthRequired
import io.ecsweb.core.http.cors.CorsPolicy
import io.ecsweb.core.http.files.StaticFileRequest
import io.ecsweb.core.http.files.StaticFileSystem
import io.ecsweb.core.http.metrics.MetricsEndpointSystem
import io.ecsweb.core.http.metrics.MetricsRegistry
import io.ecsweb.core.http.metrics.MetricsRequest
import io.ecsweb.core.http.preset.standardPipeline
import io.ecsweb.core.http.session.InMemorySessionStore
import java.nio.file.Path
import kotlin.io.path.isDirectory

private const val PORT = 8080

fun main() {
    // Depends on the working directory (gradle :app:run vs an installed dist).
    val staticRoot = sequenceOf(Path.of("app/public"), Path.of("public"))
        .firstOrNull { it.isDirectory() }
    val metricsRegistry = MetricsRegistry()
    val sessionStore = InMemorySessionStore()

    // The preset (ADR 0045) with every optional default switched on; what is
    // left to write is this app's own routes and systems.
    val pipeline = standardPipeline {
        cors = CorsPolicy.allowAll() // demo policy; real apps enumerate origins
        negotiation = true // JSON or HTML per request, errors included
        sessions = sessionStore // session lookup plus the AuthRequired guard
        metrics = metricsRegistry

        // Routes translate URLs into typed components; the systems below never see a URL.
        routes {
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
        systems(
            loginSystem(sessionStore),
            meSystem(),
            logoutSystem(sessionStore),
            greetingSystem(),
            createGreetingSystem(),
            healthSystem(),
            MetricsEndpointSystem(metricsRegistry),
            // Renderers: result components become responses per negotiated format.
            greetingJsonRenderer(),
            greetingHtmlRenderer(),
        )
        if (staticRoot != null) systems(StaticFileSystem(staticRoot))
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
