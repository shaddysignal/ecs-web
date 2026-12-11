# Quiz bank

Self-test questions, grouped by the ADR they come from. Answers are collapsed —
try to answer out loud before expanding. Ask Claude to "quiz me" for an
interactive round; results of past rounds are tracked at the bottom.

**Anki:** [docs/QUIZ.anki.txt](QUIZ.anki.txt) is the importable export
(format matches the original hand export — stable `ecsweb-quiz-qN` guids, so
scheduling survives re-imports). Regenerate with
`python3 scripts/export-anki.py` after any change here, then re-import in
Anki with "Update existing notes".

## ADR 0001 — Build JVMs

**Q1.** A Gradle build involves three kinds of JVM. Name them and say which one
`jvmToolchain(21)` actually controls.

<details><summary>Answer</summary>
Launcher JVM (runs <code>gradlew</code>), daemon JVM (executes build logic,
including <code>buildSrc</code> and plugins), and toolchain JVMs (compile/test
the production code). <code>jvmToolchain</code> controls only the last one.
</details>

**Q2.** Why did the build fail on Java 11 even though the Foojay resolver plugin
was installed and toolchains were set to 21?

<details><summary>Answer</summary>
The failure was in the <em>daemon</em>: the Kotlin Gradle plugin requires
Java 21 to even load, and it runs inside the daemon before toolchain
provisioning is relevant. Foojay only resolves toolchains (and, with daemon JVM
criteria, the daemon JDK download URLs).
</details>

**Q3.** What does `gradle/gradle-daemon-jvm.properties` buy over documenting
`JAVA_HOME` in the README?

<details><summary>Answer</summary>
The requirement is machine-checkable and versioned: any clone builds with plain
<code>./gradlew build</code>; Gradle locates or downloads a matching JDK for the
daemon. README instructions rely on every human and CI config remembering.
</details>

## ADR 0002 — Command buffers & encapsulation

**Q4.** Why must systems not mutate the `World` directly while the pipeline runs?
Give both the single-threaded and the concurrent reason.

<details><summary>Answer</summary>
Single-threaded: systems iterate entity collections; structural mutation during
iteration invalidates the iteration (missed/duplicated entities,
<code>ConcurrentModificationException</code>). Concurrent: isolated systems in
the same phase would race on shared storage — unsynchronized writes.
</details>

**Q5.** What is the command-buffer pattern, and at what moment do buffered
commands get applied in our design?

<details><summary>Answer</summary>
Systems record intents (spawn, despawn, attach, detach) into
<code>EntityCommands</code> instead of mutating storage; the scheduler applies
them at the phase boundary — the <code>coroutineScope</code> barrier where no
system is running.
</details>

**Q6.** `World.entities()` returns a copy instead of the internal list. What
guarantee does that preserve, and what does it cost?

<details><summary>Answer</summary>
No code outside <code>World</code> can mutate storage, so "mutations only at
phase boundaries" is compiler-enforced, and systems iterate a stable snapshot.
Cost: an O(n) copy per call — acceptable now, revisited with Phase 2 queries.
</details>

## ADR 0003 — Filtering belongs to the scheduler

**Q7.** `EntityFilter.with` holds component *instances*. Why can't instance
lists express what a filter needs to say?

<details><summary>Answer</summary>
A filter asks "does the entity have <em>a</em> component of type C" — a
question about types. An instance list could only ever be compared by identity
or equality against specific objects, which is meaningless for matching
arbitrary entities. Phase 2 switches to component types
(<code>KClass&lt;out Component&gt;</code>).
</details>

**Q8.** Why was `FilteredSystem` deleted rather than fixed?

<details><summary>Answer</summary>
Filtering can't be implemented until component storage exists, and a base class
is the wrong layer anyway: the scheduler needs the filter declarations to feed
systems matching entities <em>and</em> to reason about parallelism across
systems — which no per-system base class can see. It was also dead code: the
pipeline called <code>execute</code> directly.
</details>

**Q9.** In mature ECS frameworks, what second purpose do system queries/filters
serve besides selecting entities?

<details><summary>Answer</summary>
They declare data access, letting the scheduler infer which systems conflict
and safely run non-conflicting ones in parallel — replacing our hand-asserted
<code>isolated</code> flag with provable non-interference.
</details>

## ADR 0004 — Ordering & structured concurrency

**Q10.** The old code stored systems in a `PriorityQueue` and ran them with
`forEach`. What actually happened, and why is this bug especially nasty?

<details><summary>Answer</summary>
Heap iteration visits elements in backing-array (heap) order, not priority
order — only <code>poll()</code> is ordered. So priorities were honored only by
coincidence: it often <em>looks</em> right for small queues, passes casual
testing, and fails order-dependently in production (e.g. auth after business
logic).
</details>

**Q11.** We replaced the heap with a list sorted at registration. When is a
priority queue the right structure, and why isn't it here?

<details><summary>Answer</summary>
Heaps pay off for dynamic workloads — interleaved inserts and ordered removals.
Our schedule is built once at startup and iterated per request; sort once,
walk many times.
</details>

**Q12.** What three scheduling properties does wrapping each phase in
`coroutineScope { }` give us simultaneously?

<details><summary>Answer</summary>
(1) A legal parent scope for <code>launch</code> — structured concurrency;
(2) a phase barrier: the scope only returns when all isolated systems finish,
so phases can't overlap and command buffers have a safe apply point;
(3) failure propagation: one system throwing cancels its phase siblings and
surfaces the error instead of leaking orphan coroutines.
</details>

**Q13.** What does `isolated = true` promise today, and who verifies it?

<details><summary>Answer</summary>
It promises the system has no data conflicts with any other system in its
phase — and nobody verifies it; it's trust-based. The long-term plan is for the
scheduler to infer it from declared component access (ADR 0003 direction).
</details>

## ADR 0005 — Layout & cleanup

**Q14.** Why was the module name `root` a problem beyond aesthetics, and what
does the new name fix?

<details><summary>Answer</summary>
It collided with Gradle's real concept of the <em>root project</em>, making
build output and docs ambiguous, and it described the module's position in a
template rather than its role. <code>core</code> states the role: framework
core (HTTP transport + ECS machinery).
</details>

**Q15.** Kotlin doesn't require packages to match directories. Why adopt the
convention anyway — and what concrete mess did ignoring it cause here?

<details><summary>Answer</summary>
One canonical location per package keeps tooling, reviewers, and grep honest.
Ignoring it left <code>io.ecsweb.model</code> files in a bare
<code>model/</code> directory outside the package tree, invisible to anyone
navigating by package.
</details>

**Q16.** Deleting the template tests left the project with zero tests. Why is
that judged *better* than keeping them?

<details><summary>Answer</summary>
The tests exercised template demo code (<code>Printer</code>), not the project.
A green suite that tests nothing real manufactures false confidence — an
honest zero at least tells the truth. Real tests are a scheduled Phase 4 item.
</details>

**Q17.** "The dependency list is documentation." What does that mean, and what
did it imply when `Printer` was deleted?

<details><summary>Answer</summary>
A reader infers a module's nature from its dependencies; unused ones send
false signals (a serialization plugin with no <code>@Serializable</code>
classes). Deleting <code>Printer</code> removed the last usage of
kotlinx-datetime and kotlinx-serialization, so both — plus the compiler
plugin and the bundle — left the build. They return when JSON support lands.
</details>

## ADR 0006 — Netty dependencies

**Q18.** What is `netty-all`, and name two costs of depending on it in a real
service.

<details><summary>Answer</summary>
An aggregator pulling in every Netty codec, transport, and native binary.
Costs: bloated runtime classpath/jar; the build file stops documenting which
features are used (accidental coupling grows); larger CVE/audit surface.
</details>

**Q19.** Netty's epoll support is split into `transport-classes-epoll` and
`transport-native-epoll` (with a classifier). What is each, and which Gradle
configuration does each belong in?

<details><summary>Answer</summary>
<code>classes</code> = the JVM-side API (<code>EpollIoHandler</code> etc.) —
compile-time, so <code>implementation</code>. <code>native</code> = the
per-OS/arch JNI binary selected by classifier (e.g.
<code>linux-x86_64</code>) — never referenced by code, only loaded at
runtime, so <code>runtimeOnly</code>.
</details>

**Q20.** Why is compiling successfully not enough evidence after slimming a
dependency list, and how was this change actually verified?

<details><summary>Answer</summary>
<code>runtimeOnly</code> artifacts don't participate in compilation — a
missing one surfaces only at startup, or silently (e.g. epoll quietly falling
back to NIO). Verification: boot the server on the new classpath and hit it
over HTTP.
</details>

**Q21.** Version catalogs (TOML) can't express one thing this change needed.
What, and what's the workaround?

<details><summary>Answer</summary>
Classifiers. The catalog declares the plain module; the build script attaches
the classifier with <code>variantOf(libs.x) { classifier("linux-x86_64") }</code>.
</details>

