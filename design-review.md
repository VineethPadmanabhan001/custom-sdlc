> **Superseded.** The current list of open findings is in `design-review-open.md`. This file is kept as history.

# Review of design.md (Phase 4, draft v2)

Date: 2026-12-12. Reviewed: `design.md` as committed that day, read against `context.md`, `decisions.md`, `synthesis.md`, the sample design and its answer key. `design.md` itself was not changed.

**How I checked.** I read the four documents in full and spot-checked the design's Copilot claims against `analysis/copilot-cli.md`, `analysis/copilot-sdk.md` and one SDK source file (`NativeRuntimeLoader.java`). Nothing was run. Statements about Azure DevOps behaviour come from my general knowledge and are marked "to check". Findings already handled in section 12 are not repeated.

## Verdict

The shape is right and the document is in good condition. Section 12 shows the first review was taken seriously, and DD-1, DD-2, DD-4, DD-7 and DD-11 are sound.

What remains is mostly of one kind: the v2 fixes were each correct on their own, but several of them now collide with each other (R-3, R-6), and the rollout carries more than its estimate admits (R-1, R-9).

**Recommendation:** approve the spike now, with the five extra checks in R-5. Hold approval of the design as the basis for the build until R-1 to R-8 are answered in a v3. Most are a paragraph each, and the spike week is enough time to write them.

| ID | Finding | Severity |
|---|---|---|
| R-1 | The pilot runs real features on the ADO stub | Decide |
| R-2 | "One definition" does not say who runs each stage's loop in the UI | Decide |
| R-3 | `plan.md` is locked after the plan PR, but three other decisions need to change it | Major |
| R-4 | The egress limit has one layer, and nobody has checked it exists | Major |
| R-5 | All the work now runs in subagents, but the spike does not test guards or permissions there | Major |
| R-6 | Precheck counting and ordering break on the build skill's own steps | Major |
| R-7 | Contract tests: where they come from, how finely they are disabled, what replaces them | Major |
| R-8 | Setup changes every Copilot session on the VDI, not only aisdlc work | Major |
| R-9 | Fourteen weeks is the old scope's estimate; outside lead times are not planned | Major |
| R-10 | Stacked PRs on ADO: merge order, policies and the documents that keep changing | Major |
| R-11 | Chunk IDs contain section numbers, so one inserted section makes everything stale | Major |
| R-12 | The evals rest on one sample and do not separate the jar's findings from the model's | Major |
| R-13 | "Six layers" overstates three of them | Minor |
| R-14 | The AI trailer states a model nobody verified, and a squash merge drops it | Minor |
| R-15 to R-27 | Smaller points and text fixes | Minor |

## Decide before approving

### R-1. The pilot runs real features on the ADO stub
**Where:** section 8, rows "Pilot" and "After the pilot"; D-033.

**Problem.** The pilot is "1–2 real features with the pilot team", and "real ADO integration" is listed after the pilot. So during the pilot `pr open`, `pr status` and `pr retarget` only record that a PR should exist.
- Developers would open and retarget every stacked PR by hand in the ADO web page. That is the fiddliest manual part of the whole workflow.
- Two of the four success measures depend on real PRs: lead time to first PR, and review and rework cycles (D-041).
- The stacking design (DD-10) would reach real users with no run against real ADO. Its risks are all on the ADO side (R-10).

**Suggestion.** Choose one and write it down:
1. Real ADO integration moves before the pilot, as its own slice. It needs the in-house tool and Q-031 (PAT scopes), so the request for both starts now.
2. The pilot is officially "PRs opened by hand". Then section 8 needs the manual steps, and the lead-time measure needs a note that it includes hand work.

I recommend option 1 for at least `pr open` and `pr retarget`.

### R-2. "One definition" does not say who runs each stage's loop in the UI
**Where:** DD-3, DD-17 ("one SDK session with that stage's agent selected"), section 7, sections 4.1 and 4.2.

**Problem.** In the CLI, the loop of each stage lives in the skill's text, run by the main session:
- `grill`: delegate to the griller, ask each question, record, repeat until nothing blocks.
- `build`: for each task, delegate to the builder, precheck, `task done`, commit, follow escalation.
- `review`: up to three rounds between reviewer and builder.

