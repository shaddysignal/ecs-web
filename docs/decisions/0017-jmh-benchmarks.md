# 0017 — Measuring the ECS tax with JMH

**Date:** 2026-08-26 · **Status:** accepted

## Context

The project's premise is performance-flavored ("ECS for the request path"),
which obliges us to *measure* rather than vibe. The question that matters at
this stage: **how much does the ECS machinery add to a request** — world
creation, spawn, 8 phases, a query per system, command application, response
read-back — independent of Netty and business logic?

## Why JMH and not a hand-rolled timing loop

Naive `measureTime { repeat(N) { … } }` on the JVM measures mostly artifacts:
the interpreter before C2 kicks in, dead-code elimination deleting your
workload (the JIT is *good* at noticing unused results), on-stack
replacement peculiarities, GC luck. JMH exists because of these: forked JVMs,
warmup iterations, blackholes consuming results, statistical output with
error bars. Microbenchmarking without it teaches you fictions.

Setup: `me.champeau.jmh` Gradle plugin, benchmarks in `core/src/jmh/kotlin`
(a separate source set — benchmarks are neither production nor test code),
small-but-honest defaults (1 fork, 2×1s warmup, 3×1s measurement) sized for
laptop iteration, to be raised for serious runs. Kotlin note: benchmark
classes and methods must be `open` — JMH subclasses them in generated code.

## First numbers (2026-08-26, laptop, Linux/JDK 21 — trend data, not gospel)

| Benchmark | Throughput | ≈ per request |
|---|---|---|
| 1 system, full pass | ~454k ops/s | **~2.2 µs** |
| 8 systems (one per phase) | ~385k ops/s | **~2.6 µs** |

Two readings:

1. **The ECS tax is microseconds.** Against ~100µs+ of kernel/network cost
   for any real request — let alone a database call — 2–3µs of framework
   overhead is noise. The architecture is not the bottleneck; we can stop
   wondering.
2. **Scaling looks right.** 7 extra phase-crossings + systems + queries cost
   ~0.4µs total — per-system marginal cost is tens of *nanoseconds*, so the
   phased pipeline itself is cheap; per-request cost is dominated by the
   fixed world+spawn+readback path.

Caveats, honestly: `runBlocking` per op is inside the measurement (realistic
for our transport, but it's there); 3 iterations give wide error bars (note
oneSystem's ±255k) — good enough for orders of magnitude, not for regression
detection; single-threaded, no allocation profiling (`-prof gc` when memory
pressure becomes the question).

## Revisit when

- Optimizing anything in `core`: benchmark first, then change, then compare —
  this file holds the baseline.
- Before/after the ADR 0008 storage upgrade (sparse sets), if it ever
  happens — that's precisely the change these numbers exist to judge.
- CI perf tracking wanted → dedicated runner + JSON results + trend tooling;
  never on shared CI runners (ADR 0016).
