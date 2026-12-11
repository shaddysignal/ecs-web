# ecs-web Roadmap

What this framework is trying to become, in deliberate stages. Companion to
[TODO.md](TODO.md) (the working checklist) and [docs/decisions/](docs/decisions/)
(why each fork went the way it did).

## Vision

A small, honest Kotlin web framework where **the request pipeline is an
Entity-Component-System**: requests are entities, everything learned about a
request is a component, and all behavior lives in phase-ordered, filter-driven
systems. Two audiences on purpose:

1. **Users** get middleware-without-a-middleware-chain: features compose by
   attaching components and filtering on them, never by wrapping call chains.
2. **Learners** get a codebase where every design decision has an ADR, a quiz
   bank, and measured performance claims.

## Principles (the constitution)

- **Data on entities, behavior in systems, scheduling in the pipeline** — no
  lifecycle hooks, no handlers hiding inside data (ADR 0009, 0018).
- **The ECS knows nothing about HTTP** — transports are adapters; the
  dependency arrow points one way (ADR 0014).
- **Applications see only framework types** — third-party vocabularies
  (Netty's, today) stop at the adapter; the example app compiling with zero
  `io.netty` imports is a standing invariant (ADR 0021).
- **Mutation is buffered, phases are barriers** — correctness by construction,
  not convention, wherever a module boundary lets the compiler enforce it
  (ADR 0002, 0011).
- **Measure before optimizing** — performance claims cite JMH numbers
  (ADR 0017); dependencies follow usage (ADR 0005).
- **Decisions are documented when made, revisited when their trigger fires** —
  every ADR carries a "revisit when".

## Where we are — v0.1, the walking skeleton (2026-08-26)

Netty HTTP/1.1 (epoll/kqueue/nio auto-selected) → coroutine bridge →
world-per-request pipeline over 8 phases → routing that attaches typed
components → JSON responses → correlation ids in logs and headers. Quality
floor: 42 tests (unit → EmbeddedChannel → real socket), detekt, CI, JMH
baseline (~2.2–2.6 µs framework overhead per request). Seventeen ADRs.

## v0.2 — Ergonomics & requests-in-full ✅ (2026-08-27)

The goal: a small REST service is *pleasant*, not just possible.

- [x] **Typed request bodies**: `jsonBody<T>()` / `jsonBodyOrNull<T>()`;
  malformed JSON → 400 via an error component, never an exception →
  [ADR 0022](docs/decisions/0022-error-components-and-typed-bodies.md)
- [x] **Response headers** on `HttpResponseComponent`; framework-owned
  headers (contentType, correlation id) win over component entries →
  [ADR 0024](docs/decisions/0024-response-headers-and-route-dsl.md)
- [x] **Error components**: `ErrorComponent` + `ErrorRenderingSystem`
  (renders last, wins by buffer order — zero new mechanism) →
  [ADR 0022](docs/decisions/0022-error-components-and-typed-bodies.md);
  per-route error mapping deferred to v0.3
- [x] **Request timeouts**: `withTimeout` deadline, 503, the
  `TimeoutCancellationException`-vs-`CancellationException` distinction →
  [ADR 0023](docs/decisions/0023-deadlines-and-draining.md)
- [x] **Graceful shutdown draining**: stop accepting → join
  `SupervisorJob.children` (bounded) → cancel stragglers →
  [ADR 0023](docs/decisions/0023-deadlines-and-draining.md)
- [x] **Route groups / DSL** (`routes { group("/api") { … } }`) — sugar with
  the no-new-semantics rule →
  [ADR 0024](docs/decisions/0024-response-headers-and-route-dsl.md)

## v0.3 — Production trimmings ✅ (2026-08-27)

- [x] **Metrics as systems**: `MetricsRecordingSystem` in a new
  `OBSERVABILITY` phase (sees final responses, error renders included);
  route-template labels (bounded cardinality); LongAdder registry;
  `/metrics` endpoint — the thesis working →
  [ADR 0025](docs/decisions/0025-metrics-as-systems.md)
- [x] **TLS**: `TlsConfig(certChain, key)` PEM pair, JDK provider, eager
  context build, SslHandler first; BoringSSL deferred behind benchmarks →
  [ADR 0026](docs/decisions/0026-tls.md)
- [x] **Structured logging**: `logback-json.xml` profile on logback's
  built-in JsonEncoder; zero code changes →
  [ADR 0027](docs/decisions/0027-structured-logging.md)
- Static files and HTTP/2 → moved to v0.4: both need the response model to
  grow beyond `body: String` (bytes, then streams) — one redesign, done
  once, not squeezed in twice.

## v0.4 — The body model grows up ✅ (2026-08-27)

- [x] **Bytes-first response body**: `body: ByteArray` + String convenience
  constructor + `bodyText`; no longer a data class (ByteArray breaks
  structural equality) → [ADR 0028](docs/decisions/0028-bytes-first-body.md)
- [x] **Static files**: `StaticFileSystem` — layered traversal defense
  (lexical + real-path), uniform 404s, size cap, `Dispatchers.IO` for the
  blocking read → [ADR 0029](docs/decisions/0029-static-files.md)
- [x] **HTTP/2**: ALPN over TLS with http/1.1 fallback; each h2 stream
  translated to the *same* aggregator+handler stack — zero framework changes
  above the adapter → [ADR 0030](docs/decisions/0030-http2-alpn.md)
- BoringSSL still deferred behind benchmarks (ADR 0026/0030).

## v0.5 — Streaming & polish ✅ (2026-08-27; all four design forks user-decided)

- [x] **Sealed `ResponseBody`** (Bytes/FileBody): zero-copy `FileRegion` on
  plaintext h1, chunked under TLS/h2; static size cap removed — files never
  enter system memory → [ADR 0031](docs/decisions/0031-sealed-body-and-streaming.md)
- [x] **Conditional requests**: ETag (size-mtime) + Last-Modified + 304 flow;
  first user-triaged detekt finding landed here →
  [ADR 0032](docs/decisions/0032-conditional-requests.md)
- [x] **Salted generations**: cross-world stale handles miss loudly
  (quiz-round-3 finding, closed) →
  [ADR 0033](docs/decisions/0033-salted-generations.md)
- [x] **Per-route error mapping**: marker-filtered renderers over
  `RENDER_LAST` headroom — zero new API →
  [ADR 0034](docs/decisions/0034-marker-filtered-error-renderers.md)
- [x] **JMH re-run**: ~5.7 µs/request (was 2.2 µs at v0.1); delta dominated
  by the per-request `withTimeout` timer — recorded in ADR 0031, lever noted,
  not optimized (measure-first).
- SSE moved to v0.6 (user decision — deserves an unhurried coroutines-Flow
  pass).

## v0.6 — Rendering as a pipeline stage ✅ (2026-08-27; user-driven theme)

The user's design questions (why is the error renderer's format welded to
its slot? how would a cookie pick the response format?) re-scoped this
version; SSE moved to v0.7.

