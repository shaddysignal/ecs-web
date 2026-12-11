package io.ecsweb.examples.todo

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.EntityScope
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.system
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.jsonBodyOrNull
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.preset.standardPipeline
import io.ecsweb.core.http.routing.RouteMatchComponent
import kotlinx.serialization.Serializable

// Route payloads.
data object ListTodos : Component
data object CreateTodo : Component
data object GetTodo : Component
data object PatchTodo : Component
data object DeleteTodo : Component

/** Result data for the phase-split path (list only — see audit note F-T2). */
data class TodosLoaded(val todos: List<Todo>) : Component

@Serializable
data class CreateTodoBody(val title: String)

@Serializable
data class PatchTodoBody(val done: Boolean)

private val noSuchTodo = ErrorComponent(HttpStatus.NOT_FOUND, "No such todo")

// v0.9: typed params landed (was audit note F-T4) — one accessor, no parse dance.
private fun EntityScope.todoId(): Long? = get<RouteMatchComponent>()?.long("id")

/** The "proper" split: DATABASE loads, RESPONSE renders (audit note F-T2). */
fun listTodosSystem(repo: TodoRepository): System =
    system<ListTodos>(ExecutionPhase.DATABASE) { attach(TodosLoaded(repo.list())) }

fun todosRenderer(): System =
    system<TodosLoaded>(ExecutionPhase.RESPONSE) { loaded -> attach(jsonResponse(loaded.todos)) }

/** The fused style for everything else — one system per endpoint. */
fun createTodoSystem(repo: TodoRepository): System =
    system<HttpRequestComponent>(ExecutionPhase.BUSINESS_LOGIC, with = setOf(CreateTodo::class)) { request ->
        val body = request.jsonBodyOrNull<CreateTodoBody>()
        val outcome = when {
            body == null || body.title.isBlank() ->
                ErrorComponent(HttpStatus.BAD_REQUEST, """Body must be {"title":"..."}""")
            else -> jsonResponse(repo.create(body.title), HttpStatus.CREATED)
        }
        attach(outcome)
    }

fun getTodoSystem(repo: TodoRepository): System =
    system<GetTodo>(ExecutionPhase.BUSINESS_LOGIC) {
        val todo = todoId()?.let { id -> repo.find(id) }
        attach(if (todo != null) jsonResponse(todo) else noSuchTodo)
    }

fun patchTodoSystem(repo: TodoRepository): System =
    system<HttpRequestComponent>(ExecutionPhase.BUSINESS_LOGIC, with = setOf(PatchTodo::class)) { request ->
        val id = todoId()
        val body = request.jsonBodyOrNull<PatchTodoBody>()
        val outcome = when {
            id == null -> noSuchTodo
            body == null -> ErrorComponent(HttpStatus.BAD_REQUEST, """Body must be {"done":true|false}""")
            else -> repo.setDone(id, body.done)?.let { jsonResponse(it) } ?: noSuchTodo
        }
        attach(outcome)
    }

fun deleteTodoSystem(repo: TodoRepository): System =
    system<DeleteTodo>(ExecutionPhase.BUSINESS_LOGIC) {
        val deleted = todoId()?.let { id -> repo.delete(id) } == true
        attach(if (deleted) jsonResponse(mapOf("deleted" to "true")) else noSuchTodo)
    }

private const val PORT = 8081

fun main() {
    val repo = TodoRepository()
    // v0.9: the wiring liturgy (was audit note F-T1) became a preset —
    // defaults included and validated; only this app's own systems remain.
    val pipeline = standardPipeline {
        routes {
            get("/todos") { ListTodos }
            post("/todos") { CreateTodo }
            get("/todos/{id}") { GetTodo }
            patch("/todos/{id}") { PatchTodo }
            delete("/todos/{id}") { DeleteTodo }
        }
        systems(
            listTodosSystem(repo),
            createTodoSystem(repo),
            getTodoSystem(repo),
            patchTodoSystem(repo),
            deleteTodoSystem(repo),
            todosRenderer(),
        )
    }

    repo.use {
        HttpServer(pipeline).use { server ->
            Runtime.getRuntime().addShutdownHook(Thread { server.close() })
            server.start(PORT)
        }
    }
}
