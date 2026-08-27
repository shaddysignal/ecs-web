package io.ecsweb.examples.site

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.ErrorRenderers
import io.ecsweb.core.http.htmlResponse
import io.ecsweb.core.http.preset.standardPipeline
import io.ecsweb.core.http.redirect
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.render.htmlEscape
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

data class Note(val id: Long, val text: String)

data object HomePage : Component
data object NewNoteForm : Component
data object CreateNote : Component

// Audit note (F-H1, still open): "templates" are hand-rolled Kotlin string
// builders — an escape-by-default html builder remains future work.
private fun page(title: String, body: String): String = """
    <!doctype html>
    <html lang="en">
    <head><meta charset="utf-8"><title>${htmlEscape(title)}</title>
    <style>body{font-family:system-ui;max-width:38rem;margin:3rem auto;line-height:1.5}</style>
    </head>
    <body><h1>${htmlEscape(title)}</h1>$body</body>
    </html>
""".trimIndent()

// v0.9: htmlResponse/redirect are framework helpers now (was F-H2).
private fun pageResponse(title: String, body: String) = htmlResponse(page(title, body))

class HomeSystem(private val notes: List<Note>) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(HomePage::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val items = notes.joinToString("") { "<li>${htmlEscape(it.text)}</li>" }
            val body = "<ul>$items</ul><p><a href=\"/notes/new\">Add a note</a></p>"
            context.commands.attach(entity, pageResponse("Notes", body))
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
            context.commands.attach(entity, pageResponse("New note", body))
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
    // v0.9: preset with one targeted knob (was F-T1/F-H3) — an HTML site is
    // the errorRenderer assignment, not a re-recited pipeline.
    val pipeline = standardPipeline {
        errorRenderer = ErrorRenderers.HTML
        routes {
            get("/") { HomePage }
            get("/notes/new") { NewNoteForm }
            post("/notes") { CreateNote }
        }
        systems(HomeSystem(notes), NewNoteFormSystem(), CreateNoteSystem(notes, ids))
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
