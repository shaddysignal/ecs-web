# 0002 — One `EntityCommands`, owned by the `World`

**Date:** 2026-08-26 · **Status:** accepted

## Context

`EntityCommands` was declared twice — an empty class in `Entity.kt` and a
`World`-referencing one in `World.kt` — a leftover of sketching the same idea in
two places. Kotlin rejects the redeclaration, so one had to go. That forced the
real question: *what is this class for, and what does it need?*

## What EntityCommands is (the pattern)

In ECS frameworks (Bevy's `Commands`, EnTT's deferred ops, Unity DOTS'
`EntityCommandBuffer`) there is a standard problem: systems iterate entity lists,
but they also want to spawn/despawn entities and attach/detach components.
Mutating the world **while systems iterate it** causes classic
modify-during-iteration bugs — and makes parallel system execution unsound,
because two concurrent systems would race on the same storage.

The standard answer is a **command buffer**: systems don't mutate the world
directly; they record intents ("spawn X", "attach C to e") into a cheap queue.
The scheduler applies the queue at a safe point — for us, a phase boundary,
where ADR 0004's barrier guarantees no system is running.

## Decision

Keep the `World.kt` variant — `class EntityCommands(private val world: World)` —
and delete the other. The commands object must eventually *apply* its buffer to a
specific world, so holding that reference is inherent to its job. It stays in
`World.kt` because the two types form one consistency contract: `World` promises
"no mutation mid-phase", `EntityCommands` is the only sanctioned way to request
mutation.

Also added `World.entities()` returning a **copy** rather than exposing the
private `MutableList`: callers get a stable snapshot, and the compile error
"cannot access private `entities`" disappears without giving systems a handle
they could mutate mid-iteration.

## Why

Encapsulation here is not style — it is what makes the concurrency story
(isolated systems, ADR 0004) provable: if nothing outside `World` can reach the
mutable list, "mutations only at phase boundaries" is enforced by the type
system, not by discipline.

Trade-off: `entities()` copies the list on every call. Fine at this stage;
Phase 2's storage redesign will revisit (e.g. hand systems a pre-filtered query
result once per phase instead).

## Revisit when

Phase 2 component storage lands — `EntityCommands` gets its real API
(spawn/despawn/attach/detach + `applyTo(world)`), and snapshotting may move
into the query layer.
