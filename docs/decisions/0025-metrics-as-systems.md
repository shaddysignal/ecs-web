# 0025 — Metrics as systems, and the OBSERVABILITY phase

**Date:** 2026-08-27 · **Status:** accepted

## Context

The roadmap's claim to test: *observability as ordinary systems is the thesis
working*. If metrics need hooks, interceptors, or transport-side special
cases, the ECS model failed its first real cross-cutting concern.

## The problem that shaped the design

A metrics system must observe the **final** response — including one attached
by `ErrorRenderingSystem` at the last moment of RESPONSE. But buffered
mutations are invisible within their own phase (ADR 0011): no system *in*
RESPONSE can see what RESPONSE systems attached. Observation after the last
deciding phase isn't a scheduling accident — it's structurally impossible
inside it.

## Decision 1 — a ninth phase: OBSERVABILITY

`ExecutionPhase.OBSERVABILITY` runs after RESPONSE; the existing phase
barrier applies RESPONSE's buffers on the way in, so observability systems
see the settled truth. Convention (documented, not enforced): systems there
read and record, they don't attach response components. Pinned by tests both
at pipeline level and end-to-end (a FORBIDDEN error render is what metrics
records, not the earlier state).

The lesson: *when a new concern can't be expressed, first ask whether the
schedule is missing a slot* — the fix was one enum entry, not a hook system.

## Decision 2 — label by route template; cardinality is the metric-killer

Metrics are keyed `(method, route template, status)` — `/users/{id}`, never
`/users/42`. Raw-path labels grow one series per distinct URL (unbounded
memory here; a cardinality explosion in any real metrics backend). This
forced `RouteMatchComponent` to carry its `pattern` — the router knew it and
was throwing it away. Unrouted requests share one `(unmatched)` label for
the same reason: attacker-controlled 404 paths must not mint series.

## Decision 3 — supporting choices

- **Arrival time is transport-provisioned data**: `RequestTimingComponent`
  attached at spawn by `RequestProcessor` — a *fact* about the request (like
  its URI), not behavior escaping systems. Monotonic `nanoTime`, never wall
  time, for durations.
- **Hand-rolled registry over Micrometer** (ADR 0005's rule): a
  `ConcurrentHashMap` of `LongAdder`s serves the educational point —
  LongAdder shards its cells under write contention and pays only at
  `snapshot()`, exactly metrics' write-often/read-rarely shape. Micrometer
  arrives when percentiles/exporters are actually needed.
- **The endpoint is a system too**: `get("/metrics") { MetricsRequest }` +
  `MetricsEndpointSystem` — the observability stack uses only public
  framework machinery, which is the proof the thesis holds.

An old wart resurfaced: inside a file importing `io.ecsweb.core.ecs.System`,
the JDK clock must be written `java.lang.System.nanoTime()` — the cost of
naming our interface `System`, now visible in code.

## Revisit when

- Percentiles/histograms wanted → Micrometer behind the same recording
  system (the registry is one constructor swap).
- Prometheus scraping → a text-format renderer next to the JSON one.