In the UI the stage's agent is selected directly, the Q&A screen does the asking and **Next round** re-runs the griller. The design does not say what runs the loop there. There are two readings:
- **The UI sends the skill to a main session**, which delegates to subagents as in the CLI. Then "that stage's agent selected" is wrong, and the UI inherits a loop controlled by prompt text.
- **Java runs the loop.** Then the skill bodies are used by the CLI only, the loop exists twice, and the parity evals (D-038) compare two different orchestrators.

Either is workable. Leaving it open means it gets decided by accident in slice 1c, after the skills are written.

**Suggestion.** Move the loop into the jar, which is DD-1 taken one step further. One command, for example `aisdlc next-action`, returns the single next step: "run agent X on task P1-T3", "ask GQ-007", "run precheck", "stop: needs developer". The skill in the CLI and the Java code in the UI both only carry out the answer. The loop then has one implementation and one set of unit tests, and the skills get shorter.

## Major

### R-3. `plan.md` is locked after the plan PR, but three other decisions need to change it
**Where:** DD-9 ("once the plan PR is open, only the jar changes `plan.md`"; `guard-files` denies agent edits) against DD-7, DD-11 and DD-4.

**Problem.** The jar has commands to tick a box and nothing else. But:
- **DD-7:** the `plan` skill revises the plan from review comments. With gates off, the tech lead's comments arrive on the plan PR, which is after the lock.
- **DD-11:** a late answer makes the planner "add a follow-up task to the current or next phase".
- **DD-4:** a retry may use "a smaller task", which means splitting one.

All three are an agent editing `plan.md` after the plan PR is open.

There is a second gap behind it: **where do the changes go?** `plan.md`, `clarifications.md` and `questions.*` keep changing for the life of the feature. If each change is committed on the plan branch, every BA answer forces a restack of the whole chain, and DD-10 says only the developer runs restack. If it is committed on the current phase branch, the plan PR never shows the plan that was actually built.

**Suggestion.**
- Add jar commands for the changes: `plan add-task`, `plan split-task`, and a `plan revise` mode that lifts the lock for one planner run and records who asked for it.
- State one rule for the living documents. I suggest: after the plan PR opens, changes to the feature folder are committed on the current phase branch, and each phase PR lists what it changed in the plan and the clarifications.
- Say what happens when the plan PR is rejected or heavily changed after phases are built. This is the known cost of D-022 with D-027, and the design should name it.

### R-4. The egress limit has one layer, and nobody has checked it exists
**Where:** DD-15, which says both hard limits "do not rest on any single control"; `guard-shell` in section 4.4.

**Problem.** Of the six layers, only layer 6 (the network) is about egress, and it is not ours. The sources disagree on whether it blocks anything:
- `context.md` says "Internet access exists through a corporate proxy", and D-010 says the framework generates no traffic "even though a proxy allows it".
- `context.md` also says "the network controls traffic".

If the proxy lets ordinary internet traffic through, the limit rests on nothing the design builds:
- `guard-shell` denies `curl` and `Invoke-WebRequest` only towards `dev.azure.com`. Every other host passes.
- The agents' tool lists say "read, search, edit, shell". Nothing says the CLI's web tools are left out.
- The CLI has URL permissions (`--deny-url`, `deniedUrls`; `analysis/copilot-cli.md` line 264) and the design does not use them.

**Suggestion.**
- Ask the user which it is: does the network block other hosts, or is D-015 a rule we must keep ourselves?
- Add our own layers either way: agent tool lists without web tools, `deniedUrls` written by setup, and `guard-shell` denying network commands to any host outside the allowed list.
- Add the spike check in R-5.

### R-5. All the work now runs in subagents, but the spike does not test guards or permissions there
**Where:** DD-3; section 9, items 3, 4 and 7.

**Problem.** DD-3 moved every thinking agent into a subagent. The spike tests the subagent's model (3) and instructions (4), but tests hooks only in general (7). Two questions decide whether DD-4, DD-5 and DD-15 work at all in the CLI:
- Does `preToolUse` fire for tool calls made **inside a subagent** on 1.0.96? If not, no guard sees the builder.
- How do permission prompts work for a subagent's tool calls? A subagent cannot use `ask_user`. If its shell and edit calls need approval and cannot prompt, the builder either stalls or needs "allow all", and then DD-5's "the approval is the click" has to hold under allow-all.

**Suggestion.** Add to section 9:

