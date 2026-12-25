> **Superseded.** The current list of open findings is in `design-review-open.md`. This file is kept as history.

# Third review of design.md (after the changes for four more review comments)

Date: 2026-12-12. Reviewed: `design.md` as it stood that day, with the matching changes in `decisions.md` and `context.md`. `design.md` was not edited. Earlier reviews: `design-review.md` (R-1 to R-27) and `design-review-round2.md` (N-1 to N-8).

**How I checked.** I re-read the whole design and the ten commits since the second review. Nothing was run. Statements about third-party libraries and websites come from general knowledge and are marked "to check".

Estimates and the timeline are left out, as you asked.

## Verdict

All four changes are good. Two of them are better than what I suggested: the single revise run for every plan change (DD-20), and contract coverage added to the effective contract (DD-22). The decision to let the framework act only where a developer chooses it (DD-23, DD-24) fixes the adoption risk properly.

The new freedom in DD-23 and DD-24 has a price. Normal Copilot work and agent steps now share one repo, and small changes to existing services are now in scope. The rules written earlier assumed neither. That is where the new findings are: N-9, N-10 and N-11 are the ones to settle before the build.

Still not taken up: the eight findings of the second review (N-1 to N-8) and most of the first review's minor ones. Part 3 lists them.

**Numbering.** Section 13 of the design still numbers comments in the order you gave them. In this file "R-n" and "N-n" always mean the review files' numbers.

| Section 13 of the design | Topic | Review files |
|---|---|---|
| R-1 | Precheck counting | R-6 |
| R-2 | Pilot on the ADO stub | R-1 |
| R-3 | Who runs each stage's loop | R-2 |
| R-5 | Guards and prompts in subagents | R-5 |
| R-6 | The locked plan file | R-3 |
| R-7 | The egress limit | R-4 |
| R-8 | Contract tests | R-7 |
| R-9 | Setup changes all Copilot use | R-8 |

## Part 1. The four changes

### The locked plan file (review R-3; DD-20): fixed
The lock stays, and one revise run covers review comments, late answers and splits. The jar checks each revision (done tasks and ticks untouched, every change naming its reason) and logs it. Edits outside a revise run stop the loop. Changes after the plan PR go on the top of the stack, so a late answer never forces a rebase.

One small gap: see N-17, first point.

### The egress limit (review R-4; DD-15, DD-21): fixed
D-010 settles the question: the proxy lets traffic through, so the framework keeps the limit itself. DD-15 now has its own egress layers, and your documentation request is handled through the jar, with an allow list, a log and no search.

Left over: see N-13 and N-14.

### Contract tests (review R-7; DD-22): fixed
A validator judges, the effective contract replaces disabled tests, skipped and missing tests are found from the test reports, and coverage of operations and response codes stops a happy-path-only suite from passing. Q-038 also corrected the record: the teams have no contract tests today.

Left over: see N-9, N-11 and N-15.

### Setup changes all Copilot use (review R-8; DD-23, DD-24): fixed
User-wide, setup now only adds the commands and turns auto-update and telemetry off. Instructions travel in the briefs. Guards are installed per repo, act only while an agent step is open, and keep their fixed rules in the scripts. D-048 draws a clear line between the workflow's agents and normal Copilot.

Left over: see N-10, N-12 and N-16.

## Part 2. New findings from the changes

### N-9. The builder can widen the contract it is judged against (Major)
**Where:** DD-22, "The effective contract"; section 4.2, agent tools.

**Problem.** The effective contract is built from patches in `contract/deviations.yaml`. The jar refuses a patch that does not belong to "a declared deviation with an owner and an answer or assumption". Deviations are declared in `clarifications.md`.

Both files sit in the feature folder, and the builder may edit anything. `plan.md` is locked after the plan PR (DD-20). These two files are not. So a builder facing a red contract test has a shortcut: add a deviation with an assumption and a patch, and the test goes green. The effective file itself is guarded, but its inputs are not.

The jar also checks that a patch belongs to a deviation, not that the patch does only what the deviation says. A patch for "rename one field" could also drop a `required` list.

A person sees the difference only later, in the PR description.

**Suggestion.**
- Lock `clarifications.md` and `contract/deviations.yaml` the way `plan.md` is locked. They change only in a griller run that the jar opens for a recorded reason, which is an answer or an accepted assumption.
- A mismatch the builder finds during the build is raised with `aisdlc questions add`. It reaches the developer as an `ask`, like any other question.
- Show each patch to the developer when the deviation is accepted, as the plain difference between the two contracts, not only later in the PR.

### N-10. Normal Copilot work can be swept into an agent's commit (Major)
**Where:** DD-24, "Normal Copilot alongside"; DD-4, `task done`; DD-23.

**Problem.** DD-24 lets the developer use plain Copilot in the same repo between agent steps. DD-4 says `task done` commits "the code together with `plan.md`", and the tree hash covers the whole working tree.