- [x] **`ErrorRenderer` strategy**: slot/scope/format as independent
  constructor axes; framework-provided JSON + HTML renderers →
  [ADR 0035](docs/decisions/0035-error-renderer-strategy.md)
- [x] **Compute/render split (opt-in)**: result components + renderer
  systems; fused style stays legal →
  [ADR 0036](docs/decisions/0036-rendering-pipeline.md)
- [x] **Format negotiation**: param → cookie → Accept → default, decided
  once, dispatched via marker types (value→type promotion)
- [x] **Cookie parsing** on `HttpRequestComponent` (Netty decoder, lazy)
- [x] **404 became data**: `NotFoundSystem` attaches `ErrorComponent` from
  POST_PROCESSING (buffer-visibility forced the phase move) — 404s now
  negotiate like every error
- [x] **XSS discipline**: `htmlEscape` + attack tests on both HTML renderers

## ⚠ Planning checkpoint (2026-08-27) — resolved by user decision

The gap analysis ([docs/GAPS.md](docs/GAPS.md)) re-prioritized everything:
v0.7 = protocol correctness, v0.8 = state & sessions, then **another audit —
this time scenario-driven**: implement realistic user scenarios end-to-end
to feel where the framework hurts, not just where it's incomplete.

## v0.7 — Protocol correctness ✅ (2026-08-27)

