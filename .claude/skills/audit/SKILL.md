---
name: audit
description: Gap sweep of ecs-web through a user-chosen lens, with live probes, ending in a planning checkpoint the user resolves.
disable-model-invocation: true
---

# Audit

An audit finds where the framework stands against an outside yardstick and
hands the user a prioritisation decision. Earlier audits, for their method:

- **#1** plan-vs-code gap analysis: `docs/GAPS.md`, lower sections.
- **#2** scenario-driven, three live probe apps under `examples/`:
  `docs/AUDIT-SCENARIOS.md`.
- **#3** RFC 9110/9111/9112 conformance + Ktor/Spring parity:
  `docs/GAPS.md`, top section.

## 1. Lens

Offer the user lenses: a repeat of #1–#3, or a new one (security threat
model, load and resource behaviour, docs-vs-code accuracy, a from-scratch
newcomer tutorial). Recommend the one least covered by earlier audits.

**Done when** the user has chosen the lens and its scope.

## 2. Sweep

Read the earlier audits and `ROADMAP.md` so closed items stay closed and
open ones are cited by number rather than re-found. Then probe live wherever
behaviour is observable: start the app (`./gradlew :app:run`, or an
example's `run`) and send real requests with `curl`, or raw bytes with
`printf 'GET / HTTP/1.1\r\n\r\n' | ncat localhost 8080` for spec corners
curl normalises away.

**Done when** every finding carries its evidence: the probe sent and the
response observed, or the label `(unprobed; absent by construction)` with
the code location that shows the absence.

## 3. Write up

New top section in `docs/GAPS.md` (scenario-style audits get their own
`docs/AUDIT-<NAME>.md`):

- `# Audit #N (YYYY-MM-DD): lens`, then a paragraph on method;
- tiers ranked by severity, spec and security defects first; each finding
  numbered, a bold one-line title, evidence, the fix sketched with its file;
- what went right, with the same honesty;
- how this audit reads against the earlier ones;
- `## Suggested shaping (for decision, not decided)`: findings grouped into
  candidate versions.

**Done when** every finding from step 2 sits in a tier.

## 4. Checkpoint

Add to `ROADMAP.md`, after the last shipped version:

```markdown
## ⚠ Planning checkpoint #N (YYYY-MM-DD) — audit #N, pending user decision
```

with a short summary linking the audit. Then put the suggested shaping to
the user as options.

**Done when** the user has decided the order. Retitle the heading
`— resolved by user decision`, lay out the chosen version sections, and on
the user's go commit as `Audit #N: lens (where it lives)`.
