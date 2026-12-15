# aisdlc-probe

Finds out what works on a developer's own computer and network, and sets up aisdlc to match.

## What it does

- Runs the self-test behind `aisdlc doctor --probe`: 19 numbered checks that only the real machine can answer. For example: may PowerShell scripts run here, and does the Maven mirror answer?
- Picks settings from the answers and writes them to `platform.local.yaml` in the user's aisdlc folder. The other modules read that file right above the platform's own settings.
- Skips the checks that cost money until the user adds `--allow-model-calls`. It prints their cost first.
- Prints steps for the checks that need a person, and a `notes.md` to fill in.
- Saves the results as `results.json` and `results.md`, without host names, user names or company names.
- Installs the plugins again when the chosen AI model has changed.

## Where it sits

- **Uses:** `aisdlc-core`, `aisdlc-docs`, `aisdlc-install`, `aisdlc-guard`, `aisdlc-watch`, `aisdlc-ingest`, `aisdlc-deps`
- **Used by:** `aisdlc-cli`
- **Commands:** none
- **Main outside library:** picocli

## Start reading here

| Class | What it is |
|---|---|
| `Probe` | The interface of one check: number, title, mode, settings it may pick, `run` |
| `Checks` | The list of all checks, in the order they run |
| `ProbeRunner` | Runs the list, checks and writes the settings, saves the results |
| `ProbeContext` | Everything a check may use: programs, settings, its own folder |
| `Outcome` | What a check found: status, one line of evidence, the settings it picks |
| `IngestProbe` | A small example of a check |
| `Redactor` | Takes names, hosts and addresses out of all output |
| `DoctorProbe` | Where `aisdlc doctor --probe` enters this module |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-probe -am "-Dtest=aisdlc/probe/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- The `doctor` command is in `aisdlc-install`, which cannot depend on this module. It finds `DoctorProbe` through the file `META-INF/services/aisdlc.install.ProbeHandler`. If you move or rename the class, change that file too.
- The checks compare the machine with `platform/compatibility.yaml`. Change it when you move to another Copilot CLI, SDK, Spring Boot or validator version. `Compat` has fallback values for a missing file.
- Several checks read text that the Copilot CLI, Maven or PowerShell prints. After an upgrade, run the probe once on a real machine and read `results.md`.
- Check 9 starts the web UI's jar without a server. The other half of it is `UiProbe` in `aisdlc-ui`. Change both together.
- Check 17 builds the small project in `platform/probes/validator-probe`.

## Extend it

### Add a self-test check

1. In the package `aisdlc.probe.checks`, write a class that extends `BaseProbe`. Copy `IngestProbe`. Pass the next free number, a title and a mode to `super`.
2. In `run`, return an `Outcome`: `pass`, `fail`, `skipped` or `info`. Start programs only through `ctx.runner()`. Write only in `ctx.scratch("<name>")`.
3. Write the evidence from fixed phrases and numbers. Never copy a program's raw output into it. It may hold a host name or a person's name.
4. Add the class to the list in `Checks.all`. The order matters: a check can use what an earlier one found, and check 18 comes after the checks that leave Copilot sessions behind.
5. If the check asks an AI model, use the mode `MODEL_CALLS` and override `modelRuns` with the number of requests. If it takes long, override `waitNote`.
6. Add the number to `MODES` in `RegistryTest`. Change the count and the list in `allNineteenChecksRunInOrderWithTheirModes` in `FullRunTest`.
7. Write its own test. Copy `IngestProbeTest`. `Fx` is a whole machine in a temp folder, and `FakeRunner` plays the programs.
8. Add a row to the table of checks in `docs/usage-guide.md`.

### Let a check choose a setting

1. Name the key in the constructor, after the mode. `ProtocolProbe` does this with `ui.sdk`.
2. Return the value with the finding: `Outcome.pass(evidence, Outcome.setting(key, value))`. A `fail` can also carry a setting, when it settles on the fallback.
3. Allow the key in `Config` (`aisdlc-core`): add it to `PROBE_KEYS`, unless it starts with one of `PROBE_PREFIXES`. Add it to the comment at the top of `platform/platform.yaml` too.
4. Add the key to the expected keys in `RegistryTest` and to the list in `SettingsFileTest`.
5. When the check cannot tell, return no setting. A wrong guess would change how every step runs on that machine.

### Add a check that a person does by hand

1. Add a factory method to `ManualProbe`, as `adoHandSteps` does, with the steps in plain words.
2. Add it to `Checks.all`, `RegistryTest` and `FullRunTest` as above.
3. In `SmallPartsTest` of the package `checks`, add it to the lists in `theManualProbesPrintStepsAndDoNothingElse` and `theStepsHoldNoUrlsAndNoHostNames`. The first asks for at least four steps. The second refuses web addresses and host names.

## Do not break

- A check writes only inside its run folder. The one file outside it, `platform.local.yaml`, is written by `ProbeRunner`.
- Only a key that the check declared and that `Config` allows is written. `ProbeRunner` withholds the rest and says why.
- No check that costs money runs without `--allow-model-calls`.
- The results never hold a host, user or company name. People send these files to others. `Redactor` is the second line of defence, not the first.
- A check that breaks counts as failed, and the next one still runs. A check that was skipped is named in the summary, so nobody takes it for a pass.
- A run that settles less does not undo an earlier one. `SettingsFile` merges, and leaves a file it cannot read alone.
