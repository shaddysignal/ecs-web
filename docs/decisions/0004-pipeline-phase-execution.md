# 0004 — Phase execution: sorted lists, `coroutineScope` barriers

**Date:** 2026-08-26 · **Status:** accepted

## Context

`SystemPipeline.execute` had one compile error and one silent bug:

- `launch { ... }` without any `CoroutineScope` — structured concurrency
  violation, rejected by the compiler (the deprecated top-level `launch` it
  resolved to was removed for exactly this reason).
- Systems per phase were stored in a `PriorityQueue` and run via `forEach`.

## Bug 1 (silent, the dangerous one): `PriorityQueue` iteration order

A binary-heap `PriorityQueue` guarantees ordering **only through `poll()`**.
Iterating it (`forEach`, `iterator()`) walks the backing array in heap layout,
which is *not* sorted order. So `priority` was honored only by luck — the worst
kind of bug in a middleware pipeline: authentication running after business
logic, sometimes, depending on insertion order.

Fix options:
1. Keep the heap, drain with `poll()` each execution — destroys the queue, so
   it must be rebuilt every request. Heap semantics buy nothing here.
2. **Plain `MutableList`, `sortBy { priority }` on `register`** — registration
   happens once at startup; execution (the hot path, once per request) becomes
   a simple in-order walk. Chosen.

Lesson: a priority queue is for *dynamic* priorities — interleaved inserts and
removals. A build-once, iterate-many schedule just wants a sorted list.

## Bug 2: `launch` without a scope — and what the fix gives us for free

Wrapped each phase's execution in `coroutineScope { }`:

```kotlin
for (phase in ExecutionPhase.entries) {
    coroutineScope {                       // <- phase barrier
        for (system in phases.getValue(phase)) {
            if (system.isolated) launch { system.execute(world.entities()) }
            else system.execute(world.entities())
        }
    }
}
```

`coroutineScope` does not return until every coroutine launched inside it
completes. That single property *is* the scheduling semantics:

- **Isolated systems** run concurrently with the rest of their phase.
- **The phase boundary is a barrier**: `RESPONSE` cannot start while an
  isolated `DATABASE` system is still in flight. This is also the safe point
  where `EntityCommands` buffers will be applied (ADR 0002).
- **Error propagation is structured**: if any system throws, the scope cancels
  its siblings and rethrows — no orphaned coroutines. (What a *request* should
  do on failure — short-circuit to `RESPONSE` with an error component — is a
  Phase 2/3 decision; today it just propagates.)

Within one phase, sequential systems still run in priority order; isolated
systems are fired at their priority slot but by definition don't care what they
overlap with. `isolated` is currently self-declared (trust-based); once filters
are real (ADR 0003), the scheduler could *infer* non-conflict from component
access instead — that's the direction mature ECS schedulers take.

## Revisit when

- Phase 2: apply command buffers at the barrier; consider inferring `isolated`.
- If per-request pipeline latency ever matters: measure before touching —
  the current structure is O(systems) with one scope per phase.
