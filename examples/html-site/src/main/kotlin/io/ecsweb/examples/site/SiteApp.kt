package io.ecsweb.examples.site

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.system
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.ErrorRenderers
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpResponseComponent
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.htmlResponse
import io.ecsweb.core.http.preset.PipelineSlot
import io.ecsweb.core.http.preset.standardPipeline
import io.ecsweb.core.http.redirect
import io.ecsweb.core.http.render.htmlEscape
import io.ecsweb.core.http.routing.RouteMatchComponent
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

fun homeSystem(notes: List<Note>): System =
    system<HomePage>(ExecutionPhase.BUSINESS_LOGIC) {
        val items = notes.joinToString("") { note -> "<li>${htmlEscape(note.text)}</li>" }
        attach(htmlResponse(page("Notes", "<ul>$items</ul><p><a href=\"/notes/new\">Add a note</a></p>")))
    }

fun newNoteFormSystem(): System =
    system<NewNoteForm>(ExecutionPhase.BUSINESS_LOGIC) {
        val form = """
            <form method="post" action="/notes">
            <input name="text" placeholder="Note text" autofocus>
            <button type="submit">Save</button>
            </form>
        """.trimIndent()
        attach(htmlResponse(page("New note", form)))
    }

fun createNoteSystem(notes: MutableList<Note>, ids: AtomicLong): System =
    system<HttpRequestComponent>(ExecutionPhase.BUSINESS_LOGIC, with = setOf(CreateNote::class)) { request ->
        val text = request.formParam("text")
        if (text.isNullOrBlank()) {
            attach(ErrorComponent(HttpStatus.BAD_REQUEST, "Note text is required"))
        } else {
            notes += Note(ids.incrementAndGet(), text)
            attach(redirect("/"))
        }
    }

/**
 * The site's own 404 page. It takes the place of the preset's always-on
 * NOT_FOUND default — the one thing only `replace()` can do (ADR 0045) —
 * and keeps that default's filter: unrouted, unanswered, no error yet.
 */
fun notFoundPageSystem(): System =
    system<HttpRequestComponent>(
        ExecutionPhase.POST_PROCESSING,
        without = setOf(RouteMatchComponent::class, HttpResponseComponent::class, ErrorComponent::class),
    ) { request ->
        val body = "<p>Nothing lives at <code>${htmlEscape(request.path)}</code>.</p>" +
            "<p><a href=\"/\">Back to the notes</a></p>"
        attach(htmlResponse(page("Page not found", body), HttpStatus.NOT_FOUND))
    }

private const val PORT = 8082

fun main() {
    val notes = CopyOnWriteArrayList<Note>()
    val ids = AtomicLong()
    // v0.9: preset with targeted knobs (was F-T1/F-H3) — an HTML site is the
    // errorRenderer assignment plus one replaced slot, not a re-recited pipeline.
    val pipeline = standardPipeline {
        errorRenderer = ErrorRenderers.HTML
        replace(PipelineSlot.NOT_FOUND, notFoundPageSystem())
        routes {
            get("/") { HomePage }
            get("/notes/new") { NewNoteForm }
            post("/notes") { CreateNote }
        }
        systems(homeSystem(notes), newNoteFormSystem(), createNoteSystem(notes, ids))
    }

    HttpServer(pipeline).use { server ->
        Runtime.getRuntime().addShutdownHook(Thread { server.close() })
        server.start(PORT)
    }
}
