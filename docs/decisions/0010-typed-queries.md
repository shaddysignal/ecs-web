# 0010 — Queries: type-based `with`/`without`; `optional` dropped

**Date:** 2026-08-26 · **Status:** accepted — the first "revisit when"
below fired; the typed fetch is [ADR 0049](0049-function-systems.md).

## Context

ADR 0003 deferred filtering until storage existed and flagged that
`EntityFilter` held component *instances* (`List<Component>`), which cannot
express "has a component of type C". Storage now exists (ADR 0008).

## Decision

```kotlin
class EntityFilter(
    val with: Set<KClass<out Component>> = emptySet(),
    val without: Set<KClass<out Component>> = emptySet(),
)
```

- **Sets of `KClass`**, not lists of instances: matching is a per-type
  membership question; sets also make duplicates meaningless by construction.
- **`optional` is gone.** In the old sketch it was a third list; thinking it
  through showed it contributes *nothing to matching* — an optional component
  by definition doesn't change which entities qualify. In Bevy, `Option<&T>`
  lives in the *fetch* (what data you receive), not the filter. Our systems
  fetch via `context.world.get<C>(entity)`, which is already nullable — that
  *is* optional access. Keeping the field would have been API surface whose
  correct value is always "ignored".
- `World.query(filter)` is the single enforcement point (as ADR 0003
  planned): iterate the **smallest** `with` storage, probe the others and the
  `without` storages. Cost scales with the rarest component — querying
  "entities with `RouteMatch`" never scans entities that don't have one.
- `SystemPipeline` now queries per system at phase start and hands the result
  through `SystemContext.entities` — `System.execute`'s doc promise
  ("entities already filtered") is finally true, verified by test
  `systems receive only entities matching their filter`.

One subtlety pinned by tests: a filter mentioning a type that was never
attached anywhere returns empty immediately (`storages[it] ?: return
emptyList()`), and despawned entities never appear even if a stale storage
entry existed, because membership in the live set is checked during the walk.

## Revisit when

- Systems commonly need the components themselves, not just entities — then a
  typed fetch API (`world.view<A, B>(filter)`) built on the same storages.
- Query cost shows up in profiles: cache query plans / pre-registered queries
  with dirty tracking.
