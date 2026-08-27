# 0027 — Structured logging: a config profile, not code

**Date:** 2026-08-27 · **Status:** accepted

## Context

Log aggregators (Loki, ELK, CloudWatch) want one JSON object per event;
humans at a terminal want the pattern layout. Correlation ids already flow
through MDC (ADR 0020), so the remaining question was where JSON-ness lives.

## Decision

Nowhere in code. ADR 0015 put the backend choice in the *application*;
JSON-vs-pattern is the same kind of choice one level down, so it's a second
logback config: `logback-json.xml` using logback 1.5's **built-in**
`JsonEncoder` (zero new dependencies — the once-standard
logstash-logback-encoder predates it and adds a dependency for flexibility
we don't need yet). Activate per environment:

```sh
java -Dlogback.configurationFile=logback-json.xml -jar app.jar
```

`JsonEncoder` includes the MDC map automatically, so every event carries
`requestId` — the ADR 0020 investment pays out here without a line of code.
The human-readable config stays the default: dev ergonomics are the common
case, containers pass the flag.

Nothing in `core` changed, which is the point: a library that logs to the
facade with good MDC discipline gets structured logging for free, entirely
at the app's discretion.

## Revisit when

- An aggregator needs specific field names/shapes → logstash-encoder or a
  custom `JsonEncoder` subclass, still config-side.
- OpenTelemetry log export → revisit alongside tracing (ADR 0020's
  revisit clause).
