# ecs-web

A Kotlin web framework on Netty whose request pipeline is an
Entity-Component-System, run as a **learning project**: the user's
understanding is the deliverable, working code is the vehicle. Vision,
principles and the version plan live in `ROADMAP.md`.

## Done

A change is done when `./gradlew build detektMain detektTest` passes (the CI
gate) and its decision trail below is written. Plain `detekt` is not the
gate: it runs without type resolution and silently skips every rule that
needs types (ADR 0051). Formatting findings are mechanical: fix them per
task with `--auto-correct` (e.g. `./gradlew :core:detektMain --auto-correct`).

## Guardrails

- Apps and `examples/` compile with zero `io.netty` imports; Netty types stop
  at the `io.ecsweb.core.http` adapter (ADR 0021).
- `io.ecsweb.core.ecs` imports nothing from `io.ecsweb.core.http`; the
  dependency arrow points http → ecs (ADR 0014; detekt's `ForbiddenImport`
  gates it).
- Extract everything from a Netty message before `scope.launch`:
  `SimpleChannelInboundHandler` releases its pooled `ByteBuf` when
  `channelRead0` returns (ADR 0013).

## The user decides

You prepare decisions; the user makes them. Every design fork and every tool
finding (detekt, compiler warning, review) goes to the user as options plus
your recommendation, before any change (`AskUserQuestion` fits). Lint
findings have three options: fix the code, suppress with a written
justification, or change `config/detekt/detekt.yml`. Purely mechanical fixes
(line wraps) go in directly and get mentioned. `LoopWithTooManyJumpStatements`
has a standing ruling of "fix", re-confirmed with the user on each new
occurrence.

Explain each decision in conversation as you make it: the ADR is the record,
the conversation is the lesson.

## Decision trail

- Non-trivial decision → an ADR in `docs/decisions/` (conventions in
  `docs/agents/domain.md`).
- New concept → questions in `docs/QUIZ.md`. After **any** `QUIZ.md` edit,
  run `python3 scripts/export-anki.py` and remind the user to re-import in
  Anki with "Update existing notes". Card guids (`ecsweb-quiz-qN`) key the
  user's Anki scheduling, so question numbers are permanent: append new
  numbers, keep existing ones.
- `TODO.md` is the checklist ledger; `ROADMAP.md` is the version plan.

## Workflows

Project skills in `.claude/skills/`: `milestone` (ship a version), `quiz` (a
quiz round), `audit` (gap sweep), `break-it` (hands-on invariant exercise).

## Agent skills

### Issue tracker

Issues live in GitHub Issues, managed with the `gh` CLI. See `docs/agents/issue-tracker.md`.

### Triage labels

Default vocabulary: needs-triage, needs-info, ready-for-agent, ready-for-human, wontfix. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: root `GLOSSARY.md` (created lazily) + ADRs in `docs/decisions/`. See `docs/agents/domain.md`.
