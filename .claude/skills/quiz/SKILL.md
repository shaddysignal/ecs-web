---
name: quiz
description: Run an ecs-web quiz round from docs/QUIZ.md. Use when the user says "quiz me", or accepts a quiz offered after a milestone.
---

# Quiz round

The round measures what stuck and re-teaches what didn't. Its record, the
**Quiz history** at the bottom of `docs/QUIZ.md`, steers the next round.

## 1. Plan

Read the last round's **Focus for round N** in the quiz history, and the
ADR sections added since that round.

Pick 6–8 topics:

- every focus item, posed as a **fresh applied scenario**: a situation the
  bank's wording never used, which the user's mechanism must explain
  (retesting in new scenarios is what moved round-1 misses to solid);
- the rest from ADRs added since the last round, plus one never-quizzed ADR.

**Done when** each topic has its scenario question and its target answer
written down for yourself.

## 2. Ask

One question at a time; wait for the answer before showing anything. Grade
each **solid**, **partial** or **miss**. On partial or miss, teach the
mechanism (the why behind the rule) in a few sentences, then move on. The
user may skip a question; a skip and any feedback they give are recorded as
given.

**Done when** every planned topic is graded or skipped.

## 3. Record

Append to the quiz history:

```markdown
### Round N — YYYY-MM-DD (after vX.Y)

Result: a solid, b partial, c miss. One-line trend.

| Topic | Result | Note |
|---|---|---|
| Topic (ADR nnnn) | ✓ solid / ~ partial / ✗ miss | What they had, what was taught |

**Focus for round N+1:** the misses and partials, named precisely.
```

Run `python3 scripts/export-anki.py` (any `QUIZ.md` edit) and remind the
user to re-import.

**Done when** every asked topic has a row and the next focus is written.

## 4. Follow through

If an answer exposed a real framework defect (round 3 found cross-world
handle aliasing, fixed by ADR 0033), propose a `ROADMAP.md` item to the
user. If a miss repeats across rounds, offer the matching `/break-it`
exercise.
