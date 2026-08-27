package io.ecsweb.core.http.render

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.HttpHeaders
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.RequestProcessor
import io.ecsweb.core.http.testRequest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

private data class Result(val value: String) : Component

private class Compute : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override suspend fun execute(context: SystemContext) {
        context.entities.forEach { context.commands.attach(it, Result("v")) }
    }
}

private class Renderer(
    marker: kotlin.reflect.KClass<out Component>,
    private val contentType: String,
) : System {
    override val phase = ExecutionPhase.RESPONSE
    override val priority = 0
    override val filter = EntityFilter(with = setOf(Result::class, marker))
    override suspend fun execute(context: SystemContext) {
        context.entities.forEach {
            context.commands.attach(it, HttpResponseComponent(contentType = contentType, body = "x"))
        }
    }
}

internal class FormatNegotiationTest {

    private fun processor(default: ResponseFormat = ResponseFormat.JSON): RequestProcessor {
        val pipeline = SystemPipeline().apply {
            register(FormatNegotiationSystem(defaultFormat = default))
            register(Compute())
            register(Renderer(JsonRequested::class, "application/json"))
            register(Renderer(HtmlRequested::class, "text/html"))
        }
        return RequestProcessor(pipeline)
    }

    @Test
    fun `default format applies when nothing is requested`() = runBlocking {
        val response = processor().process(testRequest("/x"))
        assertEquals("application/json", response.contentType)
    }

    @Test
    fun `query parameter selects the format`() = runBlocking {
        val response = processor().process(testRequest("/x?format=html"))
        assertEquals("text/html", response.contentType)
    }

    @Test
    fun `cookie selects the format`() = runBlocking {
        val response = processor().process(
            testRequest("/x", headers = HttpHeaders.of("Cookie" to "theme=dark; format=html")),
        )
        assertEquals("text/html", response.contentType)
    }

    @Test
    fun `accept header selects the format`() = runBlocking {
        val response = processor().process(
            testRequest("/x", headers = HttpHeaders.of("Accept" to "text/html,application/xhtml+xml")),
        )
        assertEquals("text/html", response.contentType)
    }

    @Test
    fun `query parameter beats cookie and accept`() = runBlocking {
        val response = processor().process(
            testRequest(
                "/x?format=json",
                headers = HttpHeaders.of("Cookie" to "format=html", "Accept" to "text/html"),
            ),
        )
        assertEquals("application/json", response.contentType)
    }

    @Test
    fun `htmlEscape neutralizes markup`() {
        val escaped = htmlEscape("""<script>a&b's "q"</script>""")
        assertEquals("&lt;script&gt;a&amp;b&#39;s &quot;q&quot;&lt;/script&gt;", escaped)
    }
}
