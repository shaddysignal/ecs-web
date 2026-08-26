package io.ecsweb.app

import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.HttpMethod
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.Route
import io.ecsweb.core.http.routing.RouterSystem

private const val PORT = 8080

fun main() {
    // Routes translate URLs into typed components; the systems below never see a URL.
    val routes = listOf(
        Route(HttpMethod.GET, "/greet") { GreetRequest("World") },
        Route(HttpMethod.GET, "/greet/{name}") { GreetRequest(it.param("name") ?: "World") },
        Route(HttpMethod.GET, "/api/greet/{name}") { ApiGreetRequest(it.param("name") ?: "World") },
        Route(HttpMethod.GET, "/health") { HealthRequest },
    )

    val pipeline = SystemPipeline().apply {
        register(RouterSystem(routes))
        register(GreetingSystem())
        register(ApiGreetingSystem())
        register(HealthSystem())
        register(NotFoundSystem())
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