Put together: a developer makes an unrelated change between steps and does not commit it. The next task's commit takes it along, under the trailer "AI-Assisted ... task P1-T4". The audit record (D-042) then credits the agent with the developer's work, and the phase PR holds a change that belongs elsewhere.

The same applies to the branch. A developer who switched to another branch for other work, then runs the driver again, would have the builder working on the wrong branch.

**Suggestion.** Before it issues an `agent` answer, `step` checks two things and answers `human` if either fails:
- the working tree is clean, apart from the files the jar owns ("commit or stash your changes first");
- the checked-out branch is the one the current phase expects.

### N-11. Small changes and second features have no contract path (Major)
**Where:** DD-24, `quick` mode; DD-22; section 3, layout.

**Problem.** Two things that the first slice (one new API) never met are now in scope.
- **`quick` mode names "a new field" and "a mapping change" as its uses.** Both change the API. But `quick` goes straight from a one-line description to a plan. It has no step to pin a newer contract and none to declare a deviation. The contract tests would then fail against the old contract, or the builder would be tempted into N-9's shortcut.
- **The contract lives in the feature's folder:** `docs/aisdlc/<feature>/contract/`. The service's tests read the effective contract from there. When a second feature touches the same service, there are two feature folders with two contracts. The design does not say which one the service's tests read after the first feature is merged.

**Suggestion.**
- Give each service one place for its contract files, outside any feature folder, for example `docs/aisdlc/_contract/`. Every feature updates it. The feature folder keeps only what that feature changed.
- In `quick` mode, the first step asks one question: "Does this change the API?" If yes, the jar runs the pin step and a short griller run for the deviation, before the plan.

### N-12. A step left open blocks normal Copilot in that repo (Minor)
**Where:** DD-23, "act only during agent steps"; DD-19. This extends N-5.

**Problem.** The guards apply all their rules while `guard.json` says an agent step is open. If the builder's run dies, or the developer closes the terminal, the step stays open. From then on the developer's normal Copilot session in that repo is refused commits, pushes and network commands. The design gives no way to close the step.

A feature that is dropped has a related problem: the guards are removed by `aisdlc report`, which a dropped feature never reaches.

**Suggestion.**
- Each open step has a time limit (the lease from N-5). After it, the guards treat the step as closed.
- `aisdlc step --abandon` closes it at once, and `aisdlc status` shows an open step with its age.
- `aisdlc close <feature>` ends a feature without a report and removes the guards.

### N-13. The main session drives the workflow but sits outside its limits (Minor)
**Where:** D-048; DD-3; DD-15, egress layer 1.

**Problem.** D-048 says the hard limits bind "the framework's own agents", and normal Copilot stays under enterprise policy. The main session is on both sides. It is the developer's normal session, with Copilot's web tools, and it is also the workflow's driver: it reads the briefs and asks the grilling questions. Between steps no guard applies to it. A helpful main session could search the web to help answer a grilling question, and the design's content would go out in the search.

**Suggestion.** Say which side the driver is on. I suggest: while a driver run is active, from the first `step` until a `human`, `stop` or `done` answer, the network rules apply to the main session as well. The driver's text also says it does nothing except carry out `step` answers.

### N-14. Three gaps in `docs web` (Minor)
**Where:** DD-21; Appendix A; spike item 16.
- **Redirects.** A page on an allowed site can redirect to a site that is not allowed. The jar should check the list again at every redirect and stop when the target is off it.
- **Site search.** "No web search" is the rule, but most of the listed sites have their own search page, reached by a URL with a query string. That sends the agent's words to the site. The "nothing goes into a URL" rule is only an instruction. The jar can enforce it: refuse query strings by default, and cap the URL's length.
- **Pages built by script.** Some documentation sites return an almost empty page to a plain request and fill it in with JavaScript. I believe IBM's documentation site is one. To check: have spike item 16 fetch one page from every site in the catalogue and confirm that readable text comes back.

### N-15. Two unknowns about the contract-test library (Minor)
**Where:** DD-22; DD-16, item 4.
- **Does the validator work with Spring Boot 4 and Java 25?** The library's Spring adapters follow Spring's releases with a delay. To check in the spike, with a ten-line test. Fallback: `aisdlc-contract-test` calls the validator's core, which does not depend on Spring, through a thin adapter of our own.
- **A pilot tool becomes a build dependency of real services.** Every service that used the framework once keeps `aisdlc-contract-test` in its POM, also for developers who never use the framework, and in the enterprise pipeline. Say this plainly as a decision. If it is unwanted, the alternative is to generate the base test class into the service as source and depend on the validator directly; the coverage record would then need another route.

### N-16. A team kit can undo DD-23 (Minor)
**Where:** DD-23; section 5, rows "Skills and agents" and "Hooks"; section 6, setup. This extends R-20.

**Problem.** The team kit is registered as a second user-wide plugin. Section 5 still allows "optional team hooks". A team kit with hooks, or with skills the model may pick by itself, brings back exactly what DD-23 removed: effects in every Copilot session.

