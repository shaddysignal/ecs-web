# 0046 — BackgroundWorkers: work that outlives the request

**Date:** 2026-08-28 · **Status:** accepted (user-selected: standalone over server-owned)

## Context

Audit P2: "202 now, process later" had no *later* — apps hand-rolled scopes
whose work was invisible to graceful shutdown.

## Decision

`BackgroundWorkers(parallelism, queueCapacity, drainTimeout)`, standalone
and composable (the user's pick over server-owned coupling):

- `trySubmit { }` — **false** on full-or-closed; the caller owns the
  backpressure answer (the webhook example maps it to 503, and the provider
  retries). No suspending submit: a system blocked on a full queue would
  hold its phase hostage.
- `close()` = the drain shape ADR 0023 established: stop intake (channel
  close), let workers finish everything queued (bounded join), cancel
  stragglers. A closed `Channel` still delivers its buffer — Kotlin's
  channel semantics *are* the drain, no bookkeeping written.
- One failed job logs and the loop survives (boundary catch-all,
  ADR 0022's defect/domain split applied to jobs).

**Lifecycle composition is the design**: `workers.use { server.use { … } }`
closes outside-in — the server drains requests first (so nothing new
enqueues), then workers drain the queue. The audit's "invisible to drain"
hole closes by *ordering*, not by entanglement.

Pinned by tests: queued work survives close; full queue refuses; failed
jobs don't kill workers; post-close submits refuse.

## Revisit when

- Persistence/retry semantics (a real job queue) — that's a different
  animal; this is deliberately in-process fire-and-forget with drain.
