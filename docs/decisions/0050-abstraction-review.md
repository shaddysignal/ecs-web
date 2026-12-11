# 0050 — The abstraction review: what was cut, what stays, and why

**Date:** 2026-12-11 · **Status:** accepted (every fork user-decided)

## Context

The user asked for every large abstraction to be questioned, with a 2–4x
code reduction as the target. Each abstraction got one test: *does it earn
its lines* — by a caller, by a capability nothing else provides, or by the
design the project is heading toward. Findings went to the user as options
before any change.

## Cut

- **System ceremony** → function systems and `each` (ADR 0049).
- **`TransportProvider`**: a sealed interface with three objects, each
  repeating four near-identical members. The subtypes differed only in
  *values* — which IO handler, which channel class — and nothing ever
  matched on the subtype. That is a table, so it became one class,
  `Transport`, with three instances.
- **`HttpChannelInitializer`**: four classes threading the same three
  parameters, and two handler stacks sharing three of four lines. Now one
  class and one `addRequestStack(codec, zeroCopy)`; HTTP/1.1 and each
  HTTP/2 stream differ only in the codec in front (ADR 0030's point, now
  visible in the code).
- **HEAD handling**: repeated inside each of the three body writers; now
  one branch before the body `when`.
- **Drain logic**: the same wait-with-timeout in `HttpServer` and
  `BackgroundWorkers`; now `awaitChildren(scope, timeout)`.
- **`ResponseFormat` enum**: a second representation of the
  `JsonRequested`/`HtmlRequested` markers, plus a `when` to convert. Now a
  one-level `sealed interface ResponseFormat : Component` over the markers
  themselves.
- **`SessionStore.save`**: no caller anywhere. Removed.
- **`blockingIo`** existed and its own framework did not use it;
  `StaticFileSystem` and the todo example now do.

No dedup introduced a base class (the user's condition): hierarchies were
flattened or replaced by functions.

## Kept, and why

- **The preset's slots, `replace()` and report** (ADR 0045). The review
  proposed deleting them: `replace()` had no caller outside its own test.
  The user's objection — a framework's extension points legitimately
  precede their users — is right, with a refinement: the test for such a
  point is a realistic example, not a caller count. Analysis showed where
  `replace()` is real: for opt-in slots it is equivalent to "don't enable,
  pass your own" (position comes from the system's phase and priority), but
  for the always-on `NOT_FOUND` and `ERROR_RENDERING` it is the only way to
  swap or remove the default. `html-site` now replaces `NOT_FOUND` with a
  branded page, and the main `app` runs on the preset, so `cors`,
  `sessions`, `negotiation` and `metrics` have a user too.
- **Generational ids, per-world salts, recycling, `isolated` systems**
  (ADR 0004/0007/0033). Under world-per-request none has a production
  user: one entity, never despawned. The user's ruling: the shared,
  long-lived world (ROADMAP v1.0, ADR 0012 option 1) is the design
  *target*; world-per-request is the temporary solution, and a temporary
  solution is not what the kernel gets optimised for. These features are
  that target's prerequisites; their design is unchanged.

## What the review found besides bloat

1. **An unexercised extension point was broken.** Writing the `html-site`
   example showed `replace(NOT_FOUND, custom)` refused to build: validation
   looks for the `NotFoundSystem` class and excused only *removed* slots.
   Fix (user-selected): an overridden slot — removed or replaced — is the
   app's responsibility and is not reported as missing.
2. **Static files hung over TLS with `http2 = false`.** Zero-copy
   (`sendfile`) was enabled on every non-ALPN path, including TLS, where
   the TLS handler must see the bytes to encrypt them. Hidden because
   `http2` defaults to true and the one TLS file test used the default.
   After the dedup the rule is a single expression: zero-copy iff there is
   no TLS (ADR 0031). Regression test added.
3. **The dedup itself broke once.** The first shared drain helper was an
   extension on `CoroutineScope` that read `coroutineContext` inside
   `runBlocking { withTimeoutOrNull { … } }` — where the implicit receiver
   is the *inner* scope, so it joined the waiter's own childless job and
   returned at once. Three drain tests caught it. The scope is now an
   explicit parameter.
4. **A naming leak, recorded and not fixed:** `ExecutionPhase` lives in
   `core.ecs` but its entries (`ROUTING`, `AUTHENTICATION`, `RESPONSE`) are
   HTTP vocabulary — the one place the "ECS knows nothing about HTTP"
   principle (ADR 0014) holds for imports but not for words.

## The target, honestly

| | Code lines before → after | Factor |
|---|---|---|
| A simple system declaration | ~13 → ~4 | ~3x |
| `app` | 197 → 106 | 1.9x |
| examples | 353 → 257 | 1.4x |
| `core` main | 1,632 → 1,558 | 1.05x |

(Comments and imports excluded.) 2–4x was reached where the code was
ceremony. `core` barely moved, for three reasons: its largest candidate
(the preset, ~115 lines) was a deliberate keep; the kernel is north-star
work; and what remains — routing, CORS, static files, the Netty bridge — is
dense protocol logic, where a 2x cut means deleting features. Bloat is
lines that *restate* something; lines that each say something new are just
the program.

## Revisit when

- The shared world lands: re-run this review against it — `World`'s
  per-request allocation pattern and the per-request `EntityCommands` are
  the temporary solution's cost and should be questioned then.
- A second hand-written `HttpResponseComponent` constructor, route-pattern
  segment type or CORS header branch is added: those were seen and left
  (small, outside the agreed scope) — `RoutePattern`'s private `Segment`
  hierarchy, the three near-identical `HttpResponseComponent` constructors,
  `CorsSystem.grantHeaders`' duplicated branches.
- `ExecutionPhase` grows a non-HTTP transport's phases: move the enum's
  vocabulary out of `core.ecs`.