- [x] **Bytes request bodies** + declared-charset decoding →
  [ADR 0037](docs/decisions/0037-bytes-request-bodies.md)
- [x] **HEAD** as GET-without-body (router fallback + transport strip) →
  [ADR 0038](docs/decisions/0038-method-semantics.md)
- [x] **405 + Allow** (ErrorComponent gained headers); plain OPTIONS → 204 +
  Allow → [ADR 0038](docs/decisions/0038-method-semantics.md)
- [x] **CORS**: policy + PRE_ROUTING system + post-pipeline grant merge (so
  even 404s carry it) → [ADR 0039](docs/decisions/0039-cors.md)
- [x] **Conformance suite** (`HttpConformanceTest`) + pins for encoded-slash
  and trailing-slash semantics.

## v0.8 — State & sessions ✅ (2026-08-27; session model user-selected)

- **Set-Cookie API** (typed cookie with attributes; multi-header correctness).
- **Forms**: `application/x-www-form-urlencoded` first; multipart later.
- **Auth primitives**: principal component, auth-scheme hooks for the
  AUTHENTICATION phase; session component riding on cookies.
- Ops sprinkle: `IdleStateHandler` (slowloris), configurable aggregator cap.

## Scenario audit ✅ (2026-08-27) → [docs/AUDIT-SCENARIOS.md](docs/AUDIT-SCENARIOS.md)

Three live probe apps under `examples/` (todo-api + SQLite, html-site,
webhook-relay). Top pain, ranked: P1 pipeline-wiring liturgy (preset +
validate() wanted), P2 background work has no story, P3 DATABASE phase is
ceremony without batching (utility helper wanted instead), P4 typed path
params, P5 HTML ergonomics. Also: what went right — HMAC-over-raw-bytes,
error-as-data, and forms/redirect held up with zero fights.

## v0.9 — audit remedies ✅ (2026-08-28; preset design user-specified)

1. [x] `standardPipeline { }`: named slots, targeted `replace()`/removal,
   validating build with report + debug image; standalone
   `validateHttpPipeline` → [ADR 0045](docs/decisions/0045-standard-pipeline.md)
2. [x] `BackgroundWorkers`: bounded queue, drain-on-close, composable
   lifecycle (`workers.use { server.use { } }`) →
   [ADR 0046](docs/decisions/0046-background-workers.md)
3. [x] Typed path params (`long`/`int`), `redirect()`, `htmlResponse()`,
   `blockingIo { }` → [ADR 0047](docs/decisions/0047-audit-fixes.md)
4. [x] ADR 0044 defects fixed: DateFormatter (RFC 850/asctime dates honored,
   `Date` header added), decoderResult → 400 →
   [ADR 0047](docs/decisions/0047-audit-fixes.md)
5. All three example apps rewritten onto the preset — the wiring liturgy is
   gone from every `main()`.

## v0.10 — Live responses ✅ (2026-08-28; theme user-selected)

- [x] `ResponseBody.Chunks(Flow<ByteArray>)`: awaited-write backpressure,
  disconnect→producer cancellation (pinned by a real-socket E2E), chunked
  transfer, stream-vs-deadline boundary, mid-stream failure = close →
  [ADR 0048](docs/decisions/0048-live-responses.md)
- [x] SSE: `SseEvent` encoding + `sseResponse()` + `keepAlive()` heartbeats
  (the idle-timeout interplay, documented)
- [x] `AccessLogSystem` (OBSERVABILITY; preset slot `accessLog = true`)

