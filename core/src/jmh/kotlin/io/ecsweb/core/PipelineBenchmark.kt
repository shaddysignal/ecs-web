package io.ecsweb.core

import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.ecs.system
import io.ecsweb.core.http.HttpHeaders
import io.ecsweb.core.http.HttpMethod
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.RequestProcessor
import kotlinx.coroutines.runBlocking
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State

/**
 * Measures the framework overhead of one request pass — world creation, spawn,
 * all 8 phases, query per system, command application, response read-back
 * (ADR 0017). Transport (Netty) is deliberately out of the picture: this is
 * the cost the ECS *adds* to a request.
 */
@State(Scope.Benchmark)
open class PipelineBenchmark {

    private lateinit var singleSystem: RequestProcessor
    private lateinit var eightSystems: RequestProcessor
    private lateinit var functionSystem: RequestProcessor
    private lateinit var request: HttpRequestComponent

    private class Responder(
        override val phase: ExecutionPhase,
        override val priority: Int = 0,
        private val respond: Boolean = true,
    ) : System {
        override val filter = EntityFilter(with = setOf(HttpRequestComponent::class))

        override suspend fun execute(context: SystemContext) {
            if (!respond) return
            for (entity in context.entities) {
                context.commands.attach(entity, HttpResponseComponent(body = "ok"))
            }
        }
    }

    @Setup
    fun setup() {
        singleSystem = RequestProcessor(
            SystemPipeline().apply { register(Responder(ExecutionPhase.RESPONSE)) }
        )
        eightSystems = RequestProcessor(
            SystemPipeline().apply {
                ExecutionPhase.entries.forEach { phase ->
                    register(Responder(phase, respond = phase == ExecutionPhase.RESPONSE))
                }
            }
        )
        // The same work as singleSystem, written with the system<A> builder
        // (ADR 0049) — the pair measures what the builder costs per request.
        functionSystem = RequestProcessor(
            SystemPipeline().apply {
                register(
                    system<HttpRequestComponent>(ExecutionPhase.RESPONSE) {
                        attach(HttpResponseComponent(body = "ok"))
                    },
                )
            },
        )
        request = HttpRequestComponent(
            method = HttpMethod.GET,
            uri = "/bench?name=jmh",
            path = "/bench",
            queryParams = mapOf("name" to listOf("jmh")),
            headers = HttpHeaders.EMPTY,
            body = "",
        )
    }

    @Benchmark
    open fun oneSystem(): HttpResponseComponent = runBlocking { singleSystem.process(request) }

    @Benchmark
    open fun oneFunctionSystem(): HttpResponseComponent = runBlocking { functionSystem.process(request) }

    @Benchmark
    open fun oneSystemPerPhase(): HttpResponseComponent = runBlocking { eightSystems.process(request) }
}
