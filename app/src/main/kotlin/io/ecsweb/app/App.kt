package io.ecsweb.app

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpServer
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
        group("/api") {
            get("/greet/{name}") { ApiGreetRequest(it.param("name") ?: "World") }
            post("/greet") { CreateGreeting }
        }
    }

    val pipeline = SystemPipeline().apply {
        register(RouterSystem(appRoutes))
        register(GreetingSystem())
        register(ApiGreetingSystem())
        register(CreateGreetingSystem())
        register(HealthSystem())
        register(ErrorRenderingSystem())
        register(NotFoundSystem())
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
