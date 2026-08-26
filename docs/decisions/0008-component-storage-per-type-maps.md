# 0008 — Component storage: one map per component type

**Date:** 2026-08-26 · **Status:** accepted

## Context

`World` held `mutableListOf(mutableListOf<Component>())` — a placeholder with
no keying by entity or type. Storage layout is *the* signature design decision
of an ECS; it determines what queries cost.

## The option space (the classic ECS storage tour)

1. **Map per entity** (`Map<Entity, Map<KClass, Component>>`) — intuitive
   ("an entity is a bag of components"), and exactly wrong for ECS: the
   dominant operation is "give me all entities with component C", which this
   layout answers only by scanning *every* entity.
2. **Map per component type** (`Map<KClass, Map<Entity, Component>>`) —
   inverts it: each type's storage knows precisely which entities have it.
   Queries intersect storages; cost tracks the *rarest* component, not world
   size.
3. **Sparse sets** (EnTT) — per-type again, but as two arrays (sparse index →
   dense slot; dense array of components): O(1) has/get/add/remove *and*
   cache-linear iteration. The optimization of #2, not a different shape.
4. **Archetypes** (Unity DOTS, Bevy) — entities grouped in tables by their
   exact component *set*; queries iterate matching tables with zero per-entity
   checks. Fastest iteration, but component add/remove moves the entity
   between tables, and the machinery (table management, edges, query caching)
   is an order of magnitude more code.

Games pick #3/#4 because they iterate millions of entities 60 times a second.
A web server holds *thousands* of in-flight request entities and touches each
a handful of times per request — the constant factors dominate, not the
asymptotics.

## Decision

Option 2: `HashMap<KClass<out Component>, MutableMap<Entity, Component>>`,
plus a `LinkedHashSet<Entity>` of live entities (deterministic, spawn-order
iteration — pleasant for tests and debugging). It is the simplest layout that
gives queries the right *shape*; if profiling ever demands it, swapping the
inner map for a sparse set changes no public API (the upgrade path from #2 to
#3 is invisible to callers — that's why #2 is the safe first pick).

Known accepted costs:
- `Entity` boxes as a map key (value-class-in-generics, ADR 0007).
- `attach` of an existing type **replaces** the component — one component of
  each type per entity, the standard ECS rule, now documented and tested.

## Revisit when

Profiling shows query/attach in the request hot path — sparse sets first,
archetypes only with evidence of iteration-bound workloads.
