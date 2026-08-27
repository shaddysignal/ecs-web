package io.ecsweb.examples.todo

import io.ecsweb.core.ecs.Component
import io.ecsweb.core.ecs.Entity
import io.ecsweb.core.ecs.EntityFilter
import io.ecsweb.core.ecs.ExecutionPhase
import io.ecsweb.core.ecs.System
import io.ecsweb.core.ecs.SystemContext
import io.ecsweb.core.ecs.SystemPipeline
import io.ecsweb.core.http.ErrorComponent
import io.ecsweb.core.http.ErrorRenderingSystem
import io.ecsweb.core.http.HttpRequestComponent
import io.ecsweb.core.http.HttpServer
import io.ecsweb.core.http.HttpStatus
import io.ecsweb.core.http.jsonBodyOrNull
import io.ecsweb.core.http.jsonResponse
import io.ecsweb.core.http.routing.NotFoundSystem
import io.ecsweb.core.http.routing.RouteMatchComponent
import io.ecsweb.core.http.routing.RouterSystem
import io.ecsweb.core.http.routing.routes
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

// Audit note (F-T4): every id-taking endpoint repeats this parse-or-404
// dance; the framework has no typed path params.
private fun SystemContext.todoId(entity: Entity): Long? =
    world.get<RouteMatchComponent>(entity)?.param("id")?.toLongOrNull()

/** The "proper" split: DATABASE loads, RESPONSE renders (audit note F-T2). */
class ListTodosSystem(private val repo: TodoRepository) : System {
    override val phase = ExecutionPhase.DATABASE
    override val priority = 0
    override val filter = EntityFilter(with = setOf(ListTodos::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            context.commands.attach(entity, TodosLoaded(repo.list()))
        }
    }
}

class TodosRenderer : System {
    override val phase = ExecutionPhase.RESPONSE
    override val priority = 0
    override val filter = EntityFilter(with = setOf(TodosLoaded::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val loaded = context.world.get<TodosLoaded>(entity) ?: continue
            context.commands.attach(entity, jsonResponse(loaded.todos))
        }
    }
}

/** The fused style for everything else — one system per endpoint. */
class CreateTodoSystem(private val repo: TodoRepository) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(CreateTodo::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val body = request.jsonBodyOrNull<CreateTodoBody>()
            val outcome = when {
                body == null || body.title.isBlank() ->
                    ErrorComponent(HttpStatus.BAD_REQUEST, "Body must be {\"title\":\"...\"}")
                else -> jsonResponse(repo.create(body.title), HttpStatus.CREATED)
            }
            context.commands.attach(entity, outcome)
        }
    }
}

class GetTodoSystem(private val repo: TodoRepository) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(GetTodo::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val id = context.todoId(entity)
            val outcome = when (val todo = id?.let { repo.find(it) }) {
                null -> ErrorComponent(HttpStatus.NOT_FOUND, "No todo $id")
                else -> jsonResponse(todo)
            }
            context.commands.attach(entity, outcome)
        }
    }
}

class PatchTodoSystem(private val repo: TodoRepository) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(PatchTodo::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val request = context.world.get<HttpRequestComponent>(entity) ?: continue
            val id = context.todoId(entity)
            val body = request.jsonBodyOrNull<PatchTodoBody>()
            val outcome = when {
                id == null -> ErrorComponent(HttpStatus.NOT_FOUND, "No such todo")
                body == null -> ErrorComponent(HttpStatus.BAD_REQUEST, "Body must be {\"done\":true|false}")
                else -> when (val updated = repo.setDone(id, body.done)) {
                    null -> ErrorComponent(HttpStatus.NOT_FOUND, "No todo $id")
                    else -> jsonResponse(updated)
                }
            }
            context.commands.attach(entity, outcome)
        }
    }
}

class DeleteTodoSystem(private val repo: TodoRepository) : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(DeleteTodo::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val id = context.todoId(entity)
            val outcome = when {
                id != null && repo.delete(id) -> jsonResponse(mapOf("deleted" to "true"))
                else -> ErrorComponent(HttpStatus.NOT_FOUND, "No such todo")
            }
            context.commands.attach(entity, outcome)
        }
    }
}

private const val PORT = 8081

fun main() {
    val repo = TodoRepository()
    // Audit note (F-T1): this wiring block is repeated, order-sensitive
    // boilerplate in every app — there is no pipeline preset.
    val pipeline = SystemPipeline().apply {
        register(
            RouterSystem(
                routes {
                    get("/todos") { ListTodos }
                    post("/todos") { CreateTodo }
                    get("/todos/{id}") { GetTodo }
                    patch("/todos/{id}") { PatchTodo }
                    delete("/todos/{id}") { DeleteTodo }
                },
            ),
        )
        register(ListTodosSystem(repo))
        register(CreateTodoSystem(repo))
        register(GetTodoSystem(repo))
        register(PatchTodoSystem(repo))
        register(DeleteTodoSystem(repo))
        register(TodosRenderer())
        register(ErrorRenderingSystem())
        register(NotFoundSystem())
    }

    repo.use {
        HttpServer(pipeline).use { server ->
            Runtime.getRuntime().addShutdownHook(Thread { server.close() })
            server.start(PORT)
        }
    }
}