## ADR 0007 — Generational entity ids

**Q22.** What two problems do generational indices solve that a plain
incrementing counter or a UUID each fail at?

<details><summary>Answer</summary>
Versus a plain counter with recycling: the generation prevents a stale handle
from aliasing a new entity that reused the index (the ABA problem). Versus a
UUID: recycling keeps the id space small and allocation nearly free — UUIDs
pay SecureRandom on every allocation to solve global uniqueness, a problem
process-local ids don't have.
</details>

**Q23.** Why was the old `Entity(id: UUID, version: Long)` internally
contradictory?

<details><summary>Answer</summary>
Versions exist to make <em>recycled</em> ids safe — but UUIDs are never
recycled. The two fields were copied from two different designs; together one
of them is always dead weight.
</details>

**Q24.** What does `@JvmInline value class Entity(packed: Long)` buy, and where
does the benefit quietly disappear?

<details><summary>Answer</summary>
At runtime an Entity is just a <code>long</code> — no allocation, no identity,
value equality. It boxes wherever it's used as a generic type argument — e.g.
as a <code>HashMap</code> key in our component storages.
</details>

## ADR 0008 — Storage layout

**Q25.** Why is `Map<Entity, Map<KClass, Component>>` — the "intuitive" layout —
exactly backwards for an ECS?

<details><summary>Answer</summary>
The dominant ECS operation is "all entities having component C". Entity-major
storage answers that only by scanning every entity; type-major storage
(<code>Map&lt;KClass, Map&lt;Entity, Component&gt;&gt;</code>) holds the answer
directly per type.
</details>

**Q26.** Name the four classic ECS storage strategies and why a web server
picks the simple one where a game engine wouldn't.

<details><summary>Answer</summary>
Entity-major maps, type-major maps, sparse sets, archetype tables. Games
iterate millions of entities 60×/sec, so sparse sets/archetypes pay off; a
server holds thousands of request entities touched a few times each —
constant factors dominate, and type-major maps already give queries the right
shape. Sparse sets remain a drop-in upgrade behind the same API.
</details>

**Q27.** What happens when you attach a component of a type the entity already
has, and why is that the rule?

<details><summary>Answer</summary>
It replaces the old one — one component per type per entity, the standard ECS
invariant. Storage is keyed by (type, entity), so multiplicity isn't even
representable; "modify" is expressed as attach-replacement.
</details>

## ADR 0009 — Pure-data components

**Q28.** Why do `onAttach`/`onDetach` hooks on components undermine both of the
pipeline's core promises?

<details><summary>Answer</summary>
Scheduling: hook code runs during command application at phase boundaries —
outside any declared phase/priority, invisible to isolation reasoning.
Composability: components with behavior know about their surroundings, while
ECS composability rests on components knowing nothing.
</details>

**Q29.** "React when a component appears/disappears" is a legitimate need. What
is the ECS-shaped way to serve it?

<details><summary>Answer</summary>
World-level observers or lifecycle <em>event components</em> consumed by
ordinary systems — the reaction stays inside the schedule instead of firing
from storage internals.
</details>

## ADR 0010 — Queries

**Q30.** Why did `optional` disappear from `EntityFilter`?

<details><summary>Answer</summary>
Optional components never affect which entities match — optionality belongs
to <em>fetching</em>, not filtering. Nullable
<code>world.get&lt;C&gt;(entity)</code> already is optional access; the field's
correct value was always "ignored".
</details>

**Q31.** `World.query` picks the smallest `with` storage to iterate. What does
that make query cost proportional to?

<details><summary>Answer</summary>
The number of entities having the <em>rarest</em> required component — not the
total number of live entities.
</details>

## ADR 0011 — SystemContext, buffers, errors

**Q32.** Why one command buffer per system execution instead of one shared
buffer per phase?

<details><summary>Answer</summary>
Isolated systems record commands concurrently — separate buffers need no
synchronization and no interleaving; applying them in registration order at
the barrier keeps mutation order deterministic even though isolated systems
finish in arbitrary order.
</details>

**Q33.** `commands.spawn()` returns an `Entity` immediately although the entity
isn't live yet. How, and why is that useful?

<details><summary>Answer</summary>
The id is <em>reserved</em> from the (synchronized) allocator at record time;
liveness and components arrive at apply time. The caller can reference the id
in follow-up commands or store it inside other components within the same
execution — Bevy's <code>Commands.spawn</code> design.
</details>

**Q34.** When a system throws mid-phase, what three things does the pipeline
guarantee?

<details><summary>Answer</summary>
Concurrent siblings in the phase are cancelled; the phase's buffers are
discarded unapplied (all-or-nothing per phase); the exception propagates to
the caller — response mapping is the transport layer's concern, not the
pipeline's.
</details>

**Q35.** Why did `System` stop being `sealed`, while `Command` inside
`EntityCommands` stayed sealed?

<details><summary>Answer</summary>
Sealed means "the module enumerates all cases" — right for
<code>Command</code>, whose <code>when</code> must be exhaustive; wrong for
<code>System</code>, the framework's open extension point that user modules
must implement.
</details>

**Q36.** How is "systems must not mutate the world directly" enforced, and for
whom?

<details><summary>Answer</summary>
<code>World</code>'s mutating methods are <code>internal</code>: modules
outside the framework can't call them at all (compiler-enforced), so external
systems must use <code>EntityCommands</code>. Inside the framework module it
remains a documented convention.
</details>

## ADR 0012 — World-per-request

**Q37.** What does world-per-request make trivially correct, and what does it
give up?

<details><summary>Answer</summary>
Concurrency: no two requests share a world, so cross-request synchronization
questions vanish. Given up: cross-request batching (e.g. one DATABASE tick
coalescing N pending lookups) — the ambitious shared-world/tick model, parked
but documented.
</details>

**Q38.** A full pipeline pass ends with no `HttpResponseComponent` on the
request entity. What status goes out, and why that one?

<details><summary>Answer</summary>
500. After a complete pass, "nothing answered" means the server's pipeline is
mis-wired (a router should have attached at least a 404) — a server-side gap,
not a client error.
</details>

**Q39.** Why does the future migration to a shared ticking world not require
rewriting systems?

<details><summary>Answer</summary>
Systems only declare phase/priority/filter and talk to the world through
<code>SystemContext</code> — a ticking scheduler could run the same systems
over a shared world; only the scheduler and world lifetime change.
</details>

## ADR 0013 — Netty ↔ coroutines

**Q40.** Why must `HttpRequestComponent.from(msg)` run *before* `scope.launch`,
not inside it?

<details><summary>Answer</summary>
<code>SimpleChannelInboundHandler</code> releases the request's pooled
<code>ByteBuf</code> when <code>channelRead0</code> returns. A coroutine
touching <code>msg</code> later would read a freed buffer
(<code>IllegalReferenceCountException</code> at best). Copy to plain immutable
data on the event-loop thread; the coroutine never sees Netty memory.
</details>

**Q41.** Why `SupervisorJob` in the server's scope rather than a plain `Job`?

<details><summary>Answer</summary>
With a plain Job, one uncaught request failure cancels the scope — permanently
killing request processing for the whole server. SupervisorJob keeps failures
per-child.
</details>

**Q42.** The response is written from a `Dispatchers.Default` thread, not the
event loop. Why is that safe?

<details><summary>Answer</summary>
<code>ctx.writeAndFlush</code> is explicitly thread-safe: it marshals the
write onto the channel's event loop itself.
</details>

**Q43.** Why does the handler's catch rethrow `CancellationException` instead
of turning it into a 500?

<details><summary>Answer</summary>
CancellationException is the mechanism of cooperative cancellation (e.g.
server shutdown cancelling the scope). Swallowing it makes the coroutine
uncancellable and breaks structured concurrency.
</details>

**Q44.** A wire-level error (`exceptionCaught`) closes the connection, while a
pipeline error answers 500 and keeps it open. Why the asymmetry?

<details><summary>Answer</summary>
A pipeline failure means the <em>request</em> failed but the transport is
healthy — answer and continue. A decode/I-O failure means the conversation
itself is broken; there's no coherent way to respond, so drop the connection.
</details>

## ADR 0014 — Requests as components

**Q45.** The fix for "the query parser doesn't URL-decode" was deletion, not
repair. What's the principle?

<details><summary>Answer</summary>
Don't hand-roll what the platform provides — especially parsers, where edge
cases are where bugs and CVEs live. Netty's <code>QueryStringDecoder</code>
(already a dependency) does decoding, multi-value keys, and the corner cases.
</details>

**Q46.** How do error pages get to overrule an earlier response without any
special mechanism?

<details><summary>Answer</summary>
The one-component-per-type rule: attaching an
<code>HttpResponseComponent</code> in a later phase <em>replaces</em> the
earlier one. Override semantics fall out of storage rules (ADR 0008).
</details>