| # | Check | Why |
|---|---|---|
| 12 | Does `preToolUse` fire for a subagent's tool calls, and does the payload name the agent? | Guards on the builder; per-agent rules (R-21) |
| 13 | What happens when a subagent's tool call needs permission in an interactive session? | Whether a build phase can run without "allow all" |
| 14 | From the VDI shell, does a request to a host outside the allowed list connect? | R-4 |
| 15 | Does the SDK start from the shipping layout: a Spring Boot executable jar with the engine JAR outside it? | R-16 |
| 16 | Do the plugin's hooks fire in a repo that has no `.aisdlc` folder? | R-8 |

### R-6. Precheck counting and ordering break on the build skill's own steps
**Where:** DD-4; section 4.1 `build`; stage 8.

**Problems.**
1. **TDD's red step counts as a failure.** The skill says "failing test first", and DD-4 says "a red `precheck` counts as a failed attempt". A builder that confirms its new test fails by running `precheck` has used one of its two attempts. One real failure later it escalates to Opus on almost every test-first task.
2. **The reviewer can spend the builder's attempts.** The reviewer runs `precheck` as proof. A red result should not count against the current task.
3. **`task done` invalidates its own precondition.** The order is precheck, `task done`, commit. `task done` ticks a box in `plan.md`, which changes the tree whose hash the precheck recorded. Nothing says `commit` checks the hash, so code edited between `task done` and `commit` goes in untested.
4. **No `task start`.** Attempts are counted "on the current task", but no command tells the jar which task is current.
5. **A failed review does not escalate.** D-011 defines a failure as "a red build or a failed review". The design counts review rounds per phase and stops after three, with no move to Opus. That may be the better rule, but it changes D-011 without saying so.

**Suggestion.**
- Add `task start <id>`. Count attempts only on a `precheck` run by the builder after `task start`.
- Give the red step its own path: `aisdlc test <class>` for a single test, uncounted.
- Hash the tree without the files the jar writes, and make `aisdlc commit` refuse when the hash differs from the last green precheck.
- State the review rule and list it in section 11 as a change to D-011.

### R-7. Contract tests: where they come from, how finely they are disabled, what replaces them
**Where:** DD-11; section 4.5 `precheck`; the Haiku note in section 4.2.

**Problem.** DD-11 calls contract tests "the only automated check of the code against the original spec". Three things about them are unstated.
- **Who writes them.** For a new API nothing exists. If the builder writes the contract tests by hand, the check is the agent marking its own work. If they come from a validator that reads the pinned `contract/<name>.yaml`, they are a real check. The design says only that the setup "comes from the service's POM".
- **How finely one can be disabled.** With a schema validator, one deviation (C1: `orderId` against `orderNumber`) fails every test of that endpoint. `@Disabled` on all of them removes contract checking for the whole endpoint, not for one field.
- **What tests the clarification.** When the design wins, the old tests are disabled and nothing asserts the clarified behaviour. The deviation is then untested in both directions.

Also, the "no hidden switch-offs" rule needs a mechanism. Scanning source for `@Disabled` misses `@DisabledIf`, assumptions, surefire excludes, tags and plain deletion.

**Suggestion.**
- Name the contract-test mechanism the framework assumes, and say tests are generated from or validated against the pinned file.
- Handle a deviation as an overlay: the jar writes a patched copy of the contract, for example `contract/effective.yaml`, from the declared deviations, and the tests validate against that. Nothing is disabled, the clarified behaviour is tested, and pinning a newer contract shrinks the overlay. This fits DD-11 better than `@Disabled` does.
- Whichever is chosen, read the surefire reports: compare the skipped list with the declared deviations, and warn when the test count drops between prechecks.

### R-8. Setup changes every Copilot session on the VDI, not only aisdlc work
**Where:** section 6 "One-time setup"; section 4.4.

**Problem.** Setup works at user level:
- The plugin's hooks are registered for the user. `guard-shell` denies `git commit`, `git push`, `git merge` and `git rebase`. Unless it is scoped, it does so in every repo the developer opens with Copilot CLI.
- `COPILOT_CUSTOM_INSTRUCTIONS_DIRS` loads the platform instructions (Java 25, Spring Boot 4, autonomy rules) into every session, whatever the project.
- The default model becomes Sonnet for everything.

A tool that breaks ordinary Copilot use in other repos will be uninstalled, which is the adoption risk D-008 exists to prevent.

The guards also read their rules from `guard.json`, "written from the merged configuration". The design does not say what happens when the file is missing, or whether the hard-limit denials can be configured away. D-036 says they cannot.

