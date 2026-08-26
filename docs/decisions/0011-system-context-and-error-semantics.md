# 0011 — `SystemContext`, per-system command buffers, fail-fast errors

**Date:** 2026-08-26 · **Status:** accepted

## Context

With storage and queries real, systems finally need their working interface:
how they read the world, how they mutate it (ADR 0002's command-buffer
promise), and what happens when one fails.

## Decision 1 — `execute(context: SystemContext)`

One context object carrying `world` (read), `entities` (pre-filtered,
ADR 0010), and `commands` (deferred writes) — instead of a growing parameter
list. Adding a capability later (tracing, request-scoped clock) won't break
every system implementation: parameter-object pattern applied at the point
where the signature is most frozen — a public interface implemented by users.

## Decision 2 — `System` is no longer `sealed`

The original `sealed interface System` would forbid applications from defining
systems outside the framework module — the *opposite* of a framework's
contract. `sealed` is for closed sets the compiler can enumerate exhaustively
(our `Command` hierarchy inside `EntityCommands` is one, and stays sealed —
`apply`'s `when` must be total). Systems are the open extension point.
Rule of thumb: sealed = "I enumerate the cases", interface = "you bring the
cases".

## Decision 3 — one command buffer *per system execution*

The pipeline creates a fresh `EntityCommands` for each system run, collects
them, and applies them in system order at the phase barrier.

- Isolated systems record commands **concurrently** — separate buffers make
  that safe with zero synchronization (the alternative, one shared
  thread-safe buffer, buys contention and interleaved command order).
- Application order stays deterministic (registration/priority order), even
  though isolated systems *finished* in arbitrary order.
- `spawn` reserves the `Entity` id immediately (allocator is the one
  synchronized point) while the entity goes live only at apply — so a system
  can spawn and reference the id in subsequent commands within the same
  execution. This is Bevy's `Commands.spawn` trick, and our test
  `spawned id can be referenced before apply` pins it.
- The visibility rule falls out: mutations are invisible within their own
  phase, visible in the next (tested).

Deliberately absent: `World`'s mutating methods are `internal`, so *modules
outside the framework physically cannot bypass the buffers* — the compiler
enforces ADR 0002's discipline at the module boundary. Framework-internal
code (and tests) may still mutate between phases; inside the module it remains
a documented contract.

## Decision 4 — errors are fail-fast; transport translates

When a system throws: the phase's `coroutineScope` cancels concurrent
siblings, that phase's buffers are **discarded unapplied** (all-or-nothing at
phase granularity — no half-applied phases to reason about), and the exception
propagates out of `pipeline.execute`.

The pipeline deliberately does *not* build an error response — it doesn't know
about HTTP. Mapping failure to a 500 (and despawning the request entity in a
`finally`) is the transport adapter's job in Phase 3. A later, richer option —
an `Error` component + short-circuit to the `RESPONSE` phase for custom error
pages — can be layered on without changing this foundation, since it would be
implemented *as systems*.

Tests pin all of it: sibling cancellation, no later phases, buffers discarded.

## Revisit when

- Phase 3 wires the HTTP handler: catch → 500 → despawn in `finally`.
- If per-request pipelines become concurrent over one world, revisit the
  "world read-only during phase" contract for cross-request isolation
  (likely: world-per-request, which makes it trivial).
