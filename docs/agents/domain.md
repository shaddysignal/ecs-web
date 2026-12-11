# Domain Docs

How the engineering skills should consume this repo's domain documentation when exploring the codebase.

## Before exploring, read these

- **`GLOSSARY.md`** at the repo root.
- **`docs/decisions/`**: this repo's ADRs. Read the ones that touch the area you're about to work in. (This repo keeps ADRs in `docs/decisions/`, **not** `docs/adr/`. Treat `docs/decisions/` wherever a skill says `docs/adr/`.)

If any of these files don't exist, **proceed silently**. Don't flag their absence; don't suggest creating them upfront. The `/domain-modeling` skill (reached via `/grill-with-docs` and `/improve-codebase-architecture`) creates them lazily when terms or decisions actually get resolved.

## File structure

Single-context repo:

```
/
├── GLOSSARY.md                 ← created lazily
├── docs/decisions/
│   ├── 0001-pin-build-jvm-with-daemon-jvm-criteria.md
│   ├── …
│   └── 0048-live-responses.md
├── core/   app/   examples/
```

## ADR conventions

- File name: `NNNN-kebab-slug.md`, numbered from the highest existing ADR + 1.
- Body: context → options considered → choice → why, ending with a **"Revisit when"** trigger.
- Link new ADRs from `ROADMAP.md` / `TODO.md` where the work is tracked.

## Use the glossary's vocabulary

When your output names a domain concept (in an issue title, a refactor proposal, a hypothesis, a test name), use the term as defined in `GLOSSARY.md`. Don't drift to synonyms the glossary explicitly avoids.

If the concept you need isn't in the glossary yet, that's a signal: either you're inventing language the project doesn't use (reconsider) or there's a real gap (note it for `/domain-modeling`).

## Flag ADR conflicts

If your output contradicts an existing ADR, surface it explicitly rather than silently overriding:

> _Contradicts ADR-0012 (world-per-request), but worth reopening because…_