**Q47.** Which way does the dependency between `io.ecsweb.core.http` and
`io.ecsweb.core.ecs` point, and why does the direction matter?

<details><summary>Answer</summary>
http → ecs, never the reverse. The ECS stays transport-agnostic (it could
schedule anything); the HTTP layer is an adapter. An ecs → http edge would
weld the framework to one transport.
</details>

## ADR 0015 — Logging

**Q48.** Why must `core` depend on `slf4j-api` but never on logback — and what
does `runtimeOnly` on the app's logback dependency express?

<details><summary>Answer</summary>
A library dictating the logging backend would fight the embedding
application (and other libraries) over it; the facade leaves the choice to
the app. <code>runtimeOnly</code> says: no code compiles against logback —
it's purely an implementation detail present at runtime.
</details>

**Q49.** How do Netty's internal logs end up in logback without any bridge
dependency?

<details><summary>Answer</summary>
Netty's <code>InternalLoggerFactory</code> auto-detects slf4j on the
classpath and routes through it; logback is slf4j's backend.
</details>

## ADR 0016 — Quality gates

**Q50.** The first detekt run produced six findings and three *kinds* of
response. Name the triage heuristic.

<details><summary>Answer</summary>
Fix the code when the tool is right; suppress locally with a written
justification when the code is right <em>here</em> (World's cohesive API,
the deliberate catch-alls); change the shared config when the code is right
<em>everywhere</em> (ReturnCount 2→3 for guard clauses).
</details>

**Q51.** Why does detekt live in the convention plugin instead of each module's
build script, and why CI instead of a git pre-push hook?

<details><summary>Answer</summary>
Convention plugin: every current and future module inherits the gate
automatically — per-module config is forgettable. CI: hooks are per-clone,
opt-in, and skippable; CI is shared and unskippable.
</details>

**Q52.** Detekt caught that `App.kt` violated the package-directory convention
adopted back in ADR 0005. What's the general lesson?

<details><summary>Answer</summary>
Conventions enforced by discipline decay (this one had already been missed
once); moving a convention into a tool turns it from a habit into an
invariant.
</details>

## ADR 0017 — Benchmarks

**Q53.** Why does a naive `measureTime { repeat(N) { work() } }` loop lie on
the JVM, and name two JMH mechanisms that fix it.

<details><summary>Answer</summary>
It measures interpreter/warmup artifacts, and the JIT may dead-code-eliminate
work whose result is unused; GC and OSR add noise. JMH: forked JVMs, warmup
iterations, blackholes consuming results, multiple measured iterations with
error bars.
</details>

**Q54.** What did the first numbers (~2.2µs/request for a full pipeline pass,
~2.6µs with 8 systems) settle, and what do they *not* license?

<details><summary>Answer</summary>
Settled: the ECS machinery costs microseconds — noise next to network/DB
work, so the architecture is not the bottleneck; marginal per-system cost is
tens of nanoseconds. Not licensed: fine-grained regression claims (3
iterations, wide error bars) or cross-machine comparisons.
</details>

**Q55.** Why are benchmarks excluded from CI?

<details><summary>Answer</summary>
Shared CI runners have noisy neighbors and varying hardware — results are
noise, not measurements. Perf tracking needs a dedicated runner and trend
tooling.
</details>

## ADR 0018 — Routing

**Q56.** What does a route map to in this framework, and why not a handler
lambda?

<details><summary>Answer</summary>
A match attaches components — <code>RouteMatchComponent</code> plus an
optional typed payload (e.g. <code>UserLookup(id)</code>); systems filter on
the payload type. A handler would be behavior living inside data, invisible
to phases/priorities/filters — the pipeline would degenerate into decoration
around a conventional framework.
</details>

**Q57.** How does 404 handling work without any special-casing in the router?

<details><summary>Answer</summary>
<code>NotFoundSystem</code> filters on <em>absence</em>:
<code>without = {RouteMatchComponent, HttpResponseComponent}</code>. "Nobody
claimed this request" is an ordinary query; the router just doesn't attach
anything on a miss.
</details>

**Q58.** Why did a KDoc example break the build two files away?

