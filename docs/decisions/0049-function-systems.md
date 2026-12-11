# 0049 — Function systems: the component type, stated once

**Date:** 2026-12-11 · **Status:** accepted (shape user-selected)

## Context

A review of every abstraction (ADR 0050) found the largest block of
restated code in the smallest unit: the system. About thirty systems across
`core`, `app` and `examples` each spent twelve lines of ceremony around one
to three lines of logic:

```kotlin
class GreetingSystem : System {
    override val phase = ExecutionPhase.BUSINESS_LOGIC
    override val priority = 0
    override val filter = EntityFilter(with = setOf(GreetRequest::class))

    override suspend fun execute(context: SystemContext) {
        for (entity in context.entities) {
            val greet = context.world.get<GreetRequest>(entity) ?: continue
            context.commands.attach(entity, GreetingResult("Hello", greet.name))
        }
    }
}
```

The component type appears twice — once in the filter (a declaration to the
scheduler), once in the fetch — and the fetch null-checks a component the
filter already guaranteed. ADR 0010 named this exact situation as its
revisit trigger ("systems commonly need the components themselves — then a
typed fetch API"). The trigger had been firing since the first HTTP system;
nobody re-read it for thirty-eight ADRs.

## Options

1. **Function systems**: a `system<A>(phase) { a -> … }` builder that
   derives the filter and the fetch from one type parameter; classes remain
   for systems that need them.
2. **Helpers only**: every system stays a class; add a `priority` default
   and a typed loop.
3. **Leave it**: the ceremony is uniform and explicit.

## Decision — option 1, with option 2's helpers underneath

Three small pieces in `core.ecs` (`FunctionSystem.kt`), none of which knows
about HTTP:

- **`System.priority` defaults to 0.** Most systems never cared.
- **`SystemContext.each<A> { a -> … }`** — the typed loop: for every
  matching entity, fetch its `A` and run the block with an `EntityScope`
  (`entity`, `get<C>()`, `attach(component)`). Inline, so the block may
  suspend.
- **`system<A>(phase, priority, with, without) { a -> … }`** — builds a
  `System` whose filter is `with + A` / `without` and whose body is the
  block.

```kotlin
fun greetingSystem(): System =
    system<GreetRequest>(ExecutionPhase.BUSINESS_LOGIC) { greet ->
        attach(GreetingResult("Hello", greet.name))
    }
```

**Who uses which.** Applications and tests write function systems.
Framework systems stay named classes and call `each`: they are public types
that apps register by name, that `validateHttpPipeline` recognises
(`is NotFoundSystem`), and several carry private helpers or state
(`RouterSystem`, `StaticFileSystem`). Class delegation
(`class X : System by system<…>{}`) was considered for the simple ones and
rejected: the body cannot reach instance members, and one more way to write
a system is one more thing to explain.

**No new semantics.** A function system is a `System`: same phases, same
filter matching, same command buffer. `attach` still lands at the phase
boundary (ADR 0011) — a same-phase `get` does not see it, pinned by a test.
State lives in the closure (`dedupSystem()`'s seen-set) exactly as it lived
in a class field.

**Written for many entities.** The body runs once per *matching entity*.
Today that is one per world; under the shared world the roadmap aims at it
is every in-flight request. Nothing in the builder assumes which.

**Naming.** A lambda has no class name, so the pipeline image (ADR 0045)
uses `System.displayName`: the class name for classes, the filter for
function systems — `system<GreetingResult +JsonRequested>`.

## Measured

Code lines, comments and imports excluded: `app` 197 → 106, examples
353 → 257 (a new 404 system included); per file `Account.kt` 69 → 29,
`Greeting.kt` 62 → 28, `TodoApp.kt` 128 → 74. Framework systems shrink
less — `each` removes the loop and the fetch, not the class.

JMH (`./gradlew :core:jmh`, same machine, same session): `oneSystem`
152.2k → 151.6k ops/s, `oneSystemPerPhase` 145.2k → 146.6k, and the new
`oneFunctionSystem` 151.1k — all inside each other's error bars. The
builder costs nothing measurable per request (≈6.6 µs).

## Revisit when

- Systems routinely need two fetched components: add `system<A, B>` rather
  than a second `get<B>() ?: return`.
- A marker-only body reads oddly (`system<HealthRequest> { attach(…) }`
  ignores its argument): a `whenever<Marker>` spelling, if it earns it.
- Scheduler-inferred isolation arrives (ADR 0004's ambition): the builder
  already knows a system's full read set from its filter.
