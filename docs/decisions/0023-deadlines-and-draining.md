# 0023 — Deadlines and draining: the request lifecycle gets edges

**Date:** 2026-08-27 · **Status:** accepted

## Context

v0.1 requests could run forever, and `close()` killed in-flight requests
mid-pipeline. Production needs both edges: a per-request deadline and a
graceful way down.

## Decision 1 — request timeout via `withTimeout` in `RequestProcessor`

`withTimeout(requestTimeout) { pipeline.execute(world) }`, default 10s,
configurable per server. Why this is the *coroutine-native* deadline and not
a watchdog thread: cancellation is **cooperative** — it fires at suspension
points, which the pipeline is full of (phase scopes, isolated launches,
every suspending system). When the deadline hits, the phase's
`coroutineScope` (ADR 0004) cancels in-flight isolated systems too — the
whole pass dies together, buffers discarded (ADR 0011's all-or-nothing),
503 to the client.

**The subtlety worth learning:** `TimeoutCancellationException` *is a*
`CancellationException`. We catch exactly that subtype: our own deadline →
503. An *external* cancellation (server shutdown cancelling the scope)
raises plain `CancellationException`, which does not match and correctly
propagates — the handler rethrows it (ADR 0013). Catching broad
`CancellationException` here would make requests unkillable during shutdown;
this distinction is why the class hierarchy exists.

503 over 504: 504 claims an upstream timed out; this server timing *itself*
out is "temporarily unable to serve" — 503.

## Decision 2 — graceful drain in `close()`

Ordering is the design: **stop accepting → drain → cancel → release**.

1. `serverChannel.close()` — the listening socket closes; established
   connections live on.
2. **Drain**: every request coroutine is a child of the scope's
   `SupervisorJob`, so *the supervision tree doubles as the in-flight request
   registry* — no hand-rolled counter to keep in sync. `close()` snapshots
   `job.children` and joins them, bounded by `drainTimeout` (default 15s —
   deliberately above the 10s request deadline, so the request timeout, with
   its clean 503, fires first).
3. `scope.cancel()` — stragglers past the bound are cancelled.
4. Event-loop groups shut down.

Pinned by an E2E test: a request inside a 400ms system, `close()` at 150ms —
the client still receives its 200. Structured concurrency pays for itself
here: the same parent-child tree that propagates failures *is* the shutdown
bookkeeping.

## Revisit when

- Per-route timeouts (a slow report endpoint vs a health check).
- Kubernetes-style two-step shutdown (fail readiness, then drain) — layer on
  `close()`, not in it.
