# Scenario-driven audit — where the framework *hurts*

**Date:** 2026-08-27, after v0.8 + ADR 0044. Method: build three realistic
apps the way a stranger would (`examples/`), journal every point of
friction while building, then rank. This complements [GAPS.md](GAPS.md):
that audit found what's *missing*; this one found what's *painful* despite
existing. All three apps run and are live-verified; friction notes are also
inline in their source, tagged F-*.

## The probes

| App | Port | Exercises |
|---|---|---|
| `examples/todo-api` | 8081 | REST CRUD, SQLite/JDBC, DATABASE phase, path params |
| `examples/html-site` | 8082 | server-rendered HTML, forms, POST/redirect/GET |
| `examples/webhook-relay` | 8083 | raw-body HMAC, dedup, fast-ack + background work |

## Findings, ranked by pain

### P1 — Every app hand-wires the same fragile pipeline block (F-T1)

All three `main()`s repeat 6–10 `register()` calls whose *order and
priorities encode invariants nowhere enforced*: router before guards,
renderers above/below `RENDER_LAST`, NotFound present, an error renderer
present (forget it → every 404 becomes a confusing 500). The framework's
composability is real, but composition currently means "recite the liturgy
correctly." Wants: a `standardPipeline { }` preset (defaults in, each piece
declinable — ADR 0040's philosophy applied to wiring) and/or
`SystemPipeline.validate()` at startup (GAPS #17).

### P2 — Background work has no story at all (F-W1)

The webhook relay's whole point is "202 now, process later" — and *later*
doesn't exist in the framework. The app hand-rolls a scope + channel +
worker loop, and that work is invisible to graceful drain: `close()` waits
for in-flight *requests*, then the shutdown hook cancels workers mid-job.
The world dies at response; anything that must outlive it is on its own.
Wants: a framework-owned background executor tied to server lifecycle
(drain includes it), enqueue-able from systems — designed, not bolted on.

### P3 — The DATABASE phase adds ceremony without value today (F-T2, F-T3)

The todo app built list-todos "properly" (DATABASE loads → result component
→ RESPONSE renders) and the other four endpoints fused; the split version
is ~2× the code for zero present benefit — the phase's promised payoff is
*cross-request batching* (ADR 0012's parked ambition), which world-per-
request can't deliver. Meanwhile the actual DB pain is unaddressed: no
connection/transaction management story, every JDBC call hand-wraps
`Dispatchers.IO` + a mutex. Honest conclusion: **DATABASE-as-a-phase is
aspiration; DB-access-as-a-utility is the need.** Wants: a small
`blockingIo { }`/repository helper now; the phase earns its keep only with
the v1.0 scheduler.

### P4 — Typed path params don't exist (F-T4)

Every id-taking endpoint repeats `param("id")?.toLongOrNull()` + a
hand-built 404. Three endpoints in one file = three copies. Wants: typed
param access (`match.long("id")`) and/or a route-level converter that 404s
centrally.

### P5 — HTML ergonomics are raw (F-H1, F-H2, F-H3)

String-builder templates work but put `htmlEscape` discipline on every
interpolation site (one forgotten call = XSS); redirects are hand-built
302s + Location headers; HTML apps must remember to swap the error
renderer or their 404 pages are JSON. Wants: a tiny `html { }` builder
that escapes *by default* (unescaped as the explicit opt-out), a
`redirect()` helper, and the P1 preset taking a "site vs API" flavor.

### P6 — Small cuts (each minor, together a mood)

- Apps that log must know to add `slf4j-api` themselves (F-W3 — correct
  per ADR 0015, but nothing says so; a "writing an app" doc gap).
- `EnqueueSystem` needed a fully-qualified `HttpResponseComponent::class`
  in its filter — `without`-filters on framework types are common enough
  that the import noise registers.
- In-memory dedup/session/note stores: every app invents the same
  ConcurrentHashMap patterns; fine, but a doc'd idiom would help.
- No request-scoped way to time-limit *one* system (only the whole
  pipeline).

## What went *right* (worth saying, same honesty)

- The webhook HMAC flow is the framework at its best: raw bytes (ADR 0037)
  → AUTHENTICATION attaches `VerifiedHook` → downstream trusts components,
  not headers. Zero fights.
- Error-as-data composed perfectly in all three apps — 404/401/400 paths
  needed no new mechanism anywhere.
- Forms + redirect + escaped rendering: the v0.6–v0.8 features held up
  under real use; the XSS test (`<b>bold?</b>` note) arrived escaped.
- SQLite CRUD worked first try once wired — the pain is wiring, not
  behavior.

## Suggested v0.9 (for decision, not decided)

1. **Pipeline preset + `validate()`** (P1) — the highest-leverage fix.
2. **Background work primitive** (P2) — design fork: worker pool owned by
   `HttpServer` vs standalone; drain semantics.
3. **Typed path params** (P4) + **redirect/html helpers** (P5) — small.
4. **`blockingIo` helper + DB guidance doc** (P3).
5. Netty Tier-A adoptions (ADR 0044) slot in where scenarios confirmed
   them: none of the three apps needed multipart/compression — those stay
   queued behind the two defect fixes.
