package io.ecsweb.app

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.files.StaticFileRequest
import io.ecsweb.core.http.files.StaticFileSystem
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
        group("/api") {
            get("/greet/{name}") { ApiGreetRequest(it.param("name") ?: "World") }
            post("/greet") { CreateGreeting }
        }
        // The DSL is plain Kotlin — routes can be conditional data.
        if (staticRoot != null) {
            get("/static/*") { StaticFileRequest(it.remainingPath) }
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
        staticRoot?.let { register(StaticFileSystem(it)) }
        register(ErrorRenderingSystem())
        register(NotFoundSystem())
        register(MetricsRecordingSystem(metrics))
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