**Suggestion.**
- The guards act only inside a repo that has `.aisdlc/config.yaml`. Elsewhere they allow at once.
- The hard-limit denials are fixed in the script. Only the soft rules come from `guard.json`. A missing `guard.json` inside an aisdlc repo means the strict defaults apply.
- Say plainly that the default model and the instruction folders are global, or find a per-repo route (spike item 6 already looks at repo settings).

### R-9. Fourteen weeks is the old scope's estimate; outside lead times are not planned
**Where:** section 8; section 11, item 7.

**Problem.**
- **Scope grew, the estimate did not.** Synthesis put Shape C at "2–3 months" for one developer. The review then added DD-4, DD-5, DD-9 to DD-12, DD-15, setup, update and packaging. The estimate went from 10 weeks to 14 because the slices were put in order, not because the new scope was costed. Slice 1b alone holds four agents, four skills, precheck, escalation, restack with squash handling, hooks on PowerShell 5.1, and the whole install path, in four weeks.
- **No slack.** The spike ends with "the design adjusted", and nothing is allowed for what it finds.
- **Other people's lead times are invisible.** Several things the plan needs are outside the developer's hands:
  - the Maven mirror proxying the SDK and its 150 MB engine JAR (spike item 1 cannot start without it);
  - approval of the SDK and engine (Q-037);
  - any application-control exception (Q-019);
  - the managed image carrying the platform install;
  - a real Confluence export (Q-024);
  - the baselines (Q-036);
  - PAT scopes and the in-house tool (Q-031, R-1).
- **Where the build happens is unstated.** Every spike check and every eval needs a licensed Copilot seat, which the personal laptop does not have. The design should say where the framework's repo lives and where its evals run. Section 6 implies ADO Pipelines, which have no Copilot sign-in.
- **The most valuable part waits nine weeks.** Slice 1a (grilling) answers the first pain point, needs no ADO, no stacking and no hooks, and is done in week 5. It then waits for the UI.

**Suggestion.**
- Add a "requests to raise in week 1" list to section 8, with an owner for each.
- Put two or three pilot developers on slice 1a with a real design document as soon as it is done. That gives real feedback and settles Q-024 early.
- Re-cost 1b, or split it into "build and review" and "install and packaging".

### R-10. Stacked PRs on ADO: merge order, policies and the documents that keep changing
**Where:** DD-10; "Human approval" in section 2; DD-15 layer 5.

**Problems.**
- **Branch policies protect `main`, not `aisdlc/<feature>/p1`.** A phase PR targets the branch below it, which normally has no policy. So layer 5 does not cover phase PRs until they are retargeted, and no reviewer is required on them. A PR may also lose its approvals when it is retargeted. To check on real ADO.
- **Merge order is not stated.** If someone completes p2 into p1 before p1 is merged, p1's PR silently grows to hold both phases. The design needs a rule: merge from the bottom, retarget before completing.
- **Branch deletion on completion.** Many ADO policies delete the source branch at merge. What ADO does to an open PR whose target has gone is to check before `pr retarget` is designed around it.
- **Restack is developer-only, and `guard-shell` denies `git rebase`.** Fine, but a developer who asks the agent to help with a rebase conflict is refused. Say so in the skill text.

**Suggestion.** Add a short "life of a stack" walk-through to DD-10: three phases, a fix requested on p1, p1 squash-merged, p2 retargeted. Then run that script against real ADO in the integration slice from R-1.

### R-11. Chunk IDs contain section numbers, so one inserted section makes everything stale
**Where:** DD-12; the example ID `5-3-carrier-service`.

**Problem.** DD-12 says an ID "survives edits elsewhere in the document". The example ID includes the heading number. Insert one section before section 5, and every later ID changes, so every finding and question that points at them goes stale. That is the case DD-12 exists to prevent.

Smaller cases of the same kind: two headings with the same text under one parent, and table rows hashed by position, where one inserted row shifts the rest.

**Suggestion.**
- Build the ID from heading text with the numbering removed, plus a suffix for duplicates.
- On re-ingest, match by content hash before matching by ID. A chunk with the same hash under a new path is a move, and its references follow it.
- Key table rows by their first column (the field name), not by position.
- Cap the file-name length. `context.md` already lists Windows path length as a risk.

### R-12. The evals rest on one sample and do not separate the jar's findings from the model's
**Where:** section 6 "Testing", item 3; slice 1a's "done when".

