# ecs-web — Improvement Plan

Goal of the project (as read from the code): an experimental HTTP framework on Netty
where request processing is modeled as an **Entity-Component-System** — each request
becomes an entity, request data (context, auth, validation results, …) are components,
and the pipeline phases (`PRE_ROUTING` → … → `RESPONSE`) are systems executed by a
`SystemPipeline`.

## Phase 0 — Make it build (blocking everything else)

- [x] Fix broken import in `app/src/main/kotlin/App.kt` — now `io.ecsweb.root.HttpServer`
- [x] Remove duplicate `EntityCommands` — kept the `World`-backed one → [ADR 0002](docs/decisions/0002-entity-commands-lives-with-world.md)
- [x] `FilteredSystem` deleted instead of fixed — filtering becomes the scheduler's job once component storage exists → [ADR 0003](docs/decisions/0003-defer-entity-filtering.md)
- [x] Fix `SystemPipeline.execute` — `coroutineScope { }` per phase as barrier + `World.entities()` snapshot accessor → [ADR 0004](docs/decisions/0004-pipeline-phase-execution.md), [ADR 0002](docs/decisions/0002-entity-commands-lives-with-world.md)
- [x] Toolchain: pinned daemon JVM via `gradle/gradle-daemon-jvm.properties` (Gradle daemon JVM criteria); plain `./gradlew build` now works on a Java-11-default machine → [ADR 0001](docs/decisions/0001-pin-build-jvm-with-daemon-jvm-criteria.md)
- [x] CI: GitHub Actions runs `./gradlew build detekt` on pushes to main and PRs → [ADR 0016](docs/decisions/0016-quality-gates.md)

## Phase 1 — Clean out template leftovers ✅

- [x] Deleted `Utilities.kt` (`Printer`) + its test; also dropped the now-unused kotlinx-datetime/serialization deps and plugin ("dependencies follow usage") → [ADR 0005](docs/decisions/0005-module-layout-and-template-cleanup.md)
- [x] Deleted `DiscardServerHandler` and empty `EntryPoint` → [ADR 0005](docs/decisions/0005-module-layout-and-template-cleanup.md)
- [x] Rewrote `README.md` — actual goal, architecture sketch, run instructions, links to ADRs/quiz
- [x] Renamed module `root` → `core`; packages now `io.ecsweb.core.*` → [ADR 0005](docs/decisions/0005-module-layout-and-template-cleanup.md)
- [x] Moved request models to `io.ecsweb.core.model` with package-matching directories → [ADR 0005](docs/decisions/0005-module-layout-and-template-cleanup.md)
- [x] Replaced `netty-all` with fine-grained artifacts (`netty-handler`, `netty-codec-http`, epoll/kqueue classes + `runtimeOnly` natives via classifiers); verified by booting the server → [ADR 0006](docs/decisions/0006-fine-grained-netty-artifacts.md)

## Phase 2 — Design the ECS core ✅

- [x] `World`: spawn/despawn + per-type component storage (`Map<KClass, Map<Entity, Component>>`), read API public, mutation API `internal` → [ADR 0008](docs/decisions/0008-component-storage-per-type-maps.md)
- [x] `Entity`: generational index packed into a `Long` value class + recycling allocator, replacing UUID → [ADR 0007](docs/decisions/0007-generational-entity-ids.md)
- [x] `Component`: now a pure-data marker; `onAttach`/`onDetach` removed → [ADR 0009](docs/decisions/0009-components-are-pure-data.md)
- [x] `EntityFilter`: type-based `with`/`without` sets; `optional` dropped (optionality belongs to fetch, not filter); `World.query` iterates the smallest storage; pipeline hands systems pre-filtered entities via `SystemContext` → [ADR 0010](docs/decisions/0010-typed-queries.md)
- [x] `SystemPipeline`: ordering bug fixed — sorted list per phase replaces `PriorityQueue.forEach` → [ADR 0004](docs/decisions/0004-pipeline-phase-execution.md)
- [x] `isolated` defined: concurrent within its phase, joined at the phase barrier (still self-declared; inferring it from filters is future work) → [ADR 0004](docs/decisions/0004-pipeline-phase-execution.md)
- [x] Error semantics decided: fail-fast — throwing system cancels phase siblings, that phase's command buffers are discarded unapplied, exception propagates; HTTP mapping (500 + despawn) is Phase 3's transport concern → [ADR 0011](docs/decisions/0011-system-context-and-error-semantics.md)
- [x] Systems get a `SystemContext` (world + pre-filtered entities + per-execution command buffer); `EntityCommands` implemented with immediate id reservation; `System` un-sealed (open extension point) → [ADR 0011](docs/decisions/0011-system-context-and-error-semantics.md)

## Phase 3 — Wire HTTP to ECS ✅

