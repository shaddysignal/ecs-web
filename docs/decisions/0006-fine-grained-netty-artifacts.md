# 0006 — Fine-grained Netty artifacts instead of `netty-all`

**Date:** 2026-08-26 · **Status:** accepted

## Context

The project depended on `io.netty:netty-all` — an *aggregator* artifact that
pulls in every Netty module: every protocol codec (HTTP/2, SMTP, MQTT, Redis,
memcache, …), every transport (including io_uring and unix domain sockets),
resolvers, and all native binaries. It exists for quick prototyping; the Netty
docs themselves steer production users to individual modules.

## What depending on `netty-all` costs

- **Fat runtime classpath / jar** — megabytes of codecs this server will never
  speak.
- **Opacity** — the build file no longer documents which Netty features the
  code actually uses; every capability is silently available, so accidental
  coupling grows unnoticed (the dependency-list-as-documentation point from
  ADR 0005).
- **Larger security/audit surface** — a CVE in any bundled codec is now "in
  your dependency tree" even if unreachable.

## The interesting part: how Netty splits native transports

Netty's epoll/kqueue support ships as **two artifacts each**, and the split is
worth understanding:

- `netty-transport-classes-epoll` — the JVM classes (`EpollIoHandler`,
  `EpollServerSocketChannel`, …). This is the **compile-time API**; it's what
  `TransportProvider` imports.
- `netty-transport-native-epoll` with a **classifier** (`linux-x86_64`,
  `linux-aarch_64`) — the actual `.so` JNI binary. Nothing in our code refers
  to it; it just has to be present at **runtime** on the matching OS/arch,
  where `Epoll.isAvailable()` finds it. Hence `runtimeOnly`, not
  `implementation`.

Our `TransportProvider` already treats natives as optional (falls back to NIO),
so a platform we didn't bundle a binary for still works — just on NIO.

## Decision

`core` depends on:

- `implementation`: `netty-handler` (brings transport, buffer, codec
  transitively), `netty-codec-http` (HTTP/1.1 codec + aggregator),
  `netty-transport-classes-epoll`, `netty-transport-classes-kqueue`
- `runtimeOnly`: `netty-transport-native-epoll` (linux x86_64 + aarch64),
  `netty-transport-native-kqueue` (macOS x86_64 + aarch64)

One wrinkle: TOML version catalogs **cannot express classifiers**, so the
catalog declares the plain modules and `core/build.gradle.kts` attaches
classifiers via `variantOf(libs.…) { classifier("…") }`.

Verified by more than compilation: the server was booted and answered over
HTTP on the trimmed classpath — dependency removals must be validated at
runtime, since a missing `runtimeOnly` artifact compiles fine and fails at
startup (or worse, silently falls back).

## Revisit when

- Adding HTTP/2, TLS (`netty-handler` already covers SslHandler;
  `netty-tls-native` / BoringSSL would be a new decision), or io_uring.
- If target platforms change, adjust the classifier list.
