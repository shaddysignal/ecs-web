# 0007 — Entity ids: generational indices packed in a Long

**Date:** 2026-08-26 · **Status:** accepted

## Context

`Entity` was `data class Entity(val id: UUID, val version: Long)`. With one
entity per HTTP request, id allocation is on the hot path.

## Why not UUID

- `UUID.randomUUID()` draws from a `SecureRandom` — cryptographic randomness
  paid on every request for a value that never leaves the process.
- 128 bits + object header per id, boxed everywhere, hash-based lookups on two
  longs.
- UUIDs solve *global* uniqueness (ids minted on different machines must not
  collide). Our ids are process-local; the problem UUID solves doesn't exist
  here.

The `version` field next to a UUID was a hint copied from real ECS designs
without its context — versions exist to make *recycled* ids safe, but UUIDs
are never recycled. The two halves of that data class came from different
designs.

## The standard ECS answer: generational indices

An entity id is `(index, generation)`:

- **index** — a small int, an array slot conceptually; **recycled** via a
  free-list when the entity is despawned (crucial under request churn: the
  index space stays as small as the peak number of live entities).
- **generation** — bumped each time an index is recycled. A stale handle to a
  despawned entity carries the old generation, so it can never alias the new
  entity occupying the same index — the ABA problem, solved with a counter.

## Decision

```kotlin
@JvmInline value class Entity(packed: Long)  // low 32 bits index, high 32 generation
```

- A Kotlin **value class**: at runtime an `Entity` *is* a `long` — no
  allocation, no identity, `==` compares the packed value. (It still boxes
  when used as a generic type argument, e.g. as a `HashMap` key — accepted for
  now, noted in ADR 0008.)
- `EntityAllocator` owns the free-list and generation table; `@Synchronized`
  because isolated systems may reserve ids concurrently (ADR 0011). Allocation
  is a dequeue-or-append — contention is negligible at request rates.
- Constructor is `internal`: outside the framework an `Entity` can only be
  obtained from the world, so forged/hand-rolled ids are impossible by
  construction.

Pinned by tests: `a despawned index is recycled with a new generation` —
same index back, different generation, stale handle dead.

## Revisit when

- Ids must survive the process or appear in logs/URLs — then an *external* id
  component (UUID is right there) maps to the internal entity; don't widen the
  internal id.
- 4 billion generations per index or 4 billion concurrent entities become
  real concerns (they won't).
