# Review of the work of 2026-12-24, before it was committed

Reviewed: the working tree compared with the last commit of 2026-12-16. Three pieces of work: help with merges (DD-33, D-085), the two layouts of an API (D-086), and the application driving its API library (DD-34, D-087).

Left out, as not today's work: `.vscode/settings.json`, `design-change-technical-inputs.md`, `design-review*.md`, `handover-slice2-build.md`.

**The verdict.** The conflict help and the library flow are not ready for developers yet. Two faults in the conflict path damage or lose work, a paused conflict cannot be continued from either front end in the most common case, and the library inference can act on applications that never asked for it.

**How it was checked.**
- Every changed and new file was read.
- 33 targeted tests were run offline, all green: `ConflictPathTest`, `LibraryWorkTest`, `LibraryLayoutBriefTest`, `NoNewInputTest`, `RestackPauseTest`, `AdoLinksTest`, `ProjectLayoutTest`.
- Three faults were reproduced with plain git in a scratch folder on D:, which was removed afterwards. They are marked "reproduced".
- Everything else is from reading the code.
- Nothing in the repo was changed. No model calls, no Copilot runs, no full suite, no PowerShell guard suite.
- This was done on the laptop. Nothing here says anything about the company VDI.

Severity is one of blocker, major, minor, nit. Confidence is how sure the finding is.

## 1. Top five changes for adoption

1. **Give a paused conflict a way to continue.** The terminal has no skill for it, and the web UI shows no Run button once a feature is complete, which is when most merges below land.
2. **Fix the faults that damage work in the conflict path.** A resolver that touches any other file sends the jar into a loop of duplicate commits; a binary conflict is silently settled in favour of the base; a merge fix can run without guards.
3. **Make the library inference confirmable, with an off switch.** Today any internal dependency that holds a controller makes aisdlc add a note, change every brief, clone a repo and start a feature there.
4. **Make `sync` safe before the plan pull request merges, and in quick mode.** Today it moves phase 1 onto main without the plan's commits, or refuses with a false message.
5. **Let the audit trail say what was asked, what was answered and what the agent changed.** Today it says "Answered CQ-1 about the conflict", and the texts are deleted when the conflict ends.

## 2. Findings

### Lens 1: does it work?

#### W1. A change to any file outside the conflict makes the jar loop

Blocker. High confidence, reproduced.

