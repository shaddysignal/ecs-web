# 0033 — Salted generations: the cross-world aliasing guard

**Date:** 2026-08-27 · **Status:** accepted (user-selected from presented options)

## Context — a quiz round found a real hole

Quiz round 3's bonus question surfaced it: generations (ADR 0007) make
recycled ids safe *within one world*, but every fresh world starts at
`(index 0, generation 0)` — so a stale handle from request A's world can
**exactly alias** request B's first entity. World-per-request (ADR 0012)
made worlds isolation units, but nothing type-level stopped a handle from
crossing between them. Silent cross-request data reads, the precise disease
ADR 0007 exists to prevent, was back one level up.

## Options (presented to the user)

1. **Salted generations** — chosen.
2. Explicit `worldId` field: exact, but `Entity` outgrows one `Long`
   (allocation + boxing everywhere, or stolen generation bits).
3. Document-and-skip.

## Decision

Each `World`'s allocator gets a random 32-bit salt, XORed into the
generation half of every handed-out `Entity` and XORed back out on every
check. A same-world handle round-trips cleanly; a cross-world handle carries
the wrong salt, so its unsalted generation is garbage and every lookup —
`isAlive`, `get`, the alive-set membership itself — **misses loudly**
instead of aliasing silently.

Properties worth naming:

- **Zero size cost**: `Entity` stays one packed `Long`; the guard is two XOR
  instructions.
- **Probabilistic, honestly**: two worlds share a salt with probability
  2⁻³² — this is a *debugging tripwire*, not a security boundary. That
  trade (probabilistic + free vs exact + costly) is exactly why the option
  went to the user.
- Storage needed no changes: maps are keyed by the full packed value, and
  salted values differ — the alive-set check alone already repels foreign
  handles.

The test spawns the same index in two worlds and proves the stale handle
neither appears alive nor reads the other world's component.

## The meta-lesson

The hole was found not by tests, review, or production — but by a quiz
question designed to probe understanding. Teaching artifacts double as
adversarial review; keeping the quiz sharp has engineering value, not just
pedagogical value.

## Revisit when

- Entities ever cross worlds legitimately (the batching scheduler, v1.0) —
  then identity needs a real world dimension, not a tripwire.
