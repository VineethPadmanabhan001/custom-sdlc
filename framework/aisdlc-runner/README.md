# aisdlc-runner

It runs the AI agents for the web UI: it asks what the next step of a feature is, lets an agent do it, asks the developer when a person must decide, and keeps a record of the cost and of every approval.

## What it does

- Asks the step engine (`aisdlc-engine`) for the next step and carries out the answer: run an agent, ask the developer something, or stop because a person must act or the work is done.
- For an agent step, opens a Copilot session with the right agent, model and folders, sends the prompt, waits for the end of the turn, and reports back. The prompt points to the brief, the file that tells the agent its task.
- Decides each permission request of an agent. The order is fixed: the guards (the rules that stop an agent from doing what only a person may do), then the rule for file reads, then a choice the developer made for this run, then the developer.
- Keeps the live view of a run: what the agent does, the output of its commands, and the lines of a Maven build.
- Writes two records for each feature: the usage of each agent session (`.aisdlc/local/usage/<feature>.jsonl`) and every permission request with its decision (`.aisdlc/local/approvals/<feature>.jsonl`).
- Continues after a restart of the UI: it takes the open step back and resumes the agent's session.
- Has no screens. The UI and the evals (test runs that measure how well the agents work) both drive it, and differ only in who answers.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-engine`, `aisdlc-watch`, `aisdlc-copilot`, `aisdlc-guard`, `aisdlc-build`, `aisdlc-questions`
- **Used by:** `aisdlc-evals`, `aisdlc-ui`
- **Commands:** none
- **Main outside library:** Jackson

## Start reading here

| Class | What it is |
|---|---|
| `StageRunner` | The heart: one for each repo, with one thread that does all the work of that repo. |
| `RunView` | What a run shows: its status, the step, the agent, and one line of reason. |
| `SessionSpecs` | Builds the options of an agent's session from the step engine's answer and the settings. |
| `PermissionPolicy` | Decides a permission request, in the fixed order above. |
| `ReadRule` | Which file reads need no approval. |
| `GuardToolGate` | Puts the guards in front of every tool call of an agent. |
| `UsageRecorder` | Adds up tokens and cost of a session and writes the usage line. |
| `RunActivity` | The live items of a run, with sequence numbers, so that a page can connect again and miss nothing. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-runner -am "-Dtest=aisdlc/runner/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The two record files are read by other code and hold old lines for as long as a feature lives. Only add fields, and let a missing field mean "not known". Readers: the usage page (`UsagePage`), the audit trail (`Trail`, `Trails`) and the stage record (`StageRecord`), all in `aisdlc-ui`.
- `Trail` reads the names of `PendingPermission.State` as plain text. A name that it does not know is shown as "nobody could answer", so a rename breaks the records that are there.
- A new test starts with `RunnerHarness`: a real temp repo, the fake Copilot engine, scripted agents (`StoryAgents`) and test answers for the developer. No model is called. These classes are in the test-jar, and the tests of the UI and the evals use them too.
- `LeaseRunTest` and `ResumeTest` cover the hard cases: a step has a lease (a time limit on holding it), which the runner renews while the agent works, and the UI can stop in the middle of a step. Read them before you change `StageRunner`.

## Extend it

### Change which file reads need the developer's approval

1. Try the settings first. `approvals.repoReads: allow` lets an agent read inside the repo without asking; `ask` makes every read ask. `approvals.askFirst` lists the files that always ask, such as keys and `.env`. The company's values are in `platform/platform.yaml`.
2. A team (`team.yaml`) or a repo (`.aisdlc/config.yaml`) can only make this stricter: set `ask`, or add patterns. `Config.onlyStricter` in `aisdlc-core` sees to that. Test: `approvalsCanOnlyBeMadeStricterBelowThePlatform` in `ConfigTest`.
3. A pattern without `/` is compared with the file name, one with `/` with the path from the repo's root. Case does not matter. For a new pattern in `platform.yaml`, add a file to `thePlatformsOwnSettingsAllowReadsAndNameTheUsualSecrets` in `ReadRuleTest`, which reads the real file.
4. For another rule, change `ReadRule.asksFirst`. Whatever cannot be resolved must ask. Add the case to `ReadRuleTest`.
5. Update "Reads in the UI" and the table of settings in `docs/usage-guide.md`, and the same settings in `presentation/aisdlc-admin-guide.html` at the root of the repo.

### Let another kind of request through without asking

1. Add the rule in `PermissionPolicy.ask`, after the guards and beside the read rule. Give it its own note, as `BY_RULE` is for reads. Make it a setting that asks by default when there is no platform (`defaults.yaml` in `aisdlc-core`).
2. Add a state to `PendingPermission.State`, so that the record says who allowed it. In `StageRunner.permissionSeen`, add it to the states that never waited for the developer. If you forget, the run can stop showing that it waits for an approval.
3. Give the state its words in `Trail.approvals` in `aisdlc-ui` (test: `TrailTest`), and write it to the eval's log in `EvalPermissionBroker.decidedBefore` in `aisdlc-evals` (test: `EvalPermissionBrokerTest`).
4. Copy `aReadInsideTheRepoIsAllowedByTheRuleAndRecordedAsThat` and `settingsThatCannotBeReadNeverLetAReadThrough` in `PermissionPolicyTest`.
5. Update the section on approvals in `docs/usage-guide.md`.

### Record something new about an agent run

1. Read the value in `UsageRecorder.Tally.event` and return it in `Tally.line`. The method skips every event but `assistant.usage`, so a value from another event needs its own branch before that.
2. Add the field at the end of `UsageLine`. Keep the shorter constructors for lines without it. In `toMap`, leave it out when it is null. In `of`, read a missing field as null.
3. Test it as `theCacheLifetimeIsKeptWhenAnEventReportsItAndAbsentOtherwise` in `UsageRecorderTest` does: a line with the value, a line without it, and both read back.
4. Show it in `UsagePage` in `aisdlc-ui`. If the evals need a total, add it in `SdkRun.writeUsage` in `aisdlc-evals`; each session's own line is written there already.
5. No text of a prompt or a message may go into this file. The format is described in `docs/slice-1c-spec.md`, section 11.

## Do not break

- **The step token never leaves `StageRunner`.** Who holds the token can report the step. Views, events, log lines and files never show it: `hold` registers it as a secret, and every text is masked. `StoryRunTest` and `ResumeTest` look for it in the output.
- **The guards come first, and every failure refuses.** No setting and no choice for the run can pass a guard. A broken broker, unreadable settings or an exception means "refused" or "ask".
- **Nothing is approved for a whole session.** "Allow for the rest of this run" is the runner's own memory. It covers one `aisdlc` command, one other command exactly as it was, one file, or the files of the repo. It never covers a second command on the same line. `PermissionPolicyTest` holds the cases.
- **Engine threads are never blocked.** Permission requests and events arrive on them. A request that waits for the developer is an open future.
- **One thread for each repo does the work.** Steps are asked for, run, reported and abandoned on it, one at a time. Only the renewal of a running step's lease happens beside it. Work that you add belongs in a task on that thread (`queueIfSettled`, `call`).
- **No adapter, no SDK, no Spring, no console output here.** `RunnerSourceScanTest` checks it. The runner stays usable without the UI.
