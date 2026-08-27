# ecs-web

An experimental HTTP framework in Kotlin that processes requests through an
**Entity-Component-System** pipeline — the architecture games use for massive
entity counts, applied to a web server.

This is also an **educational project**: every non-trivial design decision is
recorded in [docs/decisions/](docs/decisions/) (why, what was rejected, when to
revisit), and [docs/QUIZ.md](docs/QUIZ.md) holds self-test questions tied to
those decisions. The roadmap lives in [TODO.md](TODO.md).

## The idea

Each incoming HTTP request becomes an **entity**. Everything learned about the
request — parsed context, matched route, auth result, validation outcome,
response body — is attached as **components**. The pipeline stages are
**systems**, grouped into ordered phases:

```
PRE_ROUTING → ROUTING → AUTHENTICATION → VALIDATION
    → BUSINESS_LOGIC → DATABASE → POST_PROCESSING → RESPONSE
```

Within a phase, systems run in priority order; systems marked `isolated` run
concurrently and are joined at the phase boundary. Systems declare what
components they need via filters instead of being wired to each other —
middleware without a middleware chain.

## Modules

- **`core`** — the framework: Netty HTTP server (`io.ecsweb.core`) and the ECS
  machinery (`io.ecsweb.core.ecs`). Transport is auto-selected at startup:
  epoll (Linux) → kqueue (macOS) → NIO fallback.
- **`app`** — a thin executable that boots the server on port 8080.
- **`buildSrc`** — shared Gradle convention plugin (Kotlin JVM, toolchain 21,
  test config).

## Build & run

Requires nothing but a JDK able to launch Gradle — the build pins and, if
needed, auto-downloads Java 21 for itself (see
[ADR 0001](docs/decisions/0001-pin-build-jvm-with-daemon-jvm-criteria.md)).

```sh
./gradlew build      # compile + test
./gradlew :app:run   # start the server on http://localhost:8080
./gradlew check      # all verifications
```

## Try it

```sh
./gradlew :app:run
curl http://localhost:8080/greet/You                    # → {"greeting":"Hello","name":"You"}
curl 'http://localhost:8080/greet/You?format=html'      # → <h1>Hello, You!</h1> (param, cookie,
curl -H 'Accept: text/html' localhost:8080/greet/You    #    or Accept all switch the renderer)
curl http://localhost:8080/nope                         # → {"status":404,...} — negotiated too
curl -H 'Accept: text/html' localhost:8080/nope         # → HTML 404 page
curl -X POST -d '{"name":"You"}' localhost:8080/api/greet  # → 201
curl -X POST -d '{oops'          localhost:8080/api/greet  # → 400 {"status":400,...}
```

Each request spawns a `World` with one entity. Routes don't have handlers —
a match *attaches typed components* (`RouteMatchComponent` + e.g.
`GreetRequest("You")`), and business systems declare interest with filters,
never seeing a URL. Every response carries an `X-Request-Id` (honored from
upstream or minted), which also tags every log line for that request.

## Status

v0.5 — streaming & polish: sealed `ResponseBody` with true file streaming
(zero-copy sendfile on plaintext, chunked under TLS/h2), ETag/Last-Modified
with 304s, per-route error renderers via marker filters, and salted entity
generations closing a cross-world aliasing hole a quiz round discovered.
All on top of v0.2–v0.4: route DSL, typed JSON bodies, error components,
timeouts, draining, metrics, TLS, HTTP/2. 78 tests from unit to h2-over-TLS,
detekt + CI, JMH-measured overhead (~6 µs/request incl. the deadline timer).
See [ROADMAP.md](ROADMAP.md) for where this goes and [TODO.md](TODO.md) for
the ledger of what's done.
