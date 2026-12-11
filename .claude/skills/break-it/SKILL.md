---
name: break-it
description: Hands-on ecs-web exercise — deliberately violate an invariant on a throwaway branch, predict the failure, watch it happen.
disable-model-invocation: true
---

# Break it

Reading a rule doesn't teach its mechanism; watching its violation fail
does. Each exercise is a minimal edit that breaks one invariant, run on a
throwaway branch and always restored.

## Catalog

| Slug | The break | Mechanism it teaches |
|---|---|---|
| `bytebuf` | In `HttpRequestHandler.channelRead0`, move `HttpRequestComponent.from(msg)` inside `scope.launch` | Reference counting + pooled buffer reuse: `msg` is released when `channelRead0` returns (ADR 0013) |
| `barrier` | In `SystemPipeline` (`ecs/System.kt`), launch isolated systems without the per-phase `coroutineScope { }` | `coroutineScope` waits for every child and cancels siblings on failure: the phase barrier (ADR 0004) |
| `swallow-cancel` | Delete `catch (e: CancellationException) { throw e }` in `HttpRequestHandler`, so the generic catch eats it | Cancellation must propagate: timeouts and drain rely on it (ADR 0023) |
| `eager-commands` | Make `EntityCommands` (`ecs/World.kt`) mutate the world immediately instead of buffering | Buffer visibility at phase boundaries (ADR 0002, 0011, 0025) |
| `unsalted` | Pass `salt = 0` to `EntityAllocator` in `World` | Cross-world stale-handle aliasing (ADR 0033) |
| `mdc` | Replace `MDCContext(...)` with a plain `MDC.put` before `launch` | Thread-locals are lost across suspension and thread hops (ADR 0020) |

New exercises join the table when a quiz miss repeats on a concept that has
a breakable invariant.

## 1. Pick

Recommend the exercise matching the current **Focus** in `docs/QUIZ.md`'s
quiz history (`bytebuf` until it has been run); the user chooses.

**Done when** the user has chosen, the working tree is clean (offer to
stash if it isn't), and you are on a new branch `break-it/<slug>`.

## 2. Predict

Before any edit, the user predicts: which tests fail (or what a load run
shows), the symptom, and the mechanism behind it. Ask for all three; take
"no idea" as an honest prediction.

**Done when** the prediction is written in the conversation.

## 3. Break and observe

Make the minimal edit and show the diff. Run the relevant tests, and for
buffer exercises add `-Dio.netty.leakDetection.level=paranoid`. Where tests
stay green, drive real traffic (`./gradlew :app:run` plus concurrent
`curl`) since some breaks only show under load or timing.

**Done when** the failure is observed and shown, or everything stays green
under tests and load. Green is a finding in itself: the invariant is
unpinned.

## 4. Debrief

Lay the observation beside the prediction. The user explains the mechanism
in their own words; teach only the gap. For an unpinned invariant, propose
a pinning test to the user.

**Done when** the user's explanation names the mechanism, not the rule.

## 5. Restore

`git switch main` and `git branch -D break-it/<slug>`, then pop any stash.
Append to `docs/QUIZ.md`'s quiz history:

```markdown
### Break-it — YYYY-MM-DD: <slug>

Predicted: …  Observed: …  Explanation: solid / partial. Pinned: yes / test proposed / no.
```

and run `python3 scripts/export-anki.py`.

**Done when** `git status` shows only the `QUIZ.md` / `QUIZ.anki.txt`
change, on `main`.
