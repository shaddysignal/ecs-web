package io.ecsweb.core.http

import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

internal class TimeoutTest {

    private fun slowSystem(delayMillis: Long) = object : System {
        override val phase = ExecutionPhase.BUSINESS_LOGIC
        override val priority = 0
        override suspend fun execute(context: SystemContext) = delay(delayMillis)
    }

    @Test
    fun `a request exceeding the deadline answers 503`() = runBlocking {
        val pipeline = SystemPipeline().apply { register(slowSystem(delayMillis = 5_000)) }
        val processor = RequestProcessor(pipeline, requestTimeout = 100.milliseconds)

        val response = processor.process(testRequest("/slow"))

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.status)
    }

    @Test
    fun `a request within the deadline is unaffected`() = runBlocking {
        val pipeline = SystemPipeline().apply {
            register(slowSystem(delayMillis = 10))
            register(EchoSystem())
        }
        val processor = RequestProcessor(pipeline, requestTimeout = 5_000.milliseconds)

        val response = processor.process(testRequest("/ok"))

        assertEquals(HttpStatus.OK, response.status)
    }
}
