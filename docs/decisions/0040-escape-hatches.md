# 0040 — Escape hatches: correctness is the default, not a cage

**Date:** 2026-08-27 · **Status:** accepted (user-initiated, options user-selected)

## Context

The user asked whether GET can exist *without* HEAD — deliberately breaking
protocol — and the question exposed v0.7's inconsistency: CORS and
negotiation are opt-in systems, but the new method semantics were welded
into `Route.match` and the transport. Overriding HEAD required a
registration-order accident. Worse, a real self-contradiction: ADR 0029
answers uniform 404s at the file layer so probes can't map what exists —
while ADR 0038's 405 *confirms path existence* (`PUT /admin` → `405 Allow:
GET`) at the route layer, with no way to decline.

## Decision — router policy is declinable; matching is two-pass

`Route.match` is exact-method again (fallback is *policy*, and policy
belongs to the scheduler-side system, not the data). `RouterSystem`:

- **Two-pass matching**: all exact-method routes are tried first, fallbacks
  second — an explicit `Route(HEAD, …)` beats the GET fallback *regardless
  of registration order*. Overriding is a mechanism, not an accident.
- Three default-on flags: `headFallsBackToGet`, `respondMethodNotAllowed`
  (false → uniform 404s: the ADR 0029 stealth stance, extended to routes),
  `answerPlainOptions`. A declined HEAD fallback also stops advertising
  HEAD in `Allow` — the flags keep the story consistent, not just the
  routing.

All pinned by conformance tests, including the ordering-independence of
explicit HEAD routes and the stealth 404.

## The one deliberate non-negotiable

The transport still strips HEAD response bodies, always (user-affirmed).
The reasoning is categorical: a body on a HEAD response doesn't bend *your
endpoint's* semantics — on a keep-alive connection the client doesn't read
it, and those bytes get parsed as the **next response's status line**,
corrupting every subsequent exchange. Route-level spec bends hurt one
exchange by choice; this one breaks the connection for bystanders. The
line: **you may break your protocol; you may not break the transport.**

## Revisit when

- More welded behavior gets questioned — test it against the same line.
- Per-route (rather than per-router) flags, if a real app needs mixed
  stealth/spec zones.
