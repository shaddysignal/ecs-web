# 0043 — Wire hardening: idle timeouts and configurable body caps

**Date:** 2026-08-27 · **Status:** accepted (GAPS.md Tier 3 #8–#9)

Slowloris worked on us: the request *pipeline* had a deadline (ADR 0023) but
the *wire* had none — headers could dribble in forever, idle keep-alive
connections were immortal.

- `IdleStateHandler` (all-idle: no reads *and* no writes) + a closer, first
  in the channel pipeline so it also covers the TLS handshake and
  header-dribbling phases. All-idle rather than read-idle so long downloads
  (writes flowing) don't get killed. `HttpServer(idleTimeout = 60.seconds)`,
  zero disables — an escape hatch, per ADR 0040's rule.
- The request-body cap moved from a hardcoded constant to
  `HttpServer(maxRequestBytes)`, threaded through all three pipeline paths
  (plain h1, TLS-fallback h1, h2 streams).

The layered-timeout picture now has three floors: wire idle (60s, connection
scope), request deadline (10s, pipeline scope), drain bound (15s, shutdown
scope) — each guards a different resource, and the ordering
(drain > request > per-request-work) is what makes them compose.
