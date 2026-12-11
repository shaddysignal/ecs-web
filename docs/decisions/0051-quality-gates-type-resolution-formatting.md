# 0051 — Quality gates II: type-resolved detekt, formatting, opt-in rules

**Date:** 2026-12-11 · **Status:** accepted (gate, rule set and triage user-decided)

Extends [ADR 0016](0016-quality-gates.md); its triage heuristic stands.

## Context — two things ADR 0016 believed that weren't true

1. **"The gate runs detekt's rules."** The gate was `./gradlew build
   detekt`. Plain `detekt` runs *without type resolution*, and every rule
   that needs types silently does nothing — no warning, a green build.
   `InjectDispatcher`, `UseOrEmpty`, `HasPlatformType` had never run.
2. **"detekt wraps formatting rules."** It can — through the separate
   `detekt-formatting` artifact (ktlint's rules as a detekt rule set),
   which was never added. Zero formatting rules ran.

A probe with every rule switched on (a scratch config, the repo untouched)
gave the evidence for each decision below.

## Decision 1 — the gate is `./gradlew build detektMain detektTest`

`detektMain`/`detektTest` are the per-source-set tasks that receive the
compile classpath, so type-aware rules actually run. `AGENTS.md`, CI and
the milestone skill carry the new command. detekt stays on 1.23.8: at the
last listing found (June 2026) 2.0 was alpha only, built against a newer
Kotlin than this repo's.

## Decision 2 — `detekt-formatting`, auto-corrected

Added in the convention plugin (`detektPlugins(...)`, pinned to
`detekt.toolVersion`). The 75 findings were mechanical — import layout,
one-argument-per-line wrapping, spacing — and were fixed by
`--auto-correct`, a pure layout diff. Import order follows ktlint's default
(IDEA's layout: `java`, `javax`, `kotlin` and aliases last).

## Decision 3 — a curated set of opt-in rules

94 of detekt's 210 rules are off by default. Turned on, each with its
reason in `config/detekt/detekt.yml`:

| Rule | Why |
|---|---|
| `SuspendFunSwallowedCancellation`, `GlobalCoroutineUsage`, `SuspendFunWithCoroutineScopeReceiver` | Guards, zero findings: the coroutine mistakes ADR 0013/0023 depend on never being made |
| `ForbiddenImport` (`io.ecsweb.core.http.*` inside `core/ecs`) | ADR 0014's dependency arrow as a gate instead of discipline; verified by planting a violation and watching it fail |
| `UnusedImports` | Type-aware; found two imports ktlint's rule cannot see |
| `NullableToStringCall` | `"No todo $id"` would have told a client "No todo null" |
| `NestedScopeFunctions`, `MultilineLambdaItParameter` | Readability of nested `let`/`also` and multi-line `it` |
| `UnnecessaryParentheses` (`allowForUnclearPrecedence`) | Precedence-documenting parentheses stay legal |
| `UnnecessaryLet`, `CollapsibleIfStatements`, `UseIfEmptyOrIfBlank` | Bloat guards, zero findings |

Left off, because their findings would all be suppressed — a rule you would
never obey is noise: `Undocumented*` (247 hits), `BooleanPropertyNaming`
(`secure`, `httpOnly`, `isolated` are protocol and ECS vocabulary),
`UseDataClass`/`DataClassContainsFunctions` (wrong for `ByteArray` holders
and component accessors), `ImplicitUnitReturnType`/`FunctionMaxLength`
(every `= runBlocking` test, every backticked test name),
`UseIfInsteadOfWhen` (the two-branch `when` on null is a house idiom).

## Decision 4 — the triage

- **`InjectDispatcher`, 5 in main → fix.** `HttpServer` and
  `BackgroundWorkers` take `dispatcher: CoroutineDispatcher =
  Dispatchers.Default`; `blockingIo` takes it as a defaulted parameter too;
  `StaticFileSystem` and the todo example call `blockingIo` instead of
  inlining `withContext(Dispatchers.IO)`.
- **`InjectDispatcher`, 6 in tests → config.** Tests and benchmarks are
  where a dispatcher gets *chosen*; the rule excludes those source sets.
- **`UseOrEmpty`, `HasPlatformType` → fix.**
- **`LongParameterList` on `HttpServer` → config.** The dispatcher fix made
  a seventh constructor parameter. All six after `pipeline` are defaulted,
  named options, so `ignoreDefaultParameters: true`: only required
  parameters count. A project-wide stance, so it lives in the config
  (ADR 0016's heuristic).
- **Curated rules → fix**, in main and tests alike. Two test-only repeats
  became helpers instead of 11 separate fixes: `HttpServer.awaitPort()`
  (six copies of a polling loop) and `respondWith { }` (five anonymous
  systems).

No suppressions were needed.

## Revisit when

- detekt 2.0 goes stable and supports this repo's Kotlin: re-check the rule
  names and whether type resolution became the default.
- A curated rule fights the codebase twice: move the stance into the config
  with its reason, or drop the rule.
- A second architecture rule needs a different path scope: `ForbiddenImport`
  takes one configuration, so that is the moment for a small custom rule or
  a module boundary.
