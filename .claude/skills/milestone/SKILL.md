---
name: milestone
description: Ship one ecs-web version end-to-end — theme, user-decided forks, code, ADR, quiz + Anki, ledgers, commit.
disable-model-invocation: true
---

# Milestone

One version (`vX.Y`) lands as one commit carrying its code, tests, ADRs,
quiz questions and ledger updates. Work the steps in order; each ends on its
**Done when**.

## 1. Scope

Read `ROADMAP.md`. If a `⚠ Planning checkpoint` is pending, resolve it with
the user first. Otherwise propose the next version's theme and item list
from the roadmap and confirm it with the user.

**Done when** the user has confirmed the version number, theme and item
list.

## 2. Forks

List every design fork the items contain before writing code: API shape,
phase placement, where a check lives, what is deferred. Put each to the user
as options plus your recommendation.

**Done when** every fork has the user's decision, recorded in the
conversation.

## 3. Build

Implement with tests beside each item. For coroutine or Netty-lifecycle
code, explain the mechanism as you go (it is the lesson). Detekt findings
stop the build step and go to the user per `AGENTS.md`.

**Done when** `./gradlew build detektMain detektTest` passes and every item has a test that
fails without it.

## 4. Measure (hot-path changes only)

If the version touches the per-request path (handler, processor, pipeline,
world), run `./gradlew :core:jmh` and compare against the last recorded
number in the ADRs (v0.5: ~5.7 µs/request).

**Done when** the delta is recorded in this version's ADR, or the step is
skipped with the reason stated.

## 5. ADRs

One ADR per decision cluster, numbered next after the highest in
`docs/decisions/`, following `docs/agents/domain.md`. Status line names the
user's decisions (e.g. `accepted (session model user-selected)`).

**Done when** every fork from step 2 is covered by an ADR section with its
"Revisit when".

## 6. Quiz

Append a `## ADR NNNN — Title` section to `docs/QUIZ.md` (before
`## Quiz history`) with 3–6 questions, numbered on from the highest
existing `**QN.**`. Format:

```markdown
**Q145.** Question text, posing an applied scenario.

<details><summary>Answer</summary>
Mechanism-level answer (HTML inside the block: <code>, <em>).
</details>
```

Ask why and what-happens-if, so the answer is a mechanism, not a rule
restated. Then run `python3 scripts/export-anki.py`.

**Done when** the export's card count equals the highest question number,
and the user has been reminded to re-import with "Update existing notes".

## 7. Ledgers

- `ROADMAP.md`: the version's section marked `✅ (date; what the user
  decided)`, each item `[x]` with its ADR link.
- `TODO.md`: check off any items this version closes.
- `README.md` **Status** paragraph rewritten for this version (version,
  headline features, test count).

**Done when** all three files describe the shipped version.

## 8. Commit

Get the test count by summing the `tests="N"` attribute across
`*/build/test-results/test/*.xml` after a fresh `./gradlew build`. Show the
user the commit message and commit on their go:

```
vX.Y: theme - headline, headline, headline

- One bullet per item: what it is and the mechanism that makes it work

ADR NNNN, quiz Qa-Qb (Anki: N cards), N tests.
```

**Done when** the commit exists on the user's go, or the user has declined.
Then offer a quiz round.