- **Where:** [ConflictPath.java:310-336](framework/aisdlc-engine/src/main/java/aisdlc/engine/ConflictPath.java#L310-L336), and the staging at lines 159-171 and 275-291.
- **What is wrong:** the jar stages only the files that were in conflict. Git refuses `rebase --continue` while any other tracked file has unstaged changes ("You must edit all merge conflicts and then mark them as resolved using git add"). The jar reads that refusal as "the commit came out empty", commits by hand with `git commit --allow-empty -C REBASE_HEAD`, and tries again. The bound is 200 passes.
- **Case:** the resolver fixes a caller in another file, which its brief allows ("If the settled code cannot compile without a change to another file, change it"). Result: one real commit, 199 empty copies of it, then the internal error "made no progress after 200 steps". A developer who settles by hand with another edit open gets the same.
- **Also:** a new file the resolver creates is never committed. The check runs on the tree with it, and the push goes without it. Then the pass for the phases above refuses a dirty tree, after the conflict was already cleared and pushed.
- **What was reproduced:** in a scratch repo, a paused rebase with the conflicted file staged and one other tracked file changed. `git rebase --continue` failed twice in a row, and the jar's fallback commit made a second commit with the same message each time.

#### W2. A conflict without markers counts as settled

Blocker. High confidence, reproduced.

- **Where:** [ConflictPath.java:259-269](framework/aisdlc-engine/src/main/java/aisdlc/engine/ConflictPath.java#L259-L269) and the staging at lines 159-171.
- **What is wrong:** for a binary file git writes no markers, reports it as `UU`, and leaves the new base's version in the tree. The jar's rule is "no markers means settled", so it stages the file at the first `step`, before any agent or person looks.
- **Case:** both sides changed an image, a keystore or a spreadsheet fixture. The feature's version is dropped, and the only trace is the trail line "Took the settled files and went on with the move".
- **Related, from reading:**
  - A file that is already staged is not checked for markers at all. The guard lets an agent run `git add` and `git checkout --theirs -- <file>`, and a developer may `git add` by habit.
  - Only `<<<<<<<` and `>>>>>>>` lines are looked for. A leftover `=======` or `|||||||` line passes. In Java the build catches it; in YAML, SQL or Markdown it may not.
  - A file that really holds a line of seven `<` (a fixture, a document about merges) can never count as settled.

#### W3. `sync` before the plan pull request merges takes phase 1 off its plan

Major. Medium-high confidence, from reading; no test covers `sync`.

- **Where:** [Restack.java:204-233](framework/aisdlc-vcs/src/main/java/aisdlc/vcs/Restack.java#L204-L233).
- **What is wrong:** "lowest open phase" looks at phases only. The plan branch is not a phase. Phase 1 sits on the plan branch, so it is rebased from the plan's tip onto main without the plan branch's commits, force-pushed, and its pull request is prepared for main.
- **Case:** scenario 5 exactly: nothing has merged, and the developer runs `aisdlc sync`. The feature folder is then missing on phase 1, and commits that tick `plan.md` stop with the question "Keep or delete plan.md?" and the text "main deleted it", which is untrue.
- **Also:** with no phases yet (stages 0 to 7, and all of quick mode) the refusal says "every phase of '<feature>' is merged; there is nothing to restack onto main". That is untrue, and quick mode can never sync.

#### W4. A merge fix can run without the guards

Major. Medium-high confidence.

- **Where:** [ConflictPath.java:516-519](framework/aisdlc-engine/src/main/java/aisdlc/engine/ConflictPath.java#L516-L519) installs the guards only when the resolver runs. The checking path at lines 575-633 does not.
- **Case:** on a complete feature the developer settles the files by hand, as the pause message offers. The check is red, and the builder starts. The guards were removed when the feature completed, and nothing puts them back. The same happens when the only stops were keep-or-delete questions.

#### W5. A failed push followed by undo leaves the wrong base on record

Major. High confidence.

- **Where:** [Restack.java:379-399](framework/aisdlc-vcs/src/main/java/aisdlc/vcs/Restack.java#L379-L399) records the new base, and the prepared retarget, before the push. `undo` at [line 434](framework/aisdlc-vcs/src/main/java/aisdlc/vcs/Restack.java#L434) does not put them back.
- **Case:** the remote branch moved during a long pause. The push is refused, which is right. But "run `aisdlc step` again: it pushes again" repeats the same stale lease forever. After `conflict undo` the branch is on its old tip, while the state says it is on the new base. The next restack says "nothing to restack", or replays the wrong commits.

#### W6. The library inference has false positives and no off switch

Major. High confidence on the code; how often it happens depends on the team's libraries.

- **Where:** [ProjectLibraries.java:45-86](framework/aisdlc-engine/src/main/java/aisdlc/engine/ProjectLibraries.java#L45-L86).
- **What is wrong:** any direct internal dependency whose cached sources hold `@Controller` or `@RestController` counts as the API library, even when the application has its own controllers. An empty `project.libraries` means "infer", and `project.layout: application` does not stop it.
- **Case:** a normal application uses a shared web library with an error controller. Every brief now says its APIs belong in that library, a note the developer did not write is added, the griller puts `Repo:` on requirements, and the library is cloned and a feature started in it.

#### W7. A name clash in the library is a dead end

Major. High confidence.

- **Where:** [LibraryWork.java:185-193](framework/aisdlc-engine/src/main/java/aisdlc/engine/LibraryWork.java#L185-L193).
- **What is wrong:** when the library already has a feature of the same name that is not linked to this one, the message says to start the library feature under another name. The next step still looks only for the same name and gives the same answer.
- **Case:** the developer started the library feature by hand earlier, without `--linked-to`, or cloned the application again into another folder. The application can never reach its planner.

#### W8. An existing library clone is used as it stands

Major. High confidence.

- **Where:** [LibraryWork.java:203-213](framework/aisdlc-engine/src/main/java/aisdlc/engine/LibraryWork.java#L203-L213).
- **What is wrong:**
  - No fetch, so the feature starts from a stale main.
  - The clone is switched to the base branch without a word.
  - If the base branch is not local, the feature starts from whatever branch is checked out.
- **Case:** endpoint 2 in the same repos. The clone is on endpoint 1's branch. It is switched, and endpoint 2 starts without endpoint 1's merged work.

#### Smaller faults

| # | What is wrong | Where | Severity, confidence |
|---|---|---|---|
| W9 | Abandoning the resolver keeps its half-done edits, and the next step may stage them as settled. The message says "starts fresh" | [StepEngine.java:381-421](framework/aisdlc-engine/src/main/java/aisdlc/engine/StepEngine.java#L381-L421) | Minor, high |
| W10 | A hand fix that is still red runs the full check, then shows the old "4 attempts failed" stop, with no word that it was checked | [ConflictPath.java:582-597](framework/aisdlc-engine/src/main/java/aisdlc/engine/ConflictPath.java#L582-L597) | Minor, high |
| W11 | The merge-fix brief tells the builder to use `aisdlc questions add`, the late-answer path the design keeps conflicts out of. A `conflict ask` in that state is recorded and never asked | [merge-fix.md](framework/platform/templates/briefs/merge-fix.md) | Minor, medium |
| W12 | Only `restack`, `sync` and `step` know about the pause. `state advance`, `commit`, `pr open`, `fix`, `precheck` and `start` run on the half-rebased tree; git's own refusals are the only protection | [Restack.java:142-147](framework/aisdlc-vcs/src/main/java/aisdlc/vcs/Restack.java#L142-L147) is the only check | Minor, medium |
| W13 | A quick change in the application starts a full-mode feature in the library | [LibraryWork.java:213](framework/aisdlc-engine/src/main/java/aisdlc/engine/LibraryWork.java#L213) | Minor, high |
| W14 | Every brief walks the whole source tree twice and the cached sources of each internal dependency, with no cache | [Briefs.java:288](framework/aisdlc-engine/src/main/java/aisdlc/engine/Briefs.java#L288) | Minor, high on the code |
| W15 | `auto` reads a test configuration class as "API library" when the main class uses a company annotation or Kotlin | [ProjectLayout.java:52-57](framework/aisdlc-core/src/main/java/aisdlc/core/ProjectLayout.java#L52-L57) | Minor, medium |
| W16 | A settled commit that comes out empty is dropped by git on this laptop, not kept as the code intends, so its task trailer disappears | [ConflictPath.java:327-335](framework/aisdlc-engine/src/main/java/aisdlc/engine/ConflictPath.java#L327-L335) | Minor, reproduced here only |
| W17 | A clone cut off at git's five-minute limit leaves a partial folder, which the next step treats as an existing clone | [LibraryWork.java:171](framework/aisdlc-engine/src/main/java/aisdlc/engine/LibraryWork.java#L171) | Minor, medium |
| W18 | A resolver that asks one question each run never reaches the idle limit, so its runs have no bound | [ConflictPath.java:556-561](framework/aisdlc-engine/src/main/java/aisdlc/engine/ConflictPath.java#L556-L561) | Minor, high |
| W19 | The record's headings are moved down inside code blocks too, so a `# comment` in a YAML sample becomes `### comment` | `Links.demoted` in [Links.java](framework/aisdlc-engine/src/main/java/aisdlc/engine/Links.java) | Nit, high |
| W20 | The tests are thin for this much new behaviour: 12 tests for the three features. None for `sync`, the delete question, a jar-owned file, the idle stop, a second stop, a failed push or a hand-finished rebase | the four new test classes | Major as a risk |

### Lens 2: can it be extended?

#### How local is each likely next change?

| Next change | Classes it touches | How local |
|---|---|---|
| Another git host, such as GitHub | `AdoLinks`, `CloneCommand`, `LibraryWork.start`, `PrService`, the messages that say "Azure DevOps" | Not local: there is no host interface, and the clone steps exist twice |
| A second library, or several applications using one library | `ProjectLibraries` and `LibraryWork` already take a list | Local, but two applications with the same feature name hit W7, and all share one snapshot version |
| Multi-module, Gradle, or another layout | `ProjectLayout`, `Briefs.LIBRARY_TEXT`, `ContractSetup`, the controller pattern in `ProjectLibraries` | Medium: the library paragraph is Java text, not a template a team can change |
| Another model or agent for the resolver | `agents.conflict` and the agent file | Local. A role of its own needs both guard forms and the vectors |
| Team rules for conflicts as knowledge (microskills) | `Briefs`, the knowledge matching, `ConflictPath.resolver`, the brief | Not local: the conflict brief is outside the stages that receive knowledge |
| A precheck after a clean rebase too | `Restack.rebase` (pushes at once), `ConflictPath.checking`, command output, UI | Medium: the `checking` state can be reused |
| Library steps inside the application's page | UI only, but the link to the library is a history event, not a state field | Medium |

#### Copied logic

- Repo-name matching is in `LibraryWork.names`, twice in `Links`, and in `AdoLinks.validRepoName`, each trimming `.git` itself.
- The clone steps are in `CloneCommand` and `LibraryWork.start`.
- The restack set-up is in `VcsCommand.restackFor` and `ConflictPath.restack`.
- The pause sentence is in `Restack.Paused.text` and `PrPage.RestackReport`.
- The status wording is in `ConflictCommand.Status` and `PrPage.Paused`.
- The precheck wrapper is in `ConflictPath.precheck` and `AttemptLoop.precheck`.
- The application-class search is now in one place (`ProjectLayout`), which is good. The skipped-folders list is still copied in `ContractSetup`.

#### The new settings

| Setting | Right level? | Default |
|---|---|---|
| `conflicts.help` | Any level is fine | `on` is reasonable, but see X10 |
| `conflicts.idleRuns` | Any level is fine | 2 is reasonable |
| `project.layout` | Should be repo-only. A platform or team file can set it for every repo today | `auto` is right |
| `project.libraries` | Should be repo-only, and needs a value that means "none" (W6) | Empty meaning "infer" is the risky part |
| `agents.conflict` | Same as the other `agents.*` | Fine |

None of them needs to be platform-only.

#### Stable keys and formats

- The step owner key `"ConflictPath"` is noted in a code comment only.
- The event names are split between `Restack` (three public constants), `ConflictPath` (nine private constants) and two bare strings (`conflict.question`, `conflict.fix-started`). The UI matches them as text, and no test checks that every event has a trail line.
- The state's `conflict` object is documented in `FeatureState`. A state file that holds it is still readable by code that does not know it, because unknown fields are ignored.
- The ask type `conflict` covers two things, a question and keep-or-delete. `drive.md` describes only the first.
- `resolve-conflict` was removed by D-084 and is back with a new meaning. Say so where it is listed.

#### README entries needed

- **Engine:** the interceptor order with 2b; the rule that only `ConflictPath` may skip the two checks before an agent, or keep the tree on abandon; conflict questions never in `questions.json`; the event names; the checklists for the new command and the new human action.
- **Vcs:** pause, finish, undo, the saved refs, the lease, and that only the repo part of a clone address may change. Line 80 of [its README](framework/aisdlc-vcs/README.md) ("After a conflict, `Restack` undoes that rebase") is now untrue.
- **Core:** `ProjectLayout`, `FeatureState.conflict`, the new settings.
- **Guard:** `conflict ask` for the builder role; `conflict undo` human-only; both forms and the vectors.
- **Contract:** the test-folder application class.
- **UI:** the paused card, the sync button, the trail events.
- **CLI:** the three commands.

### Lens 3: what does a developer go through?

#### X1. A paused conflict cannot be continued in the common case

Blocker. High confidence. Scenarios 1 and 5.

- **Terminal:** every message says "Run `aisdlc step`", but no skill covers a paused conflict, and `/aisdlc:next` stops at "the feature is complete". A developer who types `aisdlc step` by hand opens a step whose token no chat holds, and must then abandon it.
- **UI:** the card says "Run the workflow on the stage page", but a complete feature has no Run button ([TimelineModel.java:356](framework/aisdlc-ui/src/main/java/aisdlc/ui/web/timeline/TimelineModel.java#L356)). Only "Give up the paused restack" works. The same holds wherever the stage's last answer was "done" and only Next is offered.
- **Why it is the common case:** lower pull requests are often merged after the developer has finished all phases.

#### X2. The developer cannot see or later explain what happened

Major. High confidence. Scenario 2 and all others.

- The history holds the question's ID and the choice code, not the question, the options or the answer ([ConflictPath.java:484](framework/aisdlc-engine/src/main/java/aisdlc/engine/ConflictPath.java#L484)). The conflict object and the saved tip are deleted at the end.
- The resolver's edits are folded into the task's commit, under the task's agent and model, and pushed with no look at the difference.
- `library.noted` and `library.started` appear in the trail as `Recorded "library.started"`.

#### X3. Giving up is refused while a question is open

Major. High confidence. Scenario 4.

- The pause says "To give up: `aisdlc conflict undo`". With the resolver's question open, the answer is "a step is open… report it with `aisdlc step --after`, or end it with `aisdlc step --abandon`, then undo", in both front ends, in CLI words.
- After a failed merge fix it says "conflict undo needs a clean working tree; commit or stash first".
- The kept commits are named as a ref, with no command to get them back.

#### X4. The library flow surprises

Major. Medium-high confidence. Scenarios 7, 8 and 9.

- A repo appears next to the application, and an existing clone changes branch, with no question first.
- In the terminal the news is attached to the planner's agent answer, which the drive loop does not tell the chat to show.
- "cd <clone>, then /aisdlc:next" is not enough. A Copilot session belongs to its folder, so it needs a new session there.
- Nothing warns that one endpoint now means two full workflows, with grilling and approvals in both.

#### Smaller points

| # | What the developer meets | Scenario | Severity |
|---|---|---|---|
| X5 | The words change between screens. The same thing is a restack, a rebase, a move, a sync and "bring in". A paused sync is titled "A restack is paused", and a refused "Bring in" says "restack does not run". New terms arrive unexplained: `CQ-1`, `P2-merge-1`, "onto", "lease" | all | Minor |
| X6 | Keep or delete gives nothing to decide with. "Keep the file as it is in the tree" shows no content or difference | 2 | Minor |
| X7 | The full build starts without a word. After the last stop the same step runs the precheck silently in the terminal. When attempts run out, the reason says "split it or finish it by hand", which are task words | 3 | Minor |
| X8 | A new library repo must set `project.layout: library` by hand, and nothing asks. A warning at `start`, when no application class is found, would cover it. A repo with only the CI skeleton reads the same as an empty one | 6 | Minor |
| X9 | The fix skill still describes the old restack. Step 4 of [fix/SKILL.md](framework/platform/plugin/skills/fix/SKILL.md) says to restack and then `git switch` back, which is wrong after a pause | 1 | Minor |
| X10 | For a developer who wanted none of this: a conflict now leaves the repo in the middle of a rebase by default. The message does not mention `conflicts.help: off`, nor that a hand-finished rebase still needs `aisdlc step` for the check and the push | 9 | Minor |

#### What the guides must add

- A walk through one conflict in each front end, with what to type or press at each answer.
- When `sync` is safe, and when it is not.
- What the library flow clones and switches, and where.
- How to turn each of these off.
- How to recover the commits kept after an undo.

## 3. Design concerns

- **D-002 holds:** nothing merges. But agent-settled code is force-pushed to a branch under review with no human look, and no record of which agent settled it.
- **D-015 and D-036:** the clone address cannot leave the project. Still, `aisdlc step` now clones over the network because of a `Repo:` value an agent wrote, which is new. `sync` and `restack` force-push, yet only `drive.md` forbids the chat from running them; the guard's human-only list does not.
- **DD-30:** the application's step now writes in the library repo (clone, branch, state, contract, inputs, guards). The `Links` class still says "the other repo is only ever read". The design should state the exception and its limits.
- **The local snapshot:** the application's pull requests cannot build in the pipeline until the library is released, and two features of one library overwrite the same snapshot version.
- **The whole record is copied once.** Later answers in the application do not reach the library, so two specs can drift.
- **Two workflows for one endpoint.** The library grills and approves again from a record the developer already agreed. Starting the library feature at its plan would halve the ceremony.
- **Only Azure DevOps cloud addresses are recognised.** A server on the company's own host would be told "not an Azure DevOps address". The VDI checklist should ask.

## 4. Checked, and holds

- During a step, no agent role may run `sync`, `restack`, `clone` or `conflict undo`, in the Java rules and the vectors. The PowerShell form was read, not run.
- The clone address changes only the repo name, and the name is validated.
- Git never opens an editor or a prompt (`GIT_EDITOR=true`, `GIT_TERMINAL_PROMPT=0`).
- An abandoned or expired resolver step does not restore files in the middle of a rebase, so the stopped commit's changes are not lost.
- A moved remote is refused at the push, never overwritten: the lease is the commit recorded at the pause.
- While a conflict is paused, the locked-document and input checks never run on the older tree.
- A rebase finished or aborted by hand is recognised.
- Marker lines with Windows line ends are found, and a `=======` line in Markdown is not mistaken for one.
- A cloned library is listed in `repos.json` and is not started twice.
- An application without libraries gets the same briefs as before, in the cases `NoNewInputTest` covers.

## 5. Known gaps, listed once

- The guides, the module READMEs, the generated Java guide, the VDI checklist and the build journal are not updated.
- The full Maven suite and the PowerShell guard suite have not been run. `GuardVectorsTest.thePowerShellFormWasTestedAfterItsLastChange` fails until the PowerShell suite runs.
- Nothing is committed.
- The library's steps run on its own page in the UI, not inside the application's page.

Two matter most for adoption:
1. The PowerShell guard suite, because `guard.ps1` changed and the build fails until it runs.
2. The user guide with the VDI checklist, because none of the new behaviour explains itself yet.
