# 0015 — Logging: core speaks slf4j, the app chooses logback

**Date:** 2026-08-26 · **Status:** accepted

## Context

Error paths used `printStackTrace()` (with TODO markers pointing here), and
Netty's wire `LoggingHandler` ran at INFO — logging chatter on every
connection event.

## The principle: libraries log to a facade, applications pick the backend

The JVM's logging split exists for one reason: a *library* must never dictate
the logging implementation of the application embedding it — two libraries
choosing two backends would leave the app with unmergeable log streams and
classpath fights.

- **`core` depends on `slf4j-api` only.** It emits through the facade and has
  no opinion about where logs go. If no backend is present, slf4j no-ops with
  a single warning — a library-appropriate default.
- **`app` adds `logback-classic` as `runtimeOnly`** (code never touches
  logback classes — the dependency scope *is* the statement "implementation
  detail") plus `logback.xml` with a console pattern.
- **Netty joins for free:** its `InternalLoggerFactory` auto-detects slf4j on
  the classpath, so Netty's own logs flow into the same pipeline. The wire
  `LoggingHandler` moved INFO → DEBUG: per-connection event dumps are
  debugging material, and `logback.xml` additionally caps `io.netty` at INFO
  so even enabling global DEBUG doesn't drown you by accident.

Where logs went: pipeline failure → `error` with method/path and the exception
(the request context a stack trace alone lacks); transport error → `warn`
(remote peers misbehaving is weather, not a server defect); startup → `info`
with bound port and selected transport (epoll/kqueue/nio — previously
invisible, now one glance).

## Why not kotlin-logging / JUL / log4j2

kotlin-logging is a pleasant wrapper but adds a dependency for sugar; plain
slf4j keeps the teaching surface minimal. JUL is the platform default nobody
chooses on purpose (weak config, needs `jul-to-slf4j` bridging anyway).
log4j2 is a fine backend; logback is the slf4j-native default with less
configuration surface. The decision that matters is facade-vs-implementation,
not which backend.

## Revisit when

Structured/JSON logging or per-request correlation ids (an MDC filled from a
request component — a nice future `PRE_ROUTING` system) become requirements.