**Suggestion.** `lint-kit` refuses a team kit that has plugin-level hooks, a skill without `disable-model-invocation: true`, or an agent whose description does not limit it to aisdlc briefs. Team guards go through `guard.json`, like the platform's.

### N-17. Smaller gaps in the new sections (Minor)
- **Who decides that a late answer "differs"?** DD-20 has the jar open a revise run when it does. The jar cannot compare two sentences for meaning. Either the person importing the answer marks it "as assumed" or "different", or the griller checks every late answer in a short run.
- **From `understand` to `full`.** A developer will often grill now and build after the BA has answered. Say that a feature started in `understand` mode can continue in `full` mode without starting again.
- **The spec PR.** `understand` mode ends with "an optional spec PR". Section 2 says the spec PR is built after the pilot. One of the two needs changing.
- **Coverage in early phases.** Phase 1 cannot exercise every operation, so the coverage warning will fire on every phase but the last. Judge coverage against the operations the phase's tasks name, or only on the last phase.
- **A task finished by hand after failed attempts.** `--by-hand` leaves the trailer off, though the agent wrote part of the code. A third state, "agent-started, finished by developer", keeps the record true.

### N-18. Text left behind by the edits (Minor)
- **Header:** still "draft v2", and "Inputs: D-001 to D-046". D-047 and D-048 now exist.
- **The picture in section 1:** lists hooks in the plugin, and "Outbound only" omits the documentation list.
- **DD-16, item 1:** the plugin zip still lists instructions and hooks. Setup says the plugin holds skills and agents only.
- **Spike item 5:** the fallback still installs "a user hook file", which DD-23 rules out.
- **Spike item 14:** refers to "DD-15 layers 1, 2, 5 and 6". DD-15 was renumbered, and the merge list has no layer 6.
- **Section 6:** the leftover sentence under "Copilot engine" is still there (R-27).
- **Section 4.4:** the `guard-files` row still lacks the rule that keeps the griller and planner in the feature folder (R-21). N-9 gives it a second reason.
- **Order of sections:** DD-24 runs straight into the heading of section 3, and Appendix A sits between sections 11 and 12.
- **Of the three spike checks promised under R-5,** network reach and unrelated repos are in. The UI's packaging (R-16) is still missing.

## Part 3. Everything still open

### From the second review
| ID | Finding | Status |
|---|---|---|
| N-1 | A builder run that changes nothing gets its task ticked | **Open.** Still the smallest fix with the largest effect |
| N-2 | Review comments on a code PR have no way back into the workflow | **Open.** DD-20 covers comments on the plan only |
| N-3 | The report is written before its facts exist; the rework count misses agent-made fixes | **Open.** DD-24 now records hand tasks, which helps one part |
| N-4 | Any agent can report a step as done | **Open** |
| N-5 | Two front ends can pick up the same step | **Open**; N-12 adds a second reason for a lease |
| N-6 | A failed precheck cannot be rerun; every red counts against the builder | **Open** |
| N-7 | Review fixes are neither counted nor bounded | **Open** |
| N-8 | Housekeeping | **Open**; N-18 replaces it |

### From the first review
| ID | Finding | Status |
|---|---|---|
| R-10 | Stacked PRs on ADO: merge order, unprotected phase branches | **Open** |
| R-11 | Chunk IDs contain section numbers | **Open** |
| R-12 | Evals rest on one sample | **Open** |
| R-13 | The merge layers are overstated | **Open.** The egress half is fixed. For merging: Credential Manager is readable by the agent's shell, and in the pilot there is no PAT at all |
| R-14 | Trailer: unverified model, lost in a squash merge | **Open** |
| R-15 | CLI permission posture | **Mostly fixed.** Allow rules now go into the repo's local settings, though still only as a fallback |
| R-16 | Engine JAR and the Spring Boot class path | **Open** |
| R-17 | Grilling follow-up; who marks a question answered | **Open** |
| R-18 | No stakes or blocking field on questions | **Open** |
| R-19 | What a retry starts from; destructive git commands | **Open** |
| R-20 | Team kit unversioned and can run code | **Open**; see N-16 |
| R-21 | Guard table and agent table disagree | **Open**; see N-18 |
| R-23 | UI token readable from the page | **Open** |
| R-25 | Which Java runs what | **Open** |
| R-26 | Review findings "must be proven" | **Open** |
| R-27 | Text fixes | **Partly**; see N-18 |

Closed or replaced: R-1 to R-8, R-9 (withdrawn), R-22 (now N-3), R-24 (now N-5).

## Suggested order for the next round
1. **N-1 and N-10.** Both are one-line rules in the step engine: an attempt must change something, and a step starts only on a clean tree and the right branch.
2. **N-9.** Lock the files that decide what the contract tests accept.
3. **N-11.** Where the contract lives for a service, and what `quick` mode does when the API changes.
4. **N-2 and N-3.** The way back from PR review, and the pilot's measures.
5. **N-5 and N-12.** One lease mechanism answers both.
6. **R-11 and R-12.** They shape the first slice.
7. The minor ones, in one batch.
