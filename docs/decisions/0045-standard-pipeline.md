# 0045 — The standard pipeline: slots, targeted overrides, a validating build

**Date:** 2026-08-28 · **Status:** accepted (design user-specified) —
reviewed and kept in [ADR 0050](0050-abstraction-review.md), which gave
`replace()` its first real user and fixed replaced-slot validation.

## Context

Audit P1: every app recited 6–10 `register()` calls whose order and
priorities encode unenforced invariants. The user specified the shape:
a standard pipeline as the default path, **targeted overrides of parts**
(never all-or-nothing), validation that names what was *replaced* and what's
*missing*, and a debug view of the whole pipeline.

## Decision

`standardPipeline { }` assembles named **slots** (`PipelineSlot`: CORS,
NEGOTIATION, ROUTER, SESSION, AUTH_GUARD, ERROR_RENDERING,
HTML_ERROR_RENDERING, NOT_FOUND, METRICS_RECORDING):

- **Opt-in by assignment**: `cors = policy`, `sessions = store` (which also
  brings AUTH_GUARD), `negotiation = true`, `metrics = registry`. Error
  rendering and NotFound are always-in defaults.
- **Targeted override**: `replace(slot, system)` swaps one slot;
  `replace(slot, null)` removes it. Both are *reported* —
  `PipelineReport(replaced, removed, problems, image)` — and a deliberate
  removal downgrades the corresponding validation problem to a note
  (ADR 0040's decisions-aren't-mistakes rule, applied to wiring).
- **Refuses to build broken**: `standardPipeline` throws on problems
  (override of a disabled slot; structural gaps). `buildStandardPipeline`
  returns the report un-thrown for tests/tooling.
- **The image**: every system with phase, priority, and slot annotation,
  logged at debug — the pipeline as a picture, not a mystery.

`validateHttpPipeline(pipeline)` stands alone for hand-wired pipelines: no
ErrorComponent renderer → named problem; router without NotFound → named
problem. Raw `SystemPipeline` remains fully supported — the preset is a
default, not a cage (ADR 0040, again).

All three example apps rewrote onto it; the webhook app's main() dropped to
a routes block plus three systems.

## Revisit when

- Slots want ordering control or multiple systems per slot (Spring-style
  maturity) — grow the report first, the API second.
