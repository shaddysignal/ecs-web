# 0012 — One `World` per request

**Date:** 2026-08-26 · **Status:** accepted (deliberately conservative)

## Context

Phase 3 forces the biggest architectural question of the project: what is the
lifetime and scope of a `World` relative to HTTP requests?

## Options

1. **One shared, long-lived world; a continuously ticking pipeline.** The
   game-engine model, and honestly the *ambitious* version of this project's
   premise: all in-flight requests live as entities in one world, and each
   pipeline tick processes every entity currently in a given phase. This is
   where ECS-for-web could genuinely pay off — *cross-request batching*: one
   `DATABASE`-phase tick could coalesce N pending auth lookups into one
   batched query. It also demands the most machinery: per-entity phase
   tracking (a request entity enters mid-tick), response correlation back to
   channels, latency management (a tick loop adds up to one tick of latency),
   and real concurrency control over shared storage.
2. **One world per request, one pipeline pass.** The request spawns a fresh
   world containing (initially) a single entity; the pipeline runs all phases
   once; the response is read off the entity; the world is garbage.

## Decision

Option 2, knowingly deferring option 1.

- **Concurrency becomes trivially correct.** No two requests ever share a
  world, so the "world is read-only during a phase" contract (ADR 0002/0011)
  needs no cross-request story at all. Every synchronization question Phase 2
  raised simply evaporates at this boundary.
- **The lifecycle matches the protocol.** Request/response is one-shot;
  a single pipeline pass *is* the natural unit. Nothing needs to track "which
  phase is entity 12 in?" because the answer is always "the one running".
- **The cost is honest:** with mostly one entity per world, the ECS currently
  functions as a *typed blackboard* + phased middleware, not as a batch
  processor. Filters still earn their keep (systems trigger on component
  presence — see `GreetingSystem`'s `without = HttpResponseComponent`), but
  the batching vision is parked, recorded here so it isn't forgotten.

`RequestProcessor` embodies the decision: spawn → execute → read
`HttpResponseComponent` → discard world. A full pass that produced no response
component maps to 500 (a router should have attached at least a 404 — its
absence is a server wiring gap, not a client error).

## Revisit when

There's a measured workload where batching wins (many concurrent requests
hitting the same backends). The migration path exists: systems already declare
phases and filters, so a ticking scheduler could run *the same systems* over a
shared world — the pipeline contract was designed to survive that swap.