**Problems.**
- **One document, written by the same hands as the prompt.** The griller's wording will be tuned until it finds the 16 seeded issues. That shows it fits the sample, not that it grills well.
- **C1 to C5 are found by code.** `check contract` is unit-tested against them and hands them to the griller in `findings.json`. Counting them in the grilling score measures the jar.
- **"False alarm" is undefined.** A question that matches no seeded issue may be a good question nobody seeded. The answer key lists only three "not issues".
- **The baseline is undefined.** "Without the skill" cannot mean the bare model, which cannot read the `.docx`. It has to be the same model and chunks with a one-line prompt.
- **Follow-up quality is not measured.** Batch mode measures the first round only (R-17).

**Suggestion.**
- Write a second sample that the prompt author does not see, or use a real document from R-9.
- Report the jar's findings and the model's findings as two scores.
- Have a person label the unmatched questions on the first baseline run, and reuse the labels.
- Define the baseline in one sentence.

## Minor

### R-13. "Six layers" overstates three of them
**Where:** DD-15. The stated threat model ("helpful but fallible, not hostile") is reasonable. The list should match it.
- **Layer 2:** Windows Credential Manager is readable by any process running as the developer, which includes the agent's shell. It keeps the PAT out of easy reach and is not a boundary. The developer's git sign-in is in the same position, and it is what the jar pushes with.
- **Layer 3** is text matching, as section 4.4 already says.
- **Layer 5** does not cover phase PRs (R-10).
- As far as I know, an ADO PAT that can create a PR can also complete one, because there is no separate scope. To confirm under Q-031.

In practice "never merge" rests on two things: the jar has no merge command, and the branch policy on `main` requires a reviewer other than the PR's author. Say that, and have `doctor` warn when the target branch has no such policy, once the adapter is real.

### R-14. The AI trailer states a model nobody verified, and a squash merge drops it
**Where:** section 4.5.
- In the CLI the trailer names the model in the agent file, though "the jar cannot see which model answered". After the `/model` fallback or an escalation it can be wrong, and it is part of the audit record (D-042). Label it "configured model", or leave the model out when it cannot be verified.
- One line packed with semicolons is hard for `git interpret-trailers` to read. Separate trailers are standard: `AI-Assisted`, `AI-Model`, `AI-Agent`, `AI-Task`.
- A squash merge replaces the task commits with one commit, so their trailers do not reach `main`. DD-10 expects squash merges. Have `pr open` put the marker in the PR description too. Whether ADO carries the description into the squash commit message is to check.

### R-15. The CLI's permission posture is not designed
**Where:** DD-5; spike item 8. DD-17 defines an allow-list for the UI. The CLI has no equivalent, so a build phase is either a long run of prompts or "allow all". If approving becomes a reflex, the approval of `state advance` stops meaning anything. Have setup write allow rules for the same list the UI uses (the `aisdlc` commands that are not human-only, the Maven wrapper, git reads), so the few prompts left are the ones that matter.

### R-16. The engine JAR cannot simply be "added to the classpath at start"
**Where:** DD-16, `mirror` option. `java -jar` on a Spring Boot executable jar ignores outside JARs. The SDK finds the engine through `NativeRuntimeLoader.class.getClassLoader().getResource(...)` (`NativeRuntimeLoader.java:157, 212, 231`), so the engine JAR has to be on the same class loader as the SDK. That needs Spring Boot's `PropertiesLauncher` with `loader.path`, or a start script. It is workable, and it belongs in the spike in the shipping layout (R-5, check 15). A plain test app would pass and prove nothing.

### R-17. Grilling loses the follow-up, and the main session marks questions answered
**Where:** DD-3; stage 4. The main session, on Sonnet, relays questions and records answers. The griller sees an answer only in the next round. Two effects:
- A vague answer ("depends, ask the BA") is recorded as answered and passes the exit check.
- The value of grilling is in the follow-up question, and each one now costs a full Opus round.

Suggestion: record the developer's words as given; let the griller's next round set the status (resolved, needs follow-up, redirected to the BA); let the main session ask one clarifying follow-up itself when the answer is plainly not an answer.

### R-18. Questions have no stakes or blocking field
**Where:** stage 4 outputs; `grill` in section 4.1. The skill repeats "until the griller reports nothing blocking", but the fields listed for `questions.json` have no blocking flag. DD-11 lets every unanswered question go ahead as an assumption. A stakes field (the catalogue already cites aiworkspace for the idea) would let the PR list the risky assumptions first, such as public field names or the meaning of money fields.