<details><summary>Answer</summary>
Kotlin block comments <em>nest</em>: the literal slash-star inside
<code>/static/*</code> in a KDoc opened a nested comment that never closed —
an unclosed-comment syntax error surfacing elsewhere.
</details>

## ADR 0019 — API surface honesty

**Q59.** State the `api` vs `implementation` rule, and the two ways this
project tripped it in one build.

<details><summary>Answer</summary>
<code>api</code> = consumers compile against it (it appears in your public
API); <code>implementation</code> = internal only. Trips: (1) public
<code>inline</code> <code>jsonResponse</code> compiles its body into callers,
so the serialization runtime is API; (2) <code>Route(HttpMethod, …)</code>
exposes Netty types, so <code>netty-codec-http</code> is API — Gradle failed
the app's build until the declaration told the truth.
</details>

**Q60.** Why does the serialization compiler plugin live in `app` and not
`core`?

<details><summary>Answer</summary>
The plugin generates serializers for <code>@Serializable</code> classes, and
only <code>app</code> declares any. <code>core</code> just needs the runtime
(as <code>api</code>) for its inline helper.
</details>

## ADR 0020 — Correlation ids

**Q61.** Why is the correlation id a UUID string component when ADR 0007
banished UUIDs from entity ids?

<details><summary>Answer</summary>
ADR 0007's line: internal identity = generational index; identity that
<em>leaves the process</em> (logs, headers, gateways) = external, carried as
a component. Correlation ids are external — and often not even ours
(upstream <code>X-Request-Id</code> is honored so traces span services).
</details>

**Q62.** Why is the id minted in the Netty handler rather than by a
PRE_ROUTING system?

<details><summary>Answer</summary>
It must wrap the <em>whole</em> pipeline — including the failure logging that
runs when systems couldn't — so it can't be produced inside the pipeline.
Infrastructure that must surround execution lives in the transport.
</details>

**Q63.** Why is plain `MDC.put` useless in a coroutine, and what does
`MDCContext` actually do?

<details><summary>Answer</summary>
MDC is thread-local; a coroutine may resume on a different thread after any
suspension, losing the map. <code>MDCContext</code> is a
<code>ThreadContextElement</code>: the coroutine machinery re-installs the
map on every resume and restores the old one on suspend.
</details>

**Q64.** The MDC test failed although the wiring was correct. What was wrong,
and what's the lesson?

<details><summary>Answer</summary>
Core's test runtime had no slf4j backend, and backend-less slf4j installs a
<em>no-op MDC adapter</em> — <code>put</code> silently does nothing. Fix:
<code>testRuntimeOnly(logback)</code> (a test runtime is an application
context, per ADR 0015). Lesson: a facade without a backend pretends rather
than fails; only behavior-asserting tests notice.
</details>

## ADR 0021 — Own vocabulary

**Q65.** What are the two machine-checkable proofs that the Netty leak is
sealed, and why is the second one self-maintaining?

<details><summary>Answer</summary>
(1) Zero <code>io.netty</code> imports in the app module; (2)
<code>netty-codec-http</code> demoted from <code>api</code> to
<code>implementation</code>. Self-maintaining because any future Netty type
leaking into public API will fail a consumer's compile — the dependency
declaration polices the boundary forever.
</details>

**Q66.** Why is `HttpMethod` a value class over a String and not an enum?

<details><summary>Answer</summary>
HTTP's method set isn't closed (custom methods are legal), so an enum would
misrepresent the domain; a <code>@JvmInline</code> value class erases to a
plain String at runtime — the abstraction costs nothing.
</details>

**Q67.** Our `HttpStatus` deliberately has no reason phrase. Where do reason
phrases come from, and what principle put them there?

<details><summary>Answer</summary>
The transport adapter supplies them at encode time
(<code>HttpResponseStatus.valueOf(code)</code>). Reason phrases are a wire
detail — the framework type carries only what systems decide on: the code.
</details>

**Q68.** Replacing Netty's headers with our own fixed a bug that wasn't the
stated goal. Which?

<details><summary>Answer</summary>
<code>HttpRequestComponent</code> claimed to be immutable but held Netty's
<em>mutable</em> HttpHeaders. The framework-own type is genuinely immutable —
and adds correct case-insensitive name lookup per RFC 9110.
</details>

**Q69.** The wire-level handler tests still import Netty types. Why is that
correct rather than a leftover?

<details><summary>Answer</summary>
They test the adapter itself — the one place both vocabularies legitimately
meet. Asserting on the Netty side verifies the conversion, which
framework-typed assertions couldn't see.
</details>

## ADR 0022 — The failure path

**Q70.** The framework now has two error channels. What's the rule for
choosing, and what does each produce?

<details><summary>Answer</summary>
Whose fault is it? Server defect → throw (fail-fast, buffers discarded, 500).
Client/domain failure → attach <code>ErrorComponent</code> and keep going
(rendered as a 4xx/5xx JSON body by <code>ErrorRenderingSystem</code>).
</details>

**Q71.** How does an error overrule a success response another system already
attached — what two existing mechanisms combine, and what new mechanism was
added?

<details><summary>Answer</summary>
Attach-replaces (one component per type, ADR 0008) + deterministic buffer
application order (ADR 0011): the renderer runs at <code>Int.MAX_VALUE</code>
priority, so its buffer applies last. New mechanism added: none — that's the
point.
</details>

**Q72.** Why does `jsonBodyOrNull` return null instead of a Result or sealed
outcome?

<details><summary>Answer</summary>
Consistency with the codebase's nullable-fetch idiom
(<code>world.get</code>, <code>queryParam</code>): one convention everywhere;
the caller pairs null with an <code>ErrorComponent</code> of their choosing.
</details>

## ADR 0023 — Deadlines & draining

**Q73.** `RequestProcessor` catches `TimeoutCancellationException` but
rethrows plain `CancellationException`. Why is the distinction load-bearing?

<details><summary>Answer</summary>
The timeout subtype is <em>our</em> deadline → 503. Plain
CancellationException means something outside (shutdown) cancelled the
request — swallowing it would make requests unkillable during shutdown and
break structured concurrency.
</details>

**Q74.** During graceful shutdown, where does the server find the list of
in-flight requests?

<details><summary>Answer</summary>
It doesn't keep one: every request coroutine is a child of the scope's
SupervisorJob, so <code>job.children</code> — the structured-concurrency
tree itself — is the registry. Join them (bounded by drainTimeout), then
cancel stragglers.
</details>

**Q75.** Why is the drain timeout (15s) deliberately longer than the request
timeout (10s)?

<details><summary>Answer</summary>
So the request deadline fires first: an in-flight slow request resolves with
a clean 503 inside the drain window rather than being hard-cancelled by the
drain giving up.
</details>

**Q76.** Why does closing the server socket first not break in-flight
requests?

<details><summary>Answer</summary>
The listening socket only <em>accepts</em>; established child connections
are separate channels and keep working — stop-accepting and draining are
independent steps.
</details>

## ADR 0024 — Ergonomics

**Q77.** The routes DSL is governed by one hard rule. What is it and why?

<details><summary>Answer</summary>
It adds no semantics — it only builds the same <code>List&lt;Route&gt;</code>
(order preserved, groups are prefix concatenation). A DSL that only reshapes
data can't drift from the model; one that adds behavior is a second API to
learn and test.
</details>

**Q78.** A system sets a `Content-Type` response *header* and a different
`contentType` field value. What reaches the wire, and why?

<details><summary>Answer</summary>
The field. The transport writes component headers first and framework-owned
headers (contentType, correlation id) after — typed fields beat stringly
headers by construction.
</details>

**Q79.** Adding `@Serializable` DTOs to core's tests failed at *runtime*, not
compile time. Why?

<details><summary>Answer</summary>
The serialization compiler plugin wasn't applied in core (it lived only
where @Serializable classes previously existed — app). Without it no
serializer is generated, and the lookup fails at runtime with
SerializationException.
</details>

## ADR 0025 — Metrics & OBSERVABILITY

**Q80.** Why couldn't a metrics system simply run last in the RESPONSE phase?

<details><summary>Answer</summary>
Buffered mutations are invisible within their own phase (ADR 0011) — a
last-moment error render attached by another RESPONSE system hasn't applied
yet. Observation after the final deciding phase required a new phase whose
entry barrier applies RESPONSE's buffers: OBSERVABILITY.
</details>

**Q81.** Metrics label by `/users/{id}`, never `/users/42` — and unmatched
requests share one `(unmatched)` label. What failure do both rules prevent?

<details><summary>Answer</summary>
Cardinality explosion: one series per distinct raw path grows without bound
(and 404 paths are attacker-controlled). Templates keep the label set as
small as the route table.
</details>

**Q82.** Why `LongAdder` for the counters instead of `AtomicLong`?

<details><summary>Answer</summary>
Under write contention LongAdder shards across cells and sums only on read —
matching metrics' write-often/read-rarely shape. AtomicLong makes every
increment fight for one cache line.
</details>

**Q95.** The OBSERVABILITY phase could have been avoided by letting a
last-in-RESPONSE system peek into the pending command buffers. Give two
concrete reasons peeking loses to observing the settled world — and the
principle underneath.

<details><summary>Answer</summary>
(1) The final response is what survives replaying <em>several</em> per-system
buffers in order against the world (attach-replaces, last wins) — a peeker
re-implements <code>apply()</code> as a read-only simulation: duplicated
commit semantics that can drift. (2) "Later than everything" isn't
expressible in priority space — <code>ErrorRenderingSystem</code> already
sits at <code>Int.MAX_VALUE</code>, and ties decay to fragile registration
order. Principle: systems read the <em>world</em> (settled truth), never
other systems' pending intentions; buffer privacy is also what makes
concurrent recording lock-free.
</details>

**Q83.** Why is `RequestTimingComponent` attached by the processor at spawn
rather than by a PRE_ROUTING system?

<details><summary>Answer</summary>
Arrival time is a transport <em>fact</em> about the request (like its URI),
not behavior — and a PRE_ROUTING system's attach would be buffered and
invisible until the next phase anyway. Facts are provisioned at spawn;
behavior lives in systems.
</details>

## ADR 0026 — TLS

**Q84.** Why is the `SslContext` built eagerly in the constructor, and why
does the `SslHandler` go first in the channel pipeline?

<details><summary>Answer</summary>
Eager build: bad key material should fail at startup, not on the first
connection. First in pipeline: TLS decrypts everything after it — the HTTP
codec must see plaintext.
</details>

**Q85.** Native transports were bundled (ADR 0006) but BoringSSL was declined
(ADR 0026). What distinguishes the two calls?

<details><summary>Answer</summary>
Cost/benefit under the measure-first rule: native epoll was nearly free
(runtimeOnly jars, graceful NIO fallback); tcnative adds per-platform
natives plus behavioral differences (ciphers, ALPN) — real surface for an
unmeasured win. Same principle, opposite outcomes.
</details>

## ADR 0027 — Structured logging

**Q86.** Structured logging shipped without touching `core`. What two earlier
investments made that possible?

<details><summary>Answer</summary>
ADR 0015 (core logs to the slf4j facade; the app owns the backend/config)
and ADR 0020 (correlation ids flow via MDC, which logback's JsonEncoder
includes automatically). JSON-vs-pattern became a pure config profile.
</details>

## ADR 0028 — Bytes-first body

**Q87.** Why did `HttpResponseComponent` stop being a data class when the body
became `ByteArray`?

<details><summary>Answer</summary>
Data-class equality is structural — except arrays, which compare by
identity. A data class with silently broken <code>equals</code> is worse
than a plain class without one; component equality was never in the
contract anyway.
</details>

**Q88.** Why was a sealed `ResponseBody` (Text/Bytes/Stream) rejected for now?

<details><summary>Answer</summary>
Every consumer would pay a <code>when</code> today for a Stream variant that
doesn't exist. The sealed refactor arrives with streaming itself, designed
against a real backpressure story instead of a guess.
</details>

## ADR 0029 — Static files

**Q89.** Why does the traversal defense need *two* path checks, and what
attack does each stop?

<details><summary>Answer</summary>
<code>normalize()</code> is purely lexical: it catches <code>..</code>
segments but follows nothing — a symlink inside the root pointing outside
sails through it. The second check re-validates the <code>toRealPath()</code>
(symlinks resolved) against the root's real path.
</details>

**Q90.** Traversal attempts, symlink escapes, and missing files all answer an
identical 404. Why not 403 for the attacks?

<details><summary>Answer</summary>
A 403 confirms to a prober that a defense noticed them, and
distinguishable answers let them map what exists. Uniform 404 reveals
nothing.
</details>

**Q91.** Why does the file read run under `withContext(Dispatchers.IO)` when
the pipeline already runs on `Dispatchers.Default`?

<details><summary>Answer</summary>
<code>Files.readAllBytes</code> <em>blocks</em> its thread. Default is a
small CPU-sized pool — blocking it starves all pipeline work; IO is the
elastic pool built to absorb blocked threads.
</details>

## ADR 0030 — HTTP/2

**Q92.** HTTP/2 changed the entire wire format. How much framework code
changed above the transport adapter, and what made that possible?

<details><summary>Answer</summary>
None. Netty's multiplex handler turns each h2 stream into a child channel,
and <code>Http2StreamFrameToHttpObjectCodec</code> translates it to
HTTP/1-style objects — so the exact same aggregator + handler stack (and
everything above it: systems, metrics, timeouts, correlation) is reused.
ADR 0021's boundary rule: protocols are adapter concerns.
</details>

**Q93.** How does one server serve both h2 and http/1.1 clients with no
configuration?

<details><summary>Answer</summary>
ALPN: during the TLS handshake the client and server agree on a protocol
per connection; the negotiation handler then builds the matching pipeline —
h2 clients get the frame codec, everyone else falls back to the classic
HTTP/1.1 stack.
</details>

**Q94.** The nested-comment bug (Q58) struck a second time in v0.4. Where,
and what does the recurrence teach?

<details><summary>Answer</summary>
A KDoc example containing <code>/static/*</code> — the slash-star pair again
opened a nested comment. Knowing about a footgun doesn't retire it;
recurring hazards want mechanical guards (lint/convention), not memory.
</details>

## ADR 0031 — Sealed body & streaming

**Q96.** Why is `ResponseBody` sealed rather than an open interface, given
that sealed was *wrong* for `System` (Q35)?

<details><summary>Answer</summary>
Same rule, opposite inputs: sealed = "the module enumerates the cases".
Systems are the user's extension point (open); body variants are wire
formats only the transport can implement — and sealing makes a future
<code>Chunks</code> variant a compile error at every unhandled
<code>when</code>, the right failure mode.
</details>

**Q97.** When is sendfile zero-copy legal, and why do TLS and h2 disqualify
it?

<details><summary>Answer</summary>
Only when no handler needs to see the bytes — the kernel moves them
disk→socket directly. TLS must encrypt and h2 must frame the bytes, so they
have to pass through userspace; those paths read the file in bounded chunks
instead.
</details>

**Q98.** The zero-copy flag is wired structurally per pipeline rather than
detected at write time by looking for an SslHandler. Why?

<details><summary>Answer</summary>
h2 stream child channels don't contain the SslHandler (it lives on the
parent connection), so detection would wrongly pick sendfile under h2.
The initializer <em>knows</em> which path it is building; encode the fact
where it's known.
</details>

**Q99.** The v0.5 JMH re-run showed ~5.7 µs/request vs the v0.1 2.2 µs.
What's the main suspect, and what does the project do about it?

<details><summary>Answer</summary>
The per-request <code>withTimeout</code> — registering a cancellable timer
each pass. Response: record it honestly (still noise vs real I/O), note the
lever (skip wrapping for infinite timeouts), optimize only when measurement
says it matters (ADR 0017's rule).
</details>

## ADR 0032 — Conditional requests

**Q100.** Why is the ETag `"size-mtime"` instead of a content hash, and why
does the mtime comparison truncate to seconds?

<details><summary>Answer</summary>
Size+mtime comes free from the stat call and changes when the file does
(nginx's tradeoff; a hash only additionally survives touch-without-change).
HTTP dates have second granularity, so comparing raw millis would spuriously
re-send within the same second.
</details>

**Q101.** A 304 response repeats the ETag header. Why bother, when the client
clearly already has it?

<details><summary>Answer</summary>
The 304 refreshes the client's stored validators — spec behavior that keeps
future revalidations working (and lets a changed validator propagate without
a full response).
</details>

## ADR 0033 — Salted generations

**Q102.** Explain the salted-generation guard in one breath: what's XORed
where, and why does a cross-world handle miss?

<details><summary>Answer</summary>
Each world XORs a random per-world salt into the generation half of every
Entity it hands out and XORs it back out on every check. A same-world handle
round-trips; a foreign handle unsalts into garbage, so alive-set membership
and lookups miss loudly instead of aliasing.
</details>

**Q103.** The guard is explicitly *not* a security boundary. What is it, and
what's the honest failure probability?

<details><summary>Answer</summary>
A debugging tripwire: it turns a silent cross-request data read into a loud
miss. Two worlds share a salt with probability 2⁻³² — chosen over an exact
worldId field because the exact version costs Entity its single-Long
representation.
</details>

## ADR 0034 — Per-route error mapping

**Q104.** How does an app give API routes JSON errors and web routes HTML
errors using zero new framework API?

<details><summary>Answer</summary>
Routes already attach marker components; a custom renderer is an ordinary
RESPONSE system filtered on (ErrorComponent + marker) registered at a
priority above <code>RENDER_LAST</code> — its buffer applies after the
default's, and attach-replaces makes it win.
</details>

**Q105.** Why did `RENDER_LAST` change from `Int.MAX_VALUE` to `1_000_000`?

<details><summary>Answer</summary>
MAX left no headroom: "run after the default" must be expressible, and
nothing can be later than the maximum. Constants claiming extremes steal
composition space — leave room above and below.
</details>

## ADR 0035 — ErrorRenderer strategy

**Q106.** ADR 0034 rejected a render lambda on `ErrorComponent`; ADR 0035
added a renderer lambda to `ErrorRenderingSystem`. Why is one wrong and the
other fine?

<details><summary>Answer</summary>
The rejected version put behavior <em>inside data</em> (ADR 0009's line).
The strategy version parameterizes a <em>system</em> at construction —
behavior stays in the system layer, same shape as
<code>StaticFileSystem(root)</code>.
</details>

**Q107.** After ADR 0035, `ErrorRenderingSystem` has three independent
constructor axes. Name them and what each controls.

<details><summary>Answer</summary>
<code>priority</code> — the slot (who wins by buffer order);
<code>filter</code> — the scope (which entities it renders, e.g. narrowed by
markers); <code>renderer</code> — the format. Unwelding them turned ADR
0034's hand-written custom system into one constructor call.
</details>

## ADR 0036 — The rendering pipeline

**Q108.** Filters can't express "the client asked for HTML" directly. What's
the technique, and where had the framework used it before?

<details><summary>Answer</summary>
Promote the value to a type: a negotiation system decides once and attaches
a marker component (<code>HtmlRequested</code>); renderers filter on the
type. Same move as ADR 0034's route markers — the general ECS answer to
dispatching on a value.
</details>

**Q109.** Why must format negotiation happen in an early phase rather than
inside each renderer?

<details><summary>Answer</summary>
Renderers select <em>by filter</em>, and filters are evaluated from the
attached markers — so the decision must be on the entity before RESPONSE.
Deciding once also gives one precedence order (param → cookie → Accept →
default) instead of per-renderer drift.
</details>

**Q110.** Moving `NotFoundSystem` from RESPONSE to POST_PROCESSING was forced
by which rule, and what did the move buy?

<details><summary>Answer</summary>
Buffer visibility (ADR 0011/Q7): its <code>ErrorComponent</code> attach
would be invisible to same-phase renderers until the barrier. One phase
earlier, the error is on the entity when RESPONSE starts — and 404s became
ordinary negotiated errors (JSON or HTML) instead of hardcoded text.
</details>

**Q111.** Why do both response styles — fused compute+render and
result+renderer — remain legal?

<details><summary>Answer</summary>
The split costs ceremony (a result component + renderer systems per
endpoint) and pays only where presentation varies. Single-representation
endpoints (health, JSON-only APIs) keep the fused style; negotiation-aware
endpoints opt into the split.
</details>

**Q112.** Name the two places request-derived text now flows into HTML, and
the standing rule.

<details><summary>Answer</summary>
<code>GreetingHtmlRenderer</code> (the name from the path) and
<code>ErrorRenderers.HTML</code> (messages embedding paths/params). Rule:
anything echoing request-derived strings into markup passes through
<code>htmlEscape</code> — reflected XSS is one unescaped message away.
</details>

## ADR 0037–0039 — Protocol correctness

**Q113.** The String-request-body bug survived 86 tests. What made it
embarrassing rather than merely unfortunate, and what's the general lesson?

<details><summary>Answer</summary>
ADR 0028 had already diagnosed and fixed the identical bug on the
<em>response</em> side — the reasoning was in the repo, unapplied to the
mirror case. Lesson: when you fix an asymmetric defect, immediately ask
where its reflection lives.
</details>

**Q114.** How is HEAD split between router and transport, and why must
systems still compute the full response?

<details><summary>Answer</summary>
The router lets HEAD match GET routes (systems see the truthful method);
the transport strips the body at write time. The full compute matters
because HEAD's headers — Content-Length above all — must be exactly what
the GET would have sent.
</details>

**Q115.** What two shapes can a routing miss take now, and why did 405 force
a change to `ErrorComponent`?

<details><summary>Answer</summary>
No pattern matches → unrouted → 404. A pattern matches but no method →
<code>ErrorComponent(405)</code>. The change: errors gained a
<code>headers</code> field, because some errors are defined by their headers
(405's <code>Allow</code>) and every renderer must carry them regardless of
format.
</details>

**Q116.** Why does a disallowed CORS origin get a normal response with no
CORS headers, rather than a 403?

<details><summary>Answer</summary>
CORS is browser-enforced: absent headers make the browser block. Erroring
would break non-browser clients (curl has no origin rules) and confirm the
policy's shape to probes.
</details>

**Q117.** Why do CORS grant headers merge in `RequestProcessor` after the
pipeline, rather than in any system?

<details><summary>Answer</summary>
They must land on <em>whatever</em> the pipeline produced — error renders
and 404s included — and the final response is only knowable after RESPONSE's
buffers apply; OBSERVABILITY is read-only by convention. The processor is
the transport-adjacent seam that already finalizes responses.
</details>

**Q118.** What is the conformance suite's job beyond the fixes it shipped
with?

<details><summary>Answer</summary>
Probing the spec's negative space — methods not routed, encodings not
imagined — permanently. Four defect-grade gaps survived 86 happy-path tests
because every test exercised routes we defined with methods we chose; the
suite institutionalizes hostile probing so the gap class can't silently
return.
</details>

## ADR 0040 — Escape hatches

**Q119.** What self-contradiction between ADR 0029 and ADR 0038 did the
escape-hatch question expose?

<details><summary>Answer</summary>
Files answer uniform 404s so probes can't map what exists (0029); routes
answered 405 + Allow, <em>confirming</em> path existence to the same probes
(0038) — with no way to decline. <code>respondMethodNotAllowed = false</code>
restores the stealth stance for routes.
</details>

**Q120.** Why did the HEAD→GET fallback move out of `Route.match` into
`RouterSystem`, and what does two-pass matching fix?

<details><summary>Answer</summary>
Fallback is <em>policy</em>, and policy belongs to the system, not the route
data. Two-pass (exact methods first, fallbacks second) makes an explicit
HEAD route beat the fallback regardless of registration order — override
becomes a mechanism instead of an ordering accident.
</details>

**Q121.** State the line that keeps HEAD body-stripping welded while
everything else became declinable.

<details><summary>Answer</summary>
You may break your protocol; you may not break the transport. A body on a
keep-alive HEAD response gets parsed as the next response's status line —
it corrupts every subsequent exchange on the connection, not just yours.
</details>

## ADR 0041–0043 — State, sessions, hardening

**Q122.** Why must Set-Cookie headers never be comma-joined, and how does the
framework carry cookies to make that safe?

<details><summary>Answer</summary>
RFC 6265: commas are legal <em>inside</em> cookie values, so joined headers
are unparseable. Cookies ride as typed <code>ResponseCookie</code>s (on the
response or via <code>ResponseCookiesComponent</code>, the CORS merge
pattern) and the transport writes one <code>add()</code>ed header line each.
</details>

**Q123.** What single property decided server-side sessions over signed
cookies, and what's its cost?

<details><summary>Answer</summary>
Revocation: <code>store.delete(id)</code> ends a session immediately —
signed cookies stay valid until expiry wherever they've been copied. Cost:
server-side state (a store to run and scale).
</details>

**Q124.** "Session ≠ authentication." What does `SessionSystem` attach in
each case?

<details><summary>Answer</summary>
Every valid session attaches <code>SessionComponent</code>; only sessions
carrying the <code>principal.*</code> keys also attach
<code>PrincipalComponent</code>. An anonymous cart session is guarded out
by <code>AuthGuardSystem</code> exactly like no session at all.
</details>

**Q125.** How is "this route requires auth" expressed, and why is the guard a
filter rather than an interceptor?

<details><summary>Answer</summary>
A route marker (<code>get("/me", AuthRequired) { … }</code>) and a
VALIDATION system filtered <code>with = {AuthRequired}, without =
{Principal}</code> attaching a 401 error component. Declarative selection is
the framework's one dispatch mechanism (ADR 0018/0034/0036) — an
interceptor chain would be a second one.
</details>

**Q126.** The route-markers API landed on its third ask. What broke on the
first compile, and what's the lesson?

<details><summary>Answer</summary>
<code>markers</code> was added after <code>payload</code>, so Kotlin bound
existing trailing lambdas to the wrong parameter. Trailing-lambda binding
targets the <em>last</em> parameter — DSL ergonomics constrain parameter
order, and order is part of the API contract.
</details>

**Q127.** Why does the idle timeout watch *all*-idle rather than read-idle,
and why does it sit first in the channel pipeline?

<details><summary>Answer</summary>
Read-idle would kill long downloads (client quietly receiving for minutes);
all-idle only fires when nothing moves either way. First in the pipeline so
it also covers the TLS handshake and slowloris-style header dribbling —
phases before any HTTP object exists.
</details>

**Q128.** Name the three timeout floors and what each guards.

<details><summary>Answer</summary>
Wire idle (60s) — connection slots against slow/idle clients; request
deadline (10s) — pipeline work per request; drain bound (15s) — shutdown
completeness. They compose because each scope strictly contains the next.
</details>

## ADR 0044 — The Netty survey

**Q129.** The survey found a shipped bug in our conditional-request code
without running anything. What is it, and what found it?

<details><summary>Answer</summary>
If-Modified-Since parsing uses java.time's RFC-1123 parser, but RFC 9110
requires also accepting RFC 850 and asctime dates — legacy formats silently
fail and the file re-sends. Found by reading the dependency's API surface
(Netty's <code>DateFormatter</code> handles all three): auditing what your
platform provides is a bug-finding technique.
</details>

**Q130.** Malformed HTTP requests may currently be processed as if they
parsed. How, and what's the fix?

<details><summary>Answer</summary>
<code>HttpServerCodec</code> doesn't drop undecodable requests — it forwards
them with a failed <code>decoderResult()</code> attached, which our handler
never checks. Fix: check the result, answer 400, pin in the conformance
suite.
</details>

**Q131.** Netty ships a complete `CorsHandler`. Why does our hand-rolled
`CorsSystem` survive the lean-on-Netty rule?

<details><summary>Answer</summary>
It's a channel handler: preflights would short-circuit <em>before</em> the
pipeline — invisible to metrics, correlation ids, and future per-route
policy components. The never-hand-roll rule targets wire formats and
parsers; CORS is <em>policy</em>, and policy belongs in the pipeline.
</details>

## Scenario audit

**Q132.** The two audits used different methods and found different things.
Characterize each.

<details><summary>Answer</summary>
GAPS.md swept for what's <em>missing</em> (checklist + live probes of the
spec's negative space); the scenario audit built three real apps to find
what's <em>painful despite existing</em> — wiring liturgy, absent background
story, ceremony without value. Absence audits and friction audits surface
disjoint findings; a framework needs both.
</details>

**Q133.** The DATABASE phase turned out to be "aspiration, not utility."
What's the honest diagnosis and the interim fix?

<details><summary>Answer</summary>
Its payoff is cross-request batching — impossible under world-per-request
(ADR 0012's parked ambition), so the phase split is ~2× code for zero
present benefit, while real DB pain (connections, transactions,
Dispatchers.IO wrapping) goes unaddressed. Interim: a blocking-IO/repository
utility; the phase earns its keep only with the v1.0 scheduler.
</details>

**Q134.** Why is hand-rolled background work in the webhook relay invisible
to graceful shutdown?

<details><summary>Answer</summary>
Drain joins the <em>server scope's</em> SupervisorJob children — request
coroutines. An app-owned scope is a different tree: close() drains requests,
then the shutdown hook cancels workers mid-job. Fixing it means a
framework-owned executor whose lifecycle the server drains too.
</details>

## ADR 0045–0047 — v0.9: preset, workers, fixes

**Q135.** How does `standardPipeline` reconcile "defaults included" with
"targeted overrides", and what makes a removal different from a mistake?

<details><summary>Answer</summary>
Defaults live in named slots; <code>replace(slot, system)</code> swaps one,
<code>replace(slot, null)</code> removes one — both land in the
<code>PipelineReport</code>. A deliberate removal downgrades its validation
problem to a note (ADR 0040's rule applied to wiring); an override of a
slot the config never enabled stays a build-refusing problem.
</details>

**Q136.** Why is `trySubmit` non-suspending with a boolean result rather than
a suspending `submit`?

<details><summary>Answer</summary>
A system suspended on a full queue holds its pipeline phase hostage —
backpressure must surface as a decision (503-and-retry, drop, degrade), not
as invisible blocking. False = full-or-closed; the caller chooses.
</details>

**Q137.** `BackgroundWorkers.close()` drains without any hand-written
bookkeeping. What language semantics do the work?

<details><summary>Answer</summary>
A closed Kotlin <code>Channel</code> still delivers its buffered items —
<code>for (job in queue)</code> finishes the backlog then completes. Close =
stop intake; the workers' natural loop end is the drain; a bounded join +
cancel handles stragglers (ADR 0023's shape, third appearance).
</details>

**Q138.** How does `workers.use { server.use { … } }` close the audit's
"background work is invisible to drain" hole without coupling the two?

<details><summary>Answer</summary>
Ordering: use-blocks close inside-out, so the server drains requests first
(nothing new can enqueue), then workers drain their queue. Lifecycle
composition replaces lifecycle entanglement.
</details>

**Q139.** What did `return@repeat` do in the workers test, and what did it
teach?

<details><summary>Answer</summary>
It <em>continues</em> the current iteration — it does not break the loop —
so the "stop on success" poll kept submitting and overwrote its success.
Kotlin's labeled returns exit the <em>lambda</em>, not the construct; polls
want a <code>while</code>.
</details>

## ADR 0048 — Live responses

**Q140.** How does the transport get backpressure for streamed bodies with
zero buffer bookkeeping?

<details><summary>Answer</summary>
Each chunk's Netty write future is awaited (a
<code>suspendCancellableCoroutine</code> bridge) before the next chunk is
pulled from the flow — the socket's pace becomes the producer's pace,
because a cold flow computes only when collected.
</details>

**Q141.** Walk the chain from "client closes the socket" to "the producer's
`finally` runs."

<details><summary>Answer</summary>
Close fails the pending write → <code>awaitWrite</code> resumes with the
exception → the flow collection is cancelled → structured concurrency
cancels the producer's <code>flow { }</code> coroutine → its
<code>finally</code> executes. Pinned by a real-socket E2E test.
</details>

**Q142.** Why can an hour-long SSE stream coexist with the 10-second request
deadline — and which timeout *does* threaten it?

<details><summary>Answer</summary>
<code>withTimeout</code> wraps only <code>pipeline.execute</code>; streaming
happens after the processor returns, outside the deadline by construction.
The threat is the wire idle timeout (all-idle 60s) — hence
<code>SseEvent.keepAlive()</code> comments for quiet streams.
</details>

**Q143.** Why does a mid-stream failure close the connection instead of
answering 500?

<details><summary>Answer</summary>
The status line and headers are already on the wire — HTTP has no way to
retract them. Closing is the only honest signal; the 500 path exists only
before streaming starts.
</details>

**Q144.** Adding the `Chunks` variant required no hunting for affected code.
Why?

<details><summary>Answer</summary>
<code>ResponseBody</code> is sealed (ADR 0031's bet): every transport
<code>when</code> became a compile error until the new variant was handled —
the right failure mode for a wire-format extension, paying out two versions
later.
</details>

## ADR 0049 — Function systems

**Q145.** Before ADR 0049 every system named its component type twice. Where,
and why did the second mention need a null check?

<details><summary>Answer</summary>
Once in the filter (<code>with = setOf(T::class)</code>) — a declaration to
the scheduler — and once in the fetch
(<code>world.get&lt;T&gt;(entity) ?: continue</code>).
<code>World.get</code> returns a nullable because it cannot know a filter
already guaranteed the component. <code>system&lt;A&gt;</code> derives both
from one type parameter, so the guarantee and the fetch can't drift apart.
</details>

**Q146.** ADR 0010 already named this change in its "revisit when". What was
the trigger, how long did it fire unnoticed, and what does that say about
revisit clauses?

<details><summary>Answer</summary>
"Systems commonly need the components themselves — then a typed fetch API."
It fired with the first HTTP system and in every one of about thirty after
it, across thirty-eight ADRs. A revisit clause is only a trigger if someone
re-reads it: sweeping old ADRs' triggers against the code is review work,
not something that happens by itself.
</details>

**Q147.** Apps now write `system<A>(phase) { … }`, but `RouterSystem`,
`NotFoundSystem` and the other framework systems stayed classes that call
`context.each<A> { … }`. Give two reasons.

<details><summary>Answer</summary>
(1) They are public named types: apps register them by name, the pipeline
image prints them, and <code>validateHttpPipeline</code> recognises them
(<code>is NotFoundSystem</code>). (2) Several need private helpers or
constructor-configured state, which a lambda passed to a builder can't
reach as instance members. <code>each</code> gives them the same typed loop
without giving up the class.
</details>

**Q148.** A function system's body is documented as running "once per
matching entity", not "once per request". Today those are the same. Why
does the wording matter?

<details><summary>Answer</summary>
World-per-request is the temporary solution; the design target is one
shared world holding every in-flight request. A body written per entity —
reading through the scope, writing only through the command buffer —
survives that scheduler swap unchanged. One that assumed "the" entity
would not.
</details>

**Q149.** Inside one function system: `attach(Greeting("hi"))`, then on the
next line `get<Greeting>()`. What comes back, and which rule is this?

<details><summary>Answer</summary>
Null (or whatever was there before). <code>attach</code> records into the
system's command buffer; buffers apply at the phase boundary (ADR 0011).
The builder changes how a system is <em>written</em>, not when its writes
become visible — the same buffer-visibility rule that put
<code>NotFoundSystem</code> one phase before the renderers.
</details>

**Q150.** A lambda has no class name. How does the pipeline image name a
function system, and what did the old code print for an anonymous
`object : System`?

<details><summary>Answer</summary>
<code>System.displayName</code>: the class name for classes, the filter for
function systems — <code>system&lt;GreetingResult +JsonRequested&gt;</code>.
The old image interpolated <code>system::class.simpleName</code>, which is
null for anonymous objects, so it printed the string "null" — exactly the
<code>NullableToStringCall</code> finding.
</details>

## ADR 0050 — The abstraction review

**Q151.** `TransportProvider` was a sealed interface with three objects; it
became one class with three instances. What told you the hierarchy was
really a table?

<details><summary>Answer</summary>
The subtypes differed only in <em>values</em> — which IO-handler factory,
which channel class — never in behaviour: every member body had the same
shape, and nothing anywhere did <code>when</code> over the subtype.
Differences in data are rows; only differences in behaviour need types.
</details>

**Q152.** The review proposed deleting `replace()` because nothing called
it. You kept it and asked for an example instead. What did writing the
example find, and what is the general rule?

<details><summary>Answer</summary>
<code>replace(NOT_FOUND, custom)</code> refused to build: validation looked
for the <code>NotFoundSystem</code> class and only excused <em>removed</em>
slots, not replaced ones. An extension point with no caller is untested
design. For a framework the test isn't "does anyone call it today" but
"does a realistic example work" — so either delete it or exercise it; never
leave it unproven.
</details>

**Q153.** For which preset slots does `replace()` give you something no
other mechanism does, and why is it redundant for the rest?

<details><summary>Answer</summary>
The always-on ones, <code>NOT_FOUND</code> and
<code>ERROR_RENDERING</code>: there is no switch to turn them off, so
replace/remove is the only way to swap them — and the removal is what tells
validation the gap is deliberate. For opt-in slots (CORS, router, sessions,
metrics) a system's position comes from its own phase and priority, so "not
enabling it and passing your own to <code>systems()</code>" is equivalent.
</details>

**Q154.** The first shared drain helper returned instantly and three tests
failed:
`fun CoroutineScope.awaitChildren(t) = runBlocking { withTimeoutOrNull(t) { coroutineContext.job.children.toList().joinAll() } != null }`.
What is wrong?

<details><summary>Answer</summary>
Receiver shadowing. Inside <code>runBlocking { }</code> and
<code>withTimeoutOrNull { }</code> the implicit receiver is <em>their</em>
<code>CoroutineScope</code>, so the bare <code>coroutineContext</code>
named the innermost coroutine — the waiter itself, which has no children —
not the server's scope. Nothing to join, so it "drained" at once. Fix:
take the scope as an explicit parameter and read its children before
entering <code>runBlocking</code>.
</details>

**Q155.** Static files hung over TLS when `TlsConfig(http2 = false)`. What
was the mechanism, and why had no test caught it?

<details><summary>Answer</summary>
Zero-copy was enabled on every path that didn't go through ALPN — including
TLS without h2. <code>sendfile</code> moves bytes kernel-side from disk to
socket, bypassing every handler; the TLS handler has to see the bytes to
encrypt them, so the write failed and the client waited. Hidden because
<code>http2</code> defaults to true and the only TLS file test used the
default: an untested <em>configuration</em>, not an untested feature.
</details>

**Q156.** Generational ids, per-world salts and `isolated` systems have no
production user under world-per-request. Why did the review leave them
alone?

<details><summary>Answer</summary>
They are prerequisites of the design target — one shared, long-lived world,
where entities are recycled between requests, stale handles are a real
hazard and systems genuinely run concurrently. World-per-request is the
temporary solution, and you don't optimise a temporary solution. An
abstraction can be justified by today's callers <em>or</em> by the target
design — but the review has to say which.
</details>

**Q157.** The target was a 2–4x reduction. `app` went 197 → 106 lines, a
simple system ~13 → ~4, but `core` only 1,632 → 1,558. Why is that not the
review failing?

<details><summary>Answer</summary>
Bloat is lines that <em>restate</em> something — ceremony, duplication —
and that is where 2–4x was available. Core's largest candidate (the preset)
was kept on purpose, the kernel is target-design work, and the rest is
dense protocol logic where each line says something new; halving it would
mean deleting features, which is a scope decision, not a cleanup.
</details>

**Q158.** The `ResponseFormat` enum was removed, yet a type called
`ResponseFormat` still exists. What changed, and what was wrong with the
enum?

<details><summary>Answer</summary>
It is now a one-level sealed interface over the marker components
<code>JsonRequested</code>/<code>HtmlRequested</code> — the markers
<em>are</em> the formats. The enum was a second representation of the same
fact, with a <code>when</code> converting one into the other: two things
that must be kept in step by hand.
</details>

## ADR 0051 — Quality gates II

**Q159.** `./gradlew detekt` passed for forty-eight ADRs while five
`InjectDispatcher` findings sat in main sources. How?

<details><summary>Answer</summary>
Plain <code>detekt</code> runs without type resolution, and a rule that
needs types doesn't fail without them — it silently does nothing.
<code>detektMain</code>/<code>detektTest</code> get the compile classpath,
so those rules actually run. A rule that didn't run and a rule that passed
look identical in a green build.
</details>

**Q160.** ADR 0016 chose detekt over ktlint because it "wraps formatting
rules". What was missing for that to be true?

<details><summary>Answer</summary>
The <code>detekt-formatting</code> artifact — ktlint's rules packaged as a
detekt rule set — added through <code>detektPlugins(...)</code>. It is a
separate dependency; without it not one formatting rule ran.
</details>

**Q161.** `InjectDispatcher` had 5 findings in main and 6 in tests, and
fixing it produced a `LongParameterList` finding. Name the response to each
and the reason.

<details><summary>Answer</summary>
Main → <em>fix</em>: the dispatcher became a defaulted parameter
(<code>HttpServer</code>, <code>BackgroundWorkers</code>,
<code>blockingIo</code>), and inlined
<code>withContext(Dispatchers.IO)</code> became <code>blockingIo</code>.
Tests → <em>config</em> exclusion: tests are where a dispatcher gets
chosen. <code>LongParameterList</code> → <em>config</em>
(<code>ignoreDefaultParameters</code>): defaulted parameters are named
options, a project-wide stance. No suppression anywhere.
</details>

**Q162.** What does a hard-coded `Dispatchers.Default` inside a class cost
you, concretely?

<details><summary>Answer</summary>
A test can't substitute it: no running inline on
<code>Dispatchers.Unconfined</code>, no test dispatcher with controlled
time, so tests of that class are forced onto real threads and real timing.
It is a hidden global dependency; a defaulted parameter keeps production
identical and makes it replaceable.
</details>

**Q163.** `ForbiddenImport` is a style rule. What is it doing as an
architecture gate here, and how do you know the gate works?

<details><summary>Answer</summary>
It forbids <code>io.ecsweb.core.http.*</code> inside the
<code>core/ecs</code> path — ADR 0014's dependency arrow, enforced instead
of remembered. It was verified by planting a forbidden import and watching
the build fail: a gate you have never seen red is an assumption. (The
no-Netty rule for apps needs no lint — Gradle's
<code>implementation</code> scope already keeps Netty off their classpath.)
</details>

**Q164.** 94 detekt rules are off by default; about a dozen were turned on.
What was the test for leaving one off — give two examples.

<details><summary>Answer</summary>
Would we fix what it finds? If every finding would be suppressed, the rule
is noise. <code>BooleanPropertyNaming</code> rejects <code>secure</code>,
<code>httpOnly</code>, <code>isolated</code> — protocol and ECS vocabulary.
<code>UseDataClass</code> wants data classes around <code>ByteArray</code>,
where structural equality is wrong. <code>Undocumented*</code> had 247
hits in a codebase already documented where it matters.
</details>

**Q165.** `SuspendFunSwallowedCancellation` has zero findings. Why turn it
on, and what bug does it guard against?

<details><summary>Answer</summary>
<code>runCatching { suspendCall() }</code> catches
<code>CancellationException</code> along with everything else, so a
cancelled coroutine keeps running — which would defeat the request deadline
and the shutdown drain (ADR 0023). A guard with no findings costs nothing
today and catches the mistake the day someone makes it.
</details>

**Q166.** `NullableToStringCall` flagged `"No todo $id"` in the todo
example. What would a client have received, and for which request?

<details><summary>Answer</summary>
<code>GET /todos/abc</code>: the id parses to null, and the template prints
the word — "No todo null". Kotlin's string templates call
<code>toString()</code> on null without complaint; the rule is the only
thing that notices.
</details>

---

## Quiz history

### Round 1 — 2026-08-26 (after Phases 0–2)

Six questions across ADRs 0001, 0004, 0007, 0008, 0011. Result: 2 solid, 3 partial, 1 miss.

| Topic | Result | Note |
|---|---|---|
| Three JVMs in a Gradle build (0001) | ~ partial | Knew the cause (Java 11 default); missed launcher/daemon/toolchain split and that the *daemon* was the failing one |
| PriorityQueue iteration bug (0004) | ✗ miss | Believed the queue was sorted — it's the opposite: only `poll()` is ordered, iteration is raw heap layout |
| `coroutineScope` guarantees (0004) | ~ partial | Got the phase barrier; missed structured-concurrency parent + sibling cancellation on failure |
| Generation in entity ids (0007) | ~ partial | Got recycling/pool-size; modeled generation as "history" — it's a stale-handle (ABA) detector preventing cross-request aliasing |
| Type-major storage (0008) | ✓ solid | |
| Deferred spawn with immediate id (0011) | ✓ solid | Bonus: independently connected deferred liveness to phase rollback |

**Focus for next round:** heap-vs-sorted (Q10/Q11), the three-JVM model (Q1–Q3),
generation-as-ABA-guard (Q22–Q23), the three `coroutineScope` guarantees (Q12).

### Round 2 — 2026-08-26 (after Phase 4; round-1 weak spots retested in new scenarios)

Result: 3 solid, 2 partial, 3 misses. Both attempted round-1 retests improved.

| Topic | Result | Note |
|---|---|---|
| Three JVMs, applied (0001) | ~ partial | Attributed JVM download to the wrapper — the wrapper fetches *Gradle*; the daemon JVM comes from `gradle-daemon-jvm.properties` provisioning |
| Heap ordering, applied (0004) | ✓ solid | **Miss → solid.** Correctly: only `poll()` is ordered, traversal isn't |
| Deleting `coroutineScope` (0004) | ✗ miss | Self-identified gap: coroutines fundamentals. Key sentence: the barrier, cleanup, and error propagation are all "scope doesn't return until every child finishes" |
| Stale handle walk-through (0007) | ~ partial↑ | Model corrected: "protects leaks between requests" (was "history"). Mechanics to retain: generation turns a silent leak into a clean miss |
| ByteBuf copy-before-async (0013) | ✗ miss | Netty pooling/refcounts unfamiliar. Same disease as stale handles: reference held past its lifetime |
| SupervisorJob vs Job (0013) | ✓ solid | Refinement: supervisor *contains* failure, it doesn't restore/restart anything |
| Detekt triage (0016) | ✗ skip | Hasn't used detekt yet; heuristic re-taught (fix / suppress-with-reason / config) |
| Why JMH (0017) | ✓ solid | Named JIT warmup; add dead-code elimination + Blackhole to vocabulary |

**Focus for next round:** coroutines fundamentals (structured concurrency, scopes,
cancellation — Q12, Q41, Q43), Netty buffer lifecycle (Q40), detekt triage (Q50),
finish the three-JVM model (Q1). Generations: one more scenario retest to confirm.

### Round 3 — 2026-08-27 (after v0.4)

Result: 1 solid, 5 partial, 1 miss, 1 skip. Coroutines trending up; buffers stuck.

| Topic | Result | Note |
|---|---|---|
| Timeout cancelling a phase (0004/0023) | ~ partial↑ | Mechanism now right (siblings cancelled, buffers discarded); the unifying property ("scope doesn't return until children finish; cancellation reaches all") still needs naming |
| ByteBuf copy-before-async (0013) | ✗ miss ×3 | Restated the rule, not the refcount/pool mechanism. Plan: hands-on break-it exercise next session |
| Detekt triage (0016) | skip + feedback | **User wants live involvement — future findings get triaged BY the user, three options presented** |
| Three JVMs (0001) | ~ partial ×3 | Table taught: launcher (free), daemon (daemon-jvm.properties), toolchain (jvmToolchain) |
| Drain registry (0023) | ~ half | "coroutineScope" → close; precise: SupervisorJob's `job.children` |
| Dispatchers.IO vs Default (0029) | ~ partial | Knew "IO is special"; taught: sized CPU pool vs elastic blocking pool |
| Why OBSERVABILITY exists (0025) | ~ partial | Right conclusion, wrong mechanism (said ordering; actually buffer visibility at phase boundaries — Q71's rule) |
| Traversal layers + uniform 404 (0029) | ✓ solid | Security material consistently strong |
| Generations across worlds (0007/0012) | ~ split | Within-world model confirmed (round-2 goal met); missed the trap: a fresh world's (index 0, gen 0) can alias a stale cross-world handle — real limitation, now on ROADMAP v0.5 |

**Focus for round 4:** the ByteBuf exercise (hands-on), name the coroutineScope
property unprompted, JVM table recall, buffer-visibility-not-ordering for
OBSERVABILITY, drain registry precision.
