# aisdlc-contract

Finds where the design and the agreed API contract disagree before any code is written, and makes the service's tests check the code against what was decided.

## What it does

- Pins the contract: copies an OpenAPI 3.0, OpenAPI 3.1 or Swagger 2.0 file into `docs/aisdlc/contract/` and records its hash, so that every feature of the service works from one fixed file.
- Compares the mapping table of the design with the contract's response, and writes each difference as a finding with an ID (`findings.json` and `findings.md`).
- Checks the contract patches that the griller (the agent that asks the questions) proposes for a deviation. A deviation is a difference that people decided to keep for now.
- Writes the effective contract: the pinned file with every accepted patch applied. The service's contract tests check against this file.
- Generates the contract-test setup into a Maven Spring Boot service: one dependency, a test base class, a recorder of the calls, and a properties file.
- When a newer contract is pinned, decides for each earlier patch whether it still applies, is already in the new contract, or is in conflict.

## Where it sits

- **Uses:** `aisdlc-ingest`, `aisdlc-questions`
- **Used by:** `aisdlc-build`, `aisdlc-cli`, `aisdlc-engine`, `aisdlc-evals`, `aisdlc-report`
- **Commands:** `aisdlc contract pin`, `aisdlc contract effective`, `aisdlc contract setup`, `aisdlc check contract` (extended in `aisdlc-engine`)
- **Main outside library:** picocli, for the commands. JSON Patch and the OpenAPI model are code of our own.

## Start reading here

| Class | What it is |
|---|---|
| `ContractPin` | Pins a contract file, and checks later that nobody changed it. |
| `ContractCheck` | Runs the comparison of design and contract for one feature. |
| `DesignFields` | Reads the design's mapping table into fields with a type, a format and enum values. |
| `ContractComparer` | The comparison rules: design fields against contract fields. |
| `FindingsFile` | Keeps the findings, and their IDs, from one run to the next. |
| `OpenApiModel` | A small model of an OpenAPI document, with references resolved. |
| `DeviationPatchService` | The rules a contract patch must pass, and the merge into `deviations.yaml`. |
| `EffectiveContract` | Writes the effective contract, and finds a hand edit of it. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-contract -am "-Dtest=aisdlc/contract/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- `ContractSetupItTest` compiles a generated service with a real Maven. It runs only with the profile `-Pit`, offline, and needs a JDK 25 (`AISDLC_JDK25`). Run it after any change to the templates or to `PomEditor`.
- The outside validator in the service's tests is `swagger-request-validator-core`. Its version is the setting `contract.validatorVersion`, in `platform/platform.yaml`, in `defaults.yaml` of `aisdlc-core`, and as the fallback in `ContractSetup`. Change all three, and the value that `ConfigTest` expects in `aisdlc-core`.
- The generated tests write one line for each call to `contract-calls.jsonl`. `ContractCalls` in `aisdlc-build` reads those lines, so change the writer and the reader together.
- The user runs the engine's `check contract`, which also opens stale findings again. Run the engine's tests after a change to `CheckContractCommand`. `StaleSyncTest` there counts the findings of the sample.
- The comparison covers one GET operation: the one the design names, else the first. Request bodies, other methods and error responses are not compared.
- `ContractSetup` needs the service's `@SpringBootApplication` class for the generated test. It looks under `src/main/java` first. An API library has its only application class under `src/test/java`, so the setup looks there next. The search itself is `ProjectLayout.applicationClasses` in `aisdlc-core`.

## Extend it

### Compare one more thing between the design's table and the contract

The finding kind `required` is a short example to follow.

1. Add a constant for the new kind to `Finding`.
2. If the design has a new column for it, read the column in `DesignFields.read` and add it to the record `DesignFields.Field`. The method `column` takes a place to fall back to when the header is missing. Pass -1 for an optional column: the cell is then empty.
3. If the contract side needs a fact that is not read yet (a maximum length, for example), add it to the record `OpenApiModel.Schema` and fill it in `build`. The record is made in four places there.
4. Add the rule to `ContractComparer.compareField` for a field on both sides, or to `compare` for anything else. Use the helper `of`. Write the message so that a person can act on it without opening either file. Two findings of one run with the same kind, design row and contract place are merged into one, so give each its own.
5. Copy a test in `ContractComparerTest`, such as `mandatoryAgainstRequiredBothWays`. `reportsEverySeededDeviationOfTheSample` in `ContractCheckTest` expects exactly 8 findings. If your rule finds more in the sample, check that they are right, then update it and `StaleSyncTest` in `aisdlc-engine`.
6. Add the words for the kind to `DifferencesPage.kind` in `aisdlc-ui`, and the kind to `docs/usage-guide.md` (stage 3) and `platform/plugin/skills/check-contract/SKILL.md`.

### Change how strict the contract tests are

1. Try the setting first. `contract.tests` in `platform/platform.yaml` is `"on"` (a violation fails the test), `"report"` (it is recorded and the test goes on) or `"off"`. Keep the quotes. It is for the platform only: a team or a repo cannot set it.
2. Run `aisdlc contract setup` again in each service that has the setup. It writes the new mode into `aisdlc-contract.properties`. Until then the precheck (the tool's full build) warns that the two differ. With `off` the command generates nothing; in a service that has the setup it only changes the mode. A service with an older base class, which does not know `off`, gets `report`.
3. To change what counts as a violation, edit `platform/templates/contract-test/ContractTestBase.java.tpl`. It builds the validator, and takes each message of level ERROR as a violation. A team or a repo can have its own copy of the template in its `templates/contract-test/` folder.
4. `contract setup` never overwrites a Java file that is there already. Services that have the old class keep it, until someone deletes the file and runs the command again.
5. `generatesThePomTheClassesAndTheProperties` in `ContractSetupTest` checks parts of the generated text. Update it, then run `ContractSetupItTest`: it proves that a right call passes and a wrong one fails.

### Add a rule for contract patches

1. Add a code constant to `DeviationPatchService`.
2. Add the rule to `rules` when it needs only the patch, the clarifications and the pinned contract. Add it to `evaluate` when it needs the contract after the patch.
3. Add a `Refusal` with the code and a message that names the deviation. The griller gets the message in its next run.
4. Describe the rule in `platform/plugin/agents/griller.agent.md`, under "Deviation patches", so that the first attempt is right.
5. Copy a test such as `refusesADeviationWithNoOwner` in `DeviationPatchServiceTest`. The helper `patchFor` builds a small patch.

## Do not break

- A finding keeps its ID across runs. The same finding means the same kind, design row and contract place (`Finding.key`). Questions and clarifications name these IDs.
- The comparison does not look for a `patch-conflict` finding, so it must not resolve one. `DeviationReapply.settle` closes it when a new patch is accepted, or when the clarifications record no longer asks for a patch.
- The pinned and the effective file are never edited by hand. Their hashes are checked, and the precheck stops when the effective contract is not what the tool would write.
- `deviations.yaml` is shared by all features of the service. Its entries are sorted by `<feature>/<deviation>` with a blank line between them, so that two branches seldom touch the same lines.
- A patch may touch only the locations it names, and no location above one operation or one property. Otherwise a patch for one field could drop a whole list (`DeviationPatches.tooBroadLocations`).
- A generated service does not depend on aisdlc. Its build and its pipeline must run without this tool.
