# 0020 — Correlation ids: component + MDC, bridged into coroutines

**Date:** 2026-08-26 · **Status:** accepted

## Context

Debugging a concurrent server without per-request log correlation means
interleaved lines from N requests with no way to tell them apart. The
standard cure: a request id in every log line (slf4j's MDC) and echoed in a
response header.

## Decision 1 — the id is an external identity, so it's a UUID component

ADR 0007 drew this line in advance: internal entity ids are generational
indices; anything that *leaves the process* (logs, headers, upstream
gateways) is an external identity carried as a component. So:
`CorrelationIdComponent(id: String)` — a UUID when we mint it, or verbatim
whatever an upstream gateway sent in `X-Request-Id` (honoring the existing id
is what makes traces continue across service hops). The id is echoed on the
response so clients can quote it.

## Decision 2 — extracted in the handler, not by a PRE_ROUTING system

A system attaching the id was the obvious ECS-pure design, and it's wrong
here: the id must exist *before* the pipeline runs, because the whole point
is that logs from anywhere in request processing — including the pipeline's
own failure logging, which happens when systems *couldn't* run — carry the
id. Infrastructure that must wrap the pipeline can't live inside it. The
handler extracts-or-mints, passes it to `RequestProcessor` (which attaches
the component so systems can read it), and installs it around the coroutine.

## Decision 3 — MDC needs `MDCContext`, because MDC is a thread-local

The classic trap: slf4j's MDC is thread-local, and a coroutine may resume on
a different `Dispatchers.Default` thread after every suspension — a plain
`MDC.put` evaporates at the first `await`. kotlinx-coroutines-slf4j's
`MDCContext` is a `ThreadContextElement`: the coroutine machinery re-installs
the MDC map on every thread the coroutine resumes on and restores the
previous map when it suspends. One line:
`scope.launch(MDCContext(mapOf("requestId" to id))) { … }`, and
`logback.xml` renders `%X{requestId}`.

## The verification war story (worth its quiz question)

The MDC test initially failed — not because the wiring was wrong, but because
**core's test runtime had no slf4j backend, and backend-less slf4j swaps in a
no-op MDC adapter**: `MDC.put` silently does nothing. Fix:
`testRuntimeOnly(logback-classic)` — consistent with ADR 0015, because a test
runtime *is* an application context. Lesson: a facade without a backend
doesn't fail, it *pretends*, and only a test that asserts observable behavior
catches it.

## Revisit when

- Structured logging (v0.3): the id becomes a JSON field, not a pattern token.
- Distributed tracing (W3C `traceparent`) wants real propagation — the
  component + context-element shape is exactly where OpenTelemetry plugs in.
