# 0005 — Module layout: `root` → `core`, packages follow directories

**Date:** 2026-08-26 · **Status:** accepted

## Context

The repo grew from the JetBrains multi-module Gradle template. Roughly half the
files were template leftovers, and the layout had drifted:

- a module named `root` — colliding conceptually with "the root project",
  which in Gradle is a real, different thing (`rootProject`)
- `Printer`/`Utilities.kt` + its test — the template's demo code, unrelated
  to this project (but quietly keeping `kotlinx-datetime` and
  `kotlinx-serialization` on the classpath)
- `DiscardServerHandler` — a skeleton from the Netty getting-started guide
  that only called `super`, i.e. behaviorally identical to not existing
- an empty `EntryPoint` class, while the real entry point is `app`'s `main`
- `model/*.kt` declaring `package io.ecsweb.model` while sitting in a bare
  `model/` directory outside the package-named tree

## Decisions

1. **Rename module `root` → `core`.** A module name should say what the module
   *is*: this one is the framework core (HTTP transport + ECS machinery).
   "root" described its position in a template, not its role — and ambiguity
   with Gradle's `rootProject` is a real cost every time someone reads a build
   error.
2. **Packages mirror directories, everything under `io.ecsweb.core`.** Kotlin
   does not *require* package = directory (unlike Java), which is precisely how
   `io.ecsweb.model` ended up in a stray `model/` dir. We adopt the convention
   anyway: tooling, reviewers, and grep all get one canonical location per
   package. Models moved to `io.ecsweb.core.model`.
3. **Delete, don't keep, the leftovers** (`Printer` + test, `DiscardServerHandler`,
   `EntryPoint`). Same reasoning as ADR 0003: dead code that *looks* intentional
   is actively misleading. Notable consequence, accepted knowingly: the project
   now has **zero tests** until Phase 4, because the only existing tests tested
   template code. A test suite that passes while testing nothing real is worse
   than an honest zero — it manufactures false confidence in CI.
4. **Dependencies follow usage.** Deleting `Printer` removed the last use of
   `kotlinx-datetime` and `kotlinx-serialization`, so both left the version
   catalog along with the serialization compiler plugin and the
   `kotlinxEcosystem` bundle. Serialization will return in Phase 3 when JSON
   responses exist — re-adding a dependency is cheap; carrying an unused one
   costs build time, jar size, and a false signal about what the code does.

## Why it matters (the general lessons)

- Names are load-bearing: `root`, `utils`, `misc` are where understanding goes
  to die. If a module can't be named for its role, its boundaries are probably
  wrong too.
- The dependency list is documentation. Someone reading `core/build.gradle.kts`
  should be able to infer what the module does — coroutines + netty says
  "async network server"; a serialization plugin with zero `@Serializable`
  classes says nothing true.

## Revisit when

`core` accumulates both framework machinery and app-level HTTP glue — that's
the signal to split (e.g. `core` vs `http`), not before.
