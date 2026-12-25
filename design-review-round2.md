> **Superseded.** The current list of open findings is in `design-review-open.md`. This file is kept as history.

# Second review of design.md (after the changes for four review comments)

Date: 2026-12-12. Reviewed: `design.md` as it stood that day, 212 lines changed since the first review. `design.md` was not edited. The first review is in `design-review.md`.

**How I checked.** I re-read the whole design and the five commits. Nothing was run. As before, statements about Azure DevOps come from general knowledge.

## Verdict

The four changes are good, and DD-19 (the jar runs each stage's loop) leaves the design clearly better than before. Each of the four is checked below.

Three things stand between this draft and approval as the basis for the build:
1. **The changes opened a few new gaps.** One matters: as written, a builder run that changes nothing gets its task ticked (N-1).
2. **Twenty-two of the first review's 27 findings have not been taken up yet.** Four of them are major and still decide whether the build goes smoothly: R-3, R-4, R-7 and R-8.

R-9 (the estimate) is withdrawn at the user's request: estimates are not a concern.

The spike can still start now.

**A numbering problem to fix first.** Section 13 of the design numbers the comments R-1, R-2, R-3, R-5 in the order you gave them. `design-review.md` uses the same labels for different findings. The two now disagree:

| Section 13 of the design | Topic | `design-review.md` |
|---|---|---|
| R-1 | Precheck counting | R-6 |
| R-2 | Pilot on the ADO stub | R-1 |
| R-3 | Who runs each stage's loop | R-2 |
| R-5 | Guards and prompts in subagents | R-5 |

Suggestion: section 13 switches to the review file's numbers, because 22 more findings will arrive with those numbers. In this file, "R-n" always means the number in `design-review.md`, and new findings are N-1 to N-8.

## Part 1. The four changes

### Precheck counting (review R-6; DD-4): fixed, with one piece left
**Fixed.** `aisdlc test` is never counted, only the loop's `precheck` counts, `task done` checks, ticks and commits in one step, and the loop now knows the current task because it issued it. This is a cleaner answer than the one I suggested.

**Left over.** See N-1, N-6 and N-7 below.

### Pilot on the ADO stub (review R-1; DD-18): decided, and well specified
You chose to keep the stub. DD-18 gives the hand steps, a prefilled ADO link, human-only `pr record` and `pr merged`, and a lead time split into three parts. Spike item 12 tests it against real ADO. I have no objection to the decision.

**Left over.** See N-2 and N-3 below.

### The jar runs each stage's loop (review R-2; DD-19): fixed
`aisdlc step` holds the order and the decisions, the skills become one short driver, and the UI calls the same engine. Three details are especially good:
- results are judged from files and checks, never from an agent's reply;
- asking `step` again returns the same answer, so an interrupted run resumes;
- `step` never crosses a stage boundary on its own.

**Left over.** See N-1, N-4 and N-5 below.

### Guards and prompts inside subagents (review R-5): fixed for two of the five checks
Spike items 14 and 15 are thorough, with a fallback for each outcome. The design says the other three checks (network reach, the UI's packaging, guards in unrelated repos) will come with their findings, which is fine.

Two small notes on the git-hook fallback in item 14:
- `git commit --no-verify` and `git push --no-verify` skip those hooks. That is acceptable for a fallible agent, but the design should say so.
- If a repo sets `core.hooksPath`, hooks under `.git/hooks` are ignored. `aisdlc start` should check for it.

## Part 2. New findings from the changes

### N-1. A builder run that changes nothing gets its task ticked (Major)
**Where:** DD-4 ("an unchanged tree returns the earlier result") together with `task done` and DD-19.

**Problem.** Follow the rules as written:
1. Task T2 finishes. Its tree passed `precheck`, and it is committed.
2. `step` hands T3 to the builder. The builder changes nothing, or the driver reports back without running it.
3. The loop runs `precheck`. The tree is unchanged, so the earlier green result comes back.
4. `task done` asks: was the last `precheck` on this tree green? Yes. It ticks T3 and commits.

T3 is now marked done with no work behind it. The two rules are each right on their own; together they pass an empty attempt.

**Suggestion.**
- `task done` also requires a difference from the commit the task started on, and that the difference touches at least one file the task lists.
- An attempt that leaves the tree unchanged counts as a failed attempt, so the loop cannot spin on it.
- Add both cases to the unit tests listed in section 6.

### N-2. Review comments on a code PR have no way back into the workflow (Major)
**Where:** DD-7, DD-10, DD-18, stages 9 and 10.

**Problem.** The design handles two kinds of review: the reviewer agent in stage 9, and UI comments on `clarifications.md` and `plan.md` (DD-7). It does not handle the third kind, which is the one the pilot measures: a tech lead's comments on a phase PR in ADO.
- With the stub, the jar cannot read PR comments.
- No step or command means "fix this on phase 1". By the time the comments arrive, the developer is usually on phase 2 or 3.
- DD-10 says the developer runs `restack` after such a change. It does not say who makes the change, in which stage, or how the loop learns of it.

This is the fourth pain point in `context.md` (review and rework cycles), and DD-18 builds the "accepted output" measure on it.

**Suggestion.** Add a fix path to the step engine, for example `aisdlc fix --phase p1`:
1. The developer pastes or types the reviewer's comments. They are saved to `reviews/p1-pr.md`.
2. The jar checks out the phase branch and returns an `agent` answer for the builder, with those comments in the brief.
3. The usual `precheck` and commit follow.
4. The loop returns a `human` answer: run `restack`, then go back to where you were.

This also gives review R-3 its answer for the plan PR, where the same path applies to the planner.

### N-3. The report is written before the facts it reports exist (Major)
**Where:** stage 11; DD-9; DD-18.

**Problem.**
- Stage 11's exit check is "every phase has a PR", so the finish comes when the PRs are opened. The report must hold merge times, the reviewers' verdict and the rework after review. None of that exists yet.
- `report.md` is "committed at the finish". After the last PR is open, no branch is left to commit it to without another PR.
- Rework is counted as "commits added after the PR opened that lack the AI trailer". That misses two things:
  - a fix the developer hands back to the builder carries the trailer, so it does not count as rework, although a reviewer asked for it;
  - a task the developer finished by hand after a `stop` is committed by `task done` with the trailer, so it counts as agent output.

**Suggestion.**
- Split the report. The audit part (what was built, by which agent, with which assumptions) is committed with each PR. The measures part is produced by `aisdlc report --measures` at any time, from local state, and collected by whoever runs the pilot. It does not need to be in git.
- Count rework as every commit after the PR opened, split into agent and human.
- Record how each task was finished: by the builder, by the Opus builder, or by the developer.

### N-4. Any agent can report a step as done (Minor)
**Where:** DD-19, "Reporting back".

**Problem.** A subagent has a shell, and the `aisdlc` command is allowed. A builder that helpfully runs `aisdlc step --after A-17` triggers the precheck and the commit itself, receives the next task, and carries on in the same context. That skips the fresh context and the model the jar asked for. The ID is easy to find, because the brief's file name is `briefs/A-17.md`.

**Suggestion.**
- Give each answer a random token that is not in the brief. `--after` requires it.
- List, in section 4.2, the jar commands a subagent may run: `test`, `status`, `review record`, `questions add`. The guard denies the rest while an agent step is open.
- The driver passes the brief's path to the subagent, not its text, so the main session cannot reword it.

### N-5. Two front ends can pick up the same step (Minor)
**Where:** DD-19; DD-9. This replaces review R-24.

**Problem.** "Calling `step` without reporting returns the same answer again." That is right for a resume. It also means the CLI and the UI can both receive "run the builder on P1-T3" and both start it on one working tree.

**Suggestion.** The engine leases each `agent` answer to its caller, with a time limit. A second caller is told "in progress, started from the CLI at 10:42". When a lease runs out, the next brief says that an earlier attempt was interrupted and the tree may hold partial work. That also covers part of review R-19.

### N-6. A failed precheck cannot be run again, and every red counts against the builder (Minor)
**Where:** DD-4.

**Problem.**
- A precheck can go red for reasons that are not the builder's: the Maven mirror is down, a port is in use, a test is flaky. It still counts as a failed attempt.
- An unchanged tree returns the earlier result, so the developer cannot simply run it again.
- The hash leaves out only `plan.md`. A BA's answer imported during the build changes `questions.json`, and so cancels a green result and forces a full rebuild.

**Suggestion.**
- Add `precheck --force`, human-only and uncounted.
- Do not count a red result that failed before any test ran, such as a dependency that could not be resolved.
- Leave the whole feature folder out of the hash, not only `plan.md`.

### N-7. Review fixes are neither counted nor bounded (Minor)
**Where:** DD-4; stage 9. This is the open part of review R-6.

**Problem.** Section 13 says a precheck counts "in the build stage with a task open". Fixes after a review happen in stage 9 with no task open, so their red prechecks count for nothing. Inside one review round, the builder can fail any number of times with no escalation. D-011 also defines a failure as "a red build or a failed review", and the design still changes that without saying so.

**Suggestion.** Treat each review round's fix as a task for counting, with the same two-then-two rule. List the change to D-011 in section 11.

### N-8. Housekeeping after the edits (Minor)
- **Status line:** still "draft v2". Section 3 of the design now holds DD-18, and section 1 holds DD-19, out of number order. A reader looking for DD-18 will not find it between DD-17 and the end.
- **Section 11:** not updated. It should list the remaining decisions and the new estimate.
- **Section 4.4:** the `guard-files` row still lacks the rule that keeps the griller and planner inside the feature folder (review R-21). The new text says how the guard learns the agent, but the rule itself is missing.
- **Section 6:** the leftover sentence under "Copilot engine" is still there (review R-27).
- **DD-19's table:** the `human` example "wait for a BA's answers" reads against DD-11, which says nothing waits. Reword it to "import the BA's answers, or accept the recommended ones and press Next".
- **Eleven skills, one driver.** Five stage skills now do the same thing with a different stage name. Consider keeping only `start`, `next`, `status` and one `run <stage>` for re-running a stage. Fewer commands to learn fits D-008.

## Part 3. Where the first review's findings stand

| Review ID | Finding | Status now |
|---|---|---|
| R-1 | Pilot on the ADO stub | **Decided** (DD-18). See N-2, N-3 |
| R-2 | Who runs each stage's loop | **Fixed** (DD-19). See N-1, N-4, N-5 |
| R-3 | `plan.md` locked, but three decisions change it | **Open, and sharper.** DD-7 now says the planner revises the plan when its stage runs again, while `guard-files` still denies that edit. The step engine also has no rule for going back a stage |
| R-4 | Egress has one unchecked layer | **Open.** Needs your answer: does the network block other hosts? |
| R-5 | Spike checks inside subagents | **Fixed** for 2 of 5; 3 promised |
| R-6 | Precheck counting | **Fixed**, except the review rule (N-7) |
| R-7 | Contract tests: origin, granularity, replacement | **Open** |
| R-8 | Setup changes every Copilot session | **Open** |
| R-9 | Estimate and outside lead times | **Withdrawn** at the user's request: estimates are not a concern |
| R-10 | Stacked PRs on ADO | **Partly.** DD-18's table and spike item 12 cover the hand steps. Merge order and unprotected phase branches are open |
| R-11 | Chunk IDs contain section numbers | **Open** |
| R-12 | Evals rest on one sample | **Open** |
| R-13 | "Six layers" overstated | **Open.** One addition: in the pilot there is no PAT at all (the stub pushes with the git sign-in), so layer 2 is empty until the real integration |
| R-14 | Trailer: unverified model, squash merge | **Open** |
| R-15 | CLI permission posture | **Partly.** Spike item 15's fallback writes allow rules. Make that the plan, not the fallback |
| R-16 | Engine JAR and the Spring Boot class path | **Open** (promised as a spike check) |
| R-17 | Grilling follow-up; who marks a question answered | **Open** |
| R-18 | No stakes or blocking field on questions | **Open** |
| R-19 | What a retry starts from; destructive git commands | **Open** (N-5 covers part) |
| R-20 | Team kit unversioned | **Open** |
| R-21 | Guard table and agent table disagree | **Partly** (N-8) |
| R-22 | Report only at the finish | **Open**; N-3 replaces it |
| R-23 | UI token readable from the page | **Open** |
| R-24 | Two front ends on one tree | **Open**; N-5 replaces it |
| R-25 | Which Java runs what | **Open** |
| R-26 | Review findings "must be proven" | **Open** |
| R-27 | Text fixes | **Open** |

## Suggested order for the next round
Taken in this order, each one settles others:
1. **N-1.** Small, and it is a hole in the rules just written.
2. **R-3 with N-2.** Both are "changes after the plan PR is open". One fix path answers both.
3. **R-7.** Contract tests. It changes what the builder is asked to produce, so it should be settled before slice 1b starts.
4. **R-4 and R-8.** Both change what setup writes. R-4 needs your answer about the network first.
5. **N-3.** The pilot's measures.
6. **R-11 and R-12.** They shape slice 1a, so settle them before it starts.
7. The minor ones, in one batch.
