# aisdlc-build

Builds and tests the service that an agent has changed, and records a result that does not depend on what the agent says.

## What it does

- Runs the service's full Maven build. This check is called the precheck.
- Runs chosen tests on request, for agents and developers.
- Ties each result to a hash of the files, the tree hash. When nothing has changed, it returns the earlier result and does not run Maven again.
- Tells a fault in the code (`red`) from a fault of the machine or network (`infrastructure`), such as a Maven mirror that does not answer. An infrastructure result never counts against the agent.
- Turns a passing build red when a test was skipped, has disappeared or was switched off. It stays red until the developer accepts that.
- Refuses a `pom.xml` that adds a Maven repository, before Maven starts.
- Compares the calls the contract tests recorded with the API contract: what broke it, and what was never called.
- Allows one build at a time in a repo.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-contract`
- **Used by:** `aisdlc-cli`, `aisdlc-engine`, `aisdlc-runner`, `aisdlc-ui`
- **Commands:** `aisdlc precheck`, `aisdlc test`
- **Main outside library:** picocli

## Start reading here

| Class | What it is |
|---|---|
| `PrecheckService` | The precheck from start to end; its Javadoc lists the order |
| `TestService` | The same for a few chosen tests |
| `MavenBuild` | Starts the Maven wrapper, writes the log, stops a build that takes too long |
| `LogScan` | Reads the Maven log once and notes what it finds |
| `LogVerdict` | Decides from those notes: red or infrastructure, and the kind of failure |
| `ReportChecks` | Skipped, missing and switched-off tests that the developer must accept |
| `PomChecks` | What changed in the POMs and the Maven settings since the work started |
| `PrecheckResult` | The result file, field by field |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-build -am "-Dtest=aisdlc/build/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- `LogScan` depends on the exact words Maven and Surefire print. After a Maven upgrade, watch for failures of kind `unknown`. Add the real log line to `LogVerdictTest`, then fix the pattern.
- `aisdlc-engine` and `aisdlc-ui` read the result files in `.aisdlc/local/prechecks` and `.aisdlc/local/tests`. Add fields; do not rename or remove them.
- `aisdlc-watch` reads `.aisdlc/local/logs/current.json` as plain JSON. `CurrentBuild` writes it. Keep the keys the same.
- `ContractCalls` reads `target/aisdlc/contract-calls.jsonl`. Code generated from `platform/templates/contract-test/ContractCallRecorder.java.tpl` writes it inside the service. Change both together.
- `BuildIT` builds a tiny project with a real Maven, offline. The command above skips it. It runs with the Maven profile `it` (`mvn -Pit -o verify`).

## Extend it

### Change the build or test command

1. For one team or repo, set `precheck.command` or `test.command` in the team kit's `team.yaml` or in the repo's `.aisdlc/config.yaml`. For everyone, change `platform/platform.yaml` and `aisdlc-core/src/main/resources/aisdlc/core/defaults.yaml`. `ConfigTest` checks that those two agree.
2. The command must start with `{mvnw}`, the service's Maven wrapper. No argument may hold `&`, `|`, `<`, `>`, `^`, `%`, `"` or a line break. `MavenBuild.requireWrapperCommand` refuses anything else with exit code 2.
3. Keep `clean` in `precheck.command`, so classes of deleted tests do not stay behind. Keep the argument with `{selector}` in `test.command`; it is left out when no test is named.
4. For a slow build, raise `precheck.timeoutMinutes` or `test.timeoutMinutes`. For another JDK, set `build.javaHome`, in the platform file only.
5. There is nothing to clear. An earlier result is reused only for the same command.

### Add a reason for a failed check

1. Decide where the reason shows. In Maven's log: steps 2 and 3. Before Maven needs to run: step 4.
2. In `LogScan`, add a flag and a field for the first matching line, and set both in `accept`. Match only lines that Maven itself prints. A failing test can print the same words.
3. In `LogVerdict.classify`, add a branch with a new `kind`. The order matters: compile errors and failing tests come first. Return `RED` when the agent's change can be the cause, and `INFRASTRUCTURE` when only the machine or network can.
4. For a check without Maven, copy the `effective-contract` block in `PrecheckService.run`. It sets the exit code to -1, sets the result and the failure, writes the file and returns.
5. If the developer may accept the reason, add the kind to `ACCEPTABLE_KINDS` and its items to `evaluate`, both in `ReportChecks`. `PrecheckCheckRunner.convert` in `aisdlc-engine` must then know the kind too.
6. Add the kind to the lists in the Javadoc of `PrecheckResult.Failure` and `LogVerdict`. For a special hint to the reader, add a case in `ResultText`. The web UI shows the summary and excerpt of any kind.
7. Test it with real log lines in `LogVerdictTest`. For a check before Maven, copy `aHandEditedEffectiveContractIsRedAndMavenIsNotStarted` in `PrecheckServiceTest`. The full table of reasons stands in `docs/slice-1b-spec.md`, section 9.3.

### Support another build tool, such as Gradle

There is no plug-in point for this today. It is a project of its own, not a small change. These are the places that know Maven:

1. Here: `MavenBuild` (the wrapper and the `{mvnw}` rule), `LogScan` and `LogVerdict` (the log), `PomChecks` (the POM and `.mvn`), and `SurefireReports` (only the folders `surefire-reports` and `failsafe-reports`).
2. In `aisdlc-guard`: the patterns that protect `.mvn` and `mvnw`, in `GuardRules` and in `platform/guards/guard.ps1`.
3. In `aisdlc-watch`: `BuildLogFeed.interesting`, which picks the log lines to show.
4. In `aisdlc-engine`: `InstallStep`. In `aisdlc-install`: the check `service-jdk` of `Doctor`. In `aisdlc-contract`: `PomEditor`.
5. The modules `aisdlc-deps` and `aisdlc-docs` ask Maven for libraries.
6. Start with an interface in front of `MavenBuild`. Leave `PrecheckResult` as it is, so the engine and the UI need no change.

## Do not break

- Only the service's Maven wrapper is ever started. The command comes from settings that a repo can change, so a looser rule would let a repo start any program.
- A failing test is the code's fault, whatever else the log says. A test may print "Connection refused" itself.
- An infrastructure result is never reused and never counts as an attempt. The next call tries again.
- A result counts as an agent's attempt only when the engine asked for the check. A precheck run by hand does not count, unless the engine is waiting for exactly that one.
- `PrecheckService` and `TestService` never write the feature's state. The commands and the engine do.
- A selector that ran no test is red with kind `no-tests`. It proves nothing, so it is neither a pass nor the failing test that test-first work needs.
