package io.ecsweb.examples.site

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.ErrorRenderers
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpHeaders
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.render.htmlEscape
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

data class Note(val id: Long, val text: String)

data object HomePage : Component
data object NewNoteForm : Component
data object CreateNote : Component

// Audit note (F-H1): "templates" are hand-rolled Kotlin string builders —
// no layout/partial machinery exists. Functions work, but every interpolation
// is one forgotten htmlEscape away from XSS.
private fun page(title: String, body: String): String = """
    <!doctype html>
    <html lang="en">
    <head><meta charset="utf-8"><title>${htmlEscape(title)}</title>
    <style>body{font-family:system-ui;max-width:38rem;margin:3rem auto;line-height:1.5}</style>
    </head>
    <body><h1>${htmlEscape(title)}</h1>$body</body>
    </html>
""".trimIndent()

private fun htmlResponse(title: String, body: String) = HttpResponseComponent(
    contentType = "text/html; charset=utf-8",
    body = page(title, body),
)

// Audit note (F-H2): no redirect helper — every POST/redirect/GET flow
// hand-builds a 302 with a Location header.
private fun redirect(location: String) = HttpResponseComponent(
    status = HttpStatus.FOUND,
    headers = HttpHeaders.of("Location" to location),
)

class HomeSystem(private val notes: List<Note>) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(HomePage::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val items = notes.joinToString("") { "<li>${htmlEscape(it.text)}</li>" }
            val body = "<ul>$items</ul><p><a href=\"/notes/new\">Add a note</a></p>"
            context.commands.attach(entity, htmlResponse("Notes", body))
        }
    }
}

class NewNoteFormSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(NewNoteForm::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val body = """
                <form method="post" action="/notes">
                <input name="text" placeholder="Note text" autofocus>
                <button type="submit">Save</button>
                </form>
            """.trimIndent()
            context.commands.attach(entity, htmlResponse("New note", body))
        }
    }
}

class CreateNoteSystem(
    private val notes: CopyOnWriteArrayList<Note>,
    private val ids: AtomicLong,
) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(CreateNote::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val text = request.formParam("text")
            val outcome = if (text.isNullOrBlank()) {
                ErrorComponent(HttpStatus.BAD_REQUEST, "Note text is required")
            } else {
                notes += Note(ids.incrementAndGet(), text)
                redirect("/")
            }
            context.commands.attach(entity, outcome)
        }
    }
}

private const val PORT = 8082

fun main() {
    val notes = CopyOnWriteArrayList<Note>()
    val ids = AtomicLong()
    // Audit note (F-T1 again): the wiring block, hand-repeated.
    val pipeline = SystemPipeline().apply {
        register(
            RouterSystem(
                routes {
                    get("/") { HomePage }
                    get("/notes/new") { NewNoteForm }
                    post("/notes") { CreateNote }
                },
            ),
        )
        register(HomeSystem(notes))
        register(NewNoteFormSystem())
        register(CreateNoteSystem(notes, ids))
        // An HTML site wants HTML errors — remembering to swap the renderer
        // is on the app (audit note F-H3).
        register(ErrorRenderingSystem(renderer = ErrorRenderers.HTML))
        register(NotFoundSystem())
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
