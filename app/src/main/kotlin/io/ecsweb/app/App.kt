package io.ecsweb.app

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.metrics.MetricsEndpointSystem
import io.ecsweb.core.http.metrics.MetricsRecordingSystem
import io.ecsweb.core.http.metrics.MetricsRegistry
import io.ecsweb.core.http.metrics.MetricsRequest
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes

private const val PORT = 8080

fun main() {
    // Routes translate URLs into typed components; the systems below never see a URL.
    val appRoutes = routes {
        get("/greet") { GreetRequest("World") }
        get("/greet/{name}") { GreetRequest(it.param("name") ?: "World") }
        get("/health") { HealthRequest }
        get("/metrics") { MetricsRequest }
        group("/api") {
            get("/greet/{name}") { ApiGreetRequest(it.param("name") ?: "World") }
            post("/greet") { CreateGreeting }
        }
    }

    val metrics = MetricsRegistry()
    val pipeline = SystemPipeline().apply {
        register(RouterSystem(appRoutes))
        register(GreetingSystem())
        register(ApiGreetingSystem())
        register(CreateGreetingSystem())
        register(HealthSystem())
        register(MetricsEndpointSystem(metrics))
        register(ErrorRenderingSystem())
        register(NotFoundSystem())
        register(MetricsRecordingSystem(metrics))
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
