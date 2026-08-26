# 0003 — Delete `FilteredSystem`; filtering waits for component storage

**Date:** 2026-08-26 · **Status:** accepted

## Context

`FilteredSystem.innerExecute` tried to filter entities:

```kotlin
entities.filter { filter.with }   // does not compile: lambda must return Boolean
execute(entities)                 // and the filtered result was discarded anyway
```

Two deeper problems hid behind the compile error:

1. **Nothing can be filtered yet.** A filter asks "does entity E have component
   C?" — that is a *storage* question, and `World` has no component storage
   (Phase 2). Any implementation today would be fiction.
2. **Filtering by instance vs. by type.** `EntityFilter.with` is
   `List<Component>` — component *instances*. But "has a `RouteMatch`
   component" is a question about *types*. Instance lists can't express it.
   (Kept as-is for now; the Phase 2 redesign will move to component types —
   noted in `EntityFilter`'s KDoc.)

There was also an architectural wrinkle: `SystemPipeline` calls
`system.execute(...)` directly, so `FilteredSystem.innerExecute` was dead code —
a second, competing place where filtering might happen.

## Options

1. Stub it to compile (`filter { true }`) — compiles, but ships a lie: code
   that looks like it filters and doesn't.
2. Implement filtering inside `FilteredSystem` — puts a storage query in the
   wrong layer, and every system author must remember to extend the right base
   class or silently get unfiltered entities.
3. **Delete `FilteredSystem`; make filtering the scheduler's job** — the
   pipeline (via `World.query(filter)` in Phase 2) hands each system exactly
   the entities matching its declared `filter`. `System.execute`'s contract
   ("entities already filtered") stays true with a single enforcement point.

## Decision

Option 3. `System` keeps its declarative `filter` property; the machinery that
honors it will live in `World`/`SystemPipeline`, not in a base class.

## Why

This mirrors how mature ECS frameworks work: systems *declare* what they need
(Bevy's `Query<(&A, &B), Without<C>>`), and the scheduler both feeds them
matching entities and uses those declarations to decide which systems can run
in parallel. Filtering-as-scheduler-concern is what later makes `isolated`
inferable instead of hand-asserted. A base class can't see across systems, so
it can never serve that second purpose.

The general lesson: when a compile error reveals a design that cannot be
implemented correctly yet, deleting beats stubbing — dead scaffolding reads as
load-bearing and misleads later readers (it briefly misled us here).

## Revisit when

Phase 2: implement `World.query(EntityFilter)`, switch `EntityFilter` to
component types, and wire `SystemPipeline.execute` to pass query results.