## Abstraction & lint review ✅ (2026-12-11; every fork user-decided)

Not a version: a sweep of what already shipped, against "does it earn its
lines" and against detekt's full rule set.

- [x] **Function systems**: `system<A>(phase) { a -> … }` + `each<A>` +
  `priority` default; `app` and all examples rewritten (app 197 → 106 code
  lines); no measurable JMH cost →
  [ADR 0049](docs/decisions/0049-function-systems.md)
- [x] **Dedups**: `Transport` as a table, one request stack for h1/h2, one
  HEAD branch, one drain helper; `ResponseFormat` enum and
  `SessionStore.save` gone. **Kept on purpose**: the preset's
  `replace()`/report (now used by `html-site`; the main app runs on the
  preset) and the kernel's ids/salts/`isolated` →
  [ADR 0050](docs/decisions/0050-abstraction-review.md)
- [x] **Two defects found by the review**: `replace()` on an always-on slot
  refused to build; static files hung over TLS with `http2 = false` → both
  fixed with regression tests (ADR 0050)
- [x] **Lint**: gate is `build detektMain detektTest` (type-resolved),
  `detekt-formatting` added, a curated opt-in rule set including an
  architecture gate for ADR 0014 →
  [ADR 0051](docs/decisions/0051-quality-gates-type-resolution-formatting.md)

## ⚠ Planning checkpoint #2 (2026-08-28) — audit #3, pending user decision

RFC + framework-parity sweep ([docs/GAPS.md](docs/GAPS.md), top section)
found two probed RFC violations (missing-Host accepted; absolute-form
targets 404), a cache-correctness bug (no Vary on negotiated responses),
and the security/DX clusters real frameworks ship (CSRF, security headers,
auth schemes, rate limiting; a published test-kit). Suggested shaping:
v0.11 conformance, v0.12 security & identity, v0.13 DX — awaiting
prioritization.

## Later (displaced, still wanted)

- Range requests; Cache-Control policy.
- Multipart/compression (ADR 0044 Tier A, unconfirmed by scenarios so still
  queued); WebSockets (Tier C) when bidirectional gets a consumer.

## v1.0 — The parked ambition (ADR 0012's revisit clause)

**Direction (user, 2026-12-11):** this is the design *target*, not an
optional extra. World-per-request is the temporary solution; kernel
features are judged against the shared world, and the temporary solution
is not what gets optimised (ADR 0050).

**The shared-world ticking scheduler.** All in-flight requests live as
entities in one world; each tick runs each phase over every entity currently
in it; DATABASE-phase systems see *all* pending lookups at once and batch
them. This is where ECS-for-web stops being an architecture experiment and
starts being a performance thesis. Gated on a measured workload where
batching wins (the honest trigger written into ADR 0012). Prerequisites the
codebase has been quietly accumulating:

- Systems already declare phase + filter and mutate only through buffers —
  they survive the scheduler swap unchanged (the design's escape hatch).
- Per-entity phase tracking, response correlation back to channels, and tick
  latency budgeting — the new machinery, each deserving its ADR.
- Storage upgrade to sparse sets if entity counts demand it (ADR 0008's
  documented upgrade path), and scheduler-*inferred* isolation from filters
  replacing the trust-based `isolated` flag (ADR 0003/0004's ambition).

## Non-goals

- **Annotation/reflection magic** (`@GetMapping`-style): routing stays
  explicit data — inspectable, testable, no classpath scanning.
- **Blocking-IO compatibility layers**: coroutines end to end.
- **Being Spring**: no DI container, no configuration framework — the app
  wires its pipeline in `main`, and that's a feature.
- **HTTP/1.1 pipelining** (out-of-order responses accepted; browsers don't
  pipeline — ADR 0013).

## The educational thread, forever

Every milestone lands with ADRs for its decisions, quiz questions for its
concepts, and JMH deltas for its performance claims. The quiz history in
[docs/QUIZ.md](docs/QUIZ.md) tracks what stuck.