### R-19. What a retry starts from, and destructive git commands
**Where:** DD-4; `guard-shell`. "Every retry changes something", but the design does not say what tree the retry inherits. A stronger model starting from a mangled tree often does worse than one starting clean. The guard also allows `git reset --hard`, `git clean` and `git checkout -- .`, which destroy uncommitted work. Suggestion: `aisdlc task reset` saves the failed attempt under a ref such as `refs/aisdlc/attempts/...` and restores the last task commit, and the guard denies the destructive forms.

### R-20. The team kit is unversioned and can run code
**Where:** section 6 "Upgrades". The platform has versions and `compatibility.yaml`. The team kit is whatever is at the head of its repo when `update` pulls. It can contain hooks, so a push to that repo runs code on every team member's VDI. Suggestion: the kit repo needs a branch policy and `lint-kit` in its PR build, and `report.md` records the kit's commit and the platform version for each feature.

### R-21. The guard table and the agent table disagree
**Where:** sections 4.2 and 4.4. The agent table limits the griller and planner to "the feature folder, by guard". The `guard-files` row has no such rule. A per-agent rule also needs the hook to know which agent is calling (R-5, check 12). If it cannot, make the rule depend on the stage, which `guard.json` already knows.

### R-22. The record exists only at the finish
**Where:** DD-9; stage 11. `report.md` is written once, at the end. A feature that stalls or is dropped leaves no record, and those are the ones the pilot most needs to learn from. Suggestion: `aisdlc commit` refreshes `report.md` at each PR point (stages 7 and 10). The tree stays clean because it happens only inside a commit.

### R-23. The UI token can be read from the page
**Where:** DD-17. "The pages carry" the token, so an agent's shell could fetch a page from `127.0.0.1` and read it. Suggestion: put a one-time token in the URL the launcher opens, exchange it for an HttpOnly cookie, and refuse page requests without the cookie. Also choose the port deliberately, because loopback is shared between users if the VDI is ever a multi-session host.

### R-24. Two front ends on one working tree
**Where:** DD-9. The lock protects the state file. The real hazard is two agent runs editing one checkout, one from the CLI and one from the UI. Suggestion: one run lock per checkout, taken when a stage run starts and shown by `status`.

### R-25. Which Java runs what
**Where:** section 4.5. The jar targets Java 17; the services build on Java 25. `precheck` runs the Maven wrapper, which needs a Java 25 `JAVA_HOME`. `doctor` should check for both.

### R-26. Review findings "must be proven by a test or by `precheck`"
**Where:** `review` in section 4.1. This is a good rule for defects. It also silences findings no test can prove, such as "the code ignores clarification C-12" or "this task weakened an existing test". Suggestion: blocking findings need proof, where a file-and-line reference against a named requirement counts as proof for coverage findings. Tell the reviewer to look at removed tests and assertions in the diff.

### R-27. Text fixes
- **Section 6, last bullet under "Copilot engine":** "The alternative is to resolve the runtime JAR from the Maven mirror at first start instead of bundling it" is left over from before option B. The mirror is now the default. Delete it or reword it.
- **Section 4.5:** add `task start` (R-6) and the plan commands (R-3) to the command table.
- **DD-8 against DD-4:** exit checks warn and "nothing is locked", but `task done` refuses outright. Say this is deliberate, and say how a developer finishes a task by hand (run `precheck`, then `task done`).
- **Section 4.4, `state-context`:** say how the hook knows the current feature (from the branch name?) and what it injects on a branch that belongs to no feature.
- **Section 11:** add the decisions this review raises: R-1 (the pilot and ADO), R-2 (who runs the loop), the review-escalation change to D-011 (R-6), and the network question (R-4).

## What to keep
These are right. Protect them when v3 is written.
- **DD-1, DD-2 and DD-4:** the jar records facts itself. R-2 and R-6 extend the idea.
- **DD-7:** no agent waits for a human.
- **DD-11's rule and its bookkeeping:** assumptions are listed, tasks name what they rely on, late answers become follow-up tasks. R-7 questions only the `@Disabled` mechanism.
- **The version caveat**, with a fallback for every spike item.
- **DD-13:** no shadowing of names.
- **Section 12:** each finding traced to its fix. It made this review much faster.