- [x] Requests flow through the ECS: `RequestProcessor` spawns a world+entity per request, runs the pipeline, reads `HttpResponseComponent` back (missing → 500) → [ADR 0012](docs/decisions/0012-world-per-request.md)
- [x] Netty↔coroutines bridge: server-owned `SupervisorJob + Dispatchers.Default` scope, copy-out-of-ByteBuf before async, thread-safe write-back → [ADR 0013](docs/decisions/0013-netty-coroutine-bridge.md)
- [x] `RequestContext`/`RequestObject` deleted; `HttpRequestComponent` built on `QueryStringDecoder` (URL-decoding, multi-value params for free) → [ADR 0014](docs/decisions/0014-request-response-as-components.md)
- [x] `exceptionCaught` closes on wire errors; pipeline errors map to 500 with the connection kept alive → [ADR 0013](docs/decisions/0013-netty-coroutine-bridge.md)
- [x] Keep-alive honored (`HttpUtil.isKeepAlive` / `setKeepAlive`; close-after-write on `Connection: close`), tested via `EmbeddedChannel`
- [x] `HttpServer.start` blocks by documented contract; `AutoCloseable.close()` for shutdown; ephemeral-port support (`start(0)` + `port`); app installs its own shutdown hook (framework installs none)
- [x] HTTP layer moved to `io.ecsweb.core.http`; dependency direction http → ecs only

## Phase 4 — Quality infrastructure ✅

- [x] Real tests: ECS core (Phase 2: 17 tests), HTTP layer (Phase 3: `EmbeddedChannel` handler tests, `RequestProcessor` tests, E2E over a real socket — 26 total)
- [x] Logging: `core` → slf4j facade, `app` → logback (`runtimeOnly` + `logback.xml`); Netty auto-routes into it; wire logging demoted to DEBUG → [ADR 0015](docs/decisions/0015-logging-facade.md)
- [x] Static analysis: detekt via the convention plugin, defaults + small documented-override config; first findings triaged (fix / justify-suppress / config) → [ADR 0016](docs/decisions/0016-quality-gates.md)
- [x] Benchmarks: JMH source set in `core` (`./gradlew :core:jmh`); baseline ≈ 2.2–2.6 µs per full pipeline pass → [ADR 0017](docs/decisions/0017-jmh-benchmarks.md)

## Next (beyond the original plan) ✅ → continues in [ROADMAP.md](ROADMAP.md)

- [x] Router: routes attach typed components, systems filter on them; `RoutePattern` (literals, `{param}`, trailing wildcard), first-match-wins, `NotFoundSystem` as a filter on absence → [ADR 0018](docs/decisions/0018-routes-attach-components.md)
- [x] JSON responses: `jsonResponse()` inline helper; serialization runtime as `api`, compiler plugin in `app`; Netty HTTP types honestly declared `api` → [ADR 0019](docs/decisions/0019-json-and-api-dependencies.md)
- [x] Correlation ids: `X-Request-Id` honored-or-minted in the handler, `CorrelationIdComponent` on the entity, `MDCContext` carrying it across coroutine thread hops, echoed on responses → [ADR 0020](docs/decisions/0020-correlation-ids-and-mdc.md)
- [ ] The parked ambition: shared-world ticking scheduler with cross-request batching → now the v1.0 section of [ROADMAP.md](ROADMAP.md), gated by [ADR 0012](docs/decisions/0012-world-per-request.md)'s revisit clause

- [x] Framework-own API vocabulary: `HttpMethod`/`HttpStatus`/`HttpHeaders` value/immutable types; Netty confined to the transport adapter; app has zero `io.netty` imports and `netty-codec-http` is `implementation` again → [ADR 0021](docs/decisions/0021-framework-own-http-vocabulary.md)

## Abstraction & lint review (2026-12-11) ✅

- [x] Function systems (`system<A>`, `each<A>`, `priority` default); `app` + examples rewritten → [ADR 0049](docs/decisions/0049-function-systems.md)
- [x] Dedups (`Transport`, request stack, HEAD branch, drain helper, `ResponseFormat`, `SessionStore.save`); preset API and ECS kernel kept by decision; two defects fixed → [ADR 0050](docs/decisions/0050-abstraction-review.md)
- [x] Gate is `./gradlew build detektMain detektTest`; `detekt-formatting`; curated opt-in rules → [ADR 0051](docs/decisions/0051-quality-gates-type-resolution-formatting.md)
- [ ] Shutdown gap (found via a flaky drain test, 2026-12-11): a request that has arrived on an open connection but is not yet launched when `close()` starts is dropped silently — the drain only sees launched coroutines, and `scope.launch` on the cancelled scope does nothing. Decide what such a request gets (503? wait for connection quiescence?) — extends [ADR 0023](docs/decisions/0023-deadlines-and-draining.md)
- [ ] Seen and left (small, outside the agreed scope): `RoutePattern`'s `Segment` hierarchy, `HttpResponseComponent`'s three constructors, `CorsSystem.grantHeaders` branches, HTTP vocabulary in `core.ecs.ExecutionPhase` (ADR 0050 "revisit when")

Further feature planning lives in [ROADMAP.md](ROADMAP.md) (v0.2 ergonomics, v0.3 production trimmings, v1.0 ambition).

## Quality snapshot (2026-08-26)

- **Does not compile** (6 errors + broken import in `app`).
- ECS layer is a skeleton: `World`, `EntityCommands`, `EntryPoint` are empty; filtering and pipeline execution are non-functional sketches.
- HTTP layer is a working minimal Netty hello-world with a nice touch: `TransportProvider` (epoll/kqueue/nio auto-selection) is genuinely well done.
- Roughly half the files are unmodified template leftovers.
- Build setup (version catalog, convention plugin, config cache) is solid and modern.
