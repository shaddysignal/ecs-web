# 0016 — Quality gates: detekt in the convention plugin, CI on every push

**Date:** 2026-08-26 · **Status:** accepted — extended by
[ADR 0051](0051-quality-gates-type-resolution-formatting.md): the gate
command is now `./gradlew build detektMain detektTest`, and the "wraps
formatting rules" claim below only became true there.

## Context

Phase 0's last open item: nothing prevented committing a broken build (this
project *started* in that state). And no static analysis existed.

## Decision 1 — detekt, applied via the convention plugin

- **Why detekt over ktlint:** ktlint is formatting only; detekt does static
  analysis (complexity, exception hygiene, coupling) *and* wraps formatting
  rules. One tool, wider net.
- **Wired into `buildsrc.convention.kotlin-jvm`**, so every module — current
  and future — gets it by applying the convention it already applies. A
  quality gate configured per-module is a gate someone forgets.
- **`buildUponDefaultConfig = true` + a small override file** whose rule is
  written at its top: every entry is a *deliberate disagreement* with the
  defaults, with a why. An empty-ish config that inherits maintained defaults
  beats a 700-line fork nobody re-reads.

## Decision 2 — how the first findings were triaged (the useful part)

Six findings, three different correct responses — the triage is the skill:

1. **Fix the code** (most findings): `App.kt` was still outside the
   package-directory convention (caught what ADR 0005's cleanup missed —
   the tool now enforces what was previously discipline) and held two
   unrelated top-level declarations → split into `App.kt` + 
   `GreetingSystem.kt` under `io/ecsweb/app/`; an over-long test line;
   a missing trailing newline.
2. **Suppress locally, with justification** (`World`, `TooManyFunctions`):
   the read+mutation surface is one cohesive contract (ADR 0002); splitting
   the class to satisfy a counter would hurt the design the rule exists to
   protect. Earlier in this phase, the same treatment for the *deliberate*
   catch-alls: the transport-availability probes (`catch (Throwable)` **is**
   the correct semantics for "is epoll usable") and the handler's boundary
   catch (ADR 0011's fail-fast has to land somewhere). A suppression with a
   reason is documentation; a config-wide disable is amnesia.
3. **Disagree with the default, in config** (`ReturnCount` 2 → 3): guard
   clauses are idiomatic Kotlin; this is a *project-wide* style stance, so it
   belongs in the shared config, not scattered suppressions.

Heuristic: code fix when the tool is right; local suppression when the code
is right *here*; config change when the code is right *everywhere*.

## Decision 3 — CI (GitHub Actions) over a pre-push hook

`.github/workflows/ci.yml`: checkout → JDK 21 (launcher only — the daemon
self-provisions via ADR 0001, which is what makes this workflow four steps) →
`./gradlew build detekt` on pushes to main and all PRs. Chosen over a git
pre-push hook because hooks are per-clone opt-in and skippable; CI is the
gate everyone shares. Benchmarks are deliberately excluded — shared runners
produce noise, not measurements (ADR 0017).

## Revisit when

- A rule fights the codebase repeatedly → move the stance into the config.
- CI needs a cache-hit rate check or matrix (macOS for kqueue paths) —
  add lanes when a real regression class appears.
