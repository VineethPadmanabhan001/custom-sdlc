# aisdlc-vcs

Pushes a feature's branches, keeps its pull requests in order and records what happened to each, but can never merge one.

## What it does

- Creates a branch for each phase. A phase is one part of the feature that reviewers see as one pull request (PR). Each phase starts from the branch below it, so the PRs form a stack.
- Pushes only the feature's own branches, such as `aisdlc/order-status/p1`.
- Builds the link that opens a filled-in "new pull request" page in Azure DevOps (ADO). It reads the remote's address and calls no server.
- Records PR numbers, merges and the reviewers' verdict in the feature's state.
- Finds merges from the commits named `Merged PR <n>:` that ADO makes on the target branch.
- Moves the upper phases after a fix in a lower one, or onto the main branch after a merge. This is called a restack.
- Brings the latest base branch into a feature (`aisdlc sync`): it fetches the branch, moves the lowest open phase onto it, and the phases above follow.
- Leaves a rebase paused when it meets a conflict, with the setting `conflicts.help` on (the default). The engine then lets an agent and the developer settle it. This module finishes the paused rebase, or undoes it.
- Clones another repo of the same Azure DevOps project (`aisdlc clone`), for work that belongs in a library. The clone goes beside this repo, or into the folder the developer chose with `aisdlc setup --clone-dir`.

## Where it sits

- **Uses:** `aisdlc-core`
- **Used by:** `aisdlc-cli`, `aisdlc-engine`, `aisdlc-report`, `aisdlc-ui`
- **Commands:** `aisdlc pr record`, `aisdlc pr merged`, `aisdlc pr status`, `aisdlc pr retarget`, `aisdlc restack`, `aisdlc sync`, `aisdlc clone`
- **Main outside library:** picocli

## Start reading here

| Class | What it is |
|---|---|
| `PrService` | What the `pr` commands do, on the list of PRs in the feature's state |
| `AdoAdapter` | The three things the tool may ask of Azure DevOps: push, link, find a merge |
| `AdoStub` | Today's answer to those three, with git only and no server |
| `AdoLinks` | Turns the address of a git remote into a "new pull request" link |
| `GitRemote` | The only code that pushes, and that fetches this repo's branches; it refuses other branches |
| `Restack` | Moves the phases onto a new base, in order; pauses at a conflict, finishes a paused rebase, or undoes it |
| `SiblingClone` | Finds or makes the clone of another repo of the same project, and says where it goes |
| `Branches` | Creates a phase's branch and records where it started |
| `VcsCommand` | The shared options of the commands, and the place where they make the stub |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-vcs -am "-Dtest=aisdlc/vcs/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- `AdoStub` is a stand-in. The real Azure DevOps is meant to take its place; see below.
- Merges are found by ADO's default message. When a team changes that message, `aisdlc pr status` finds nothing. The developer then records the merge with `aisdlc pr merged`.
- `aisdlc pr open` is not here. It needs the engine, so it is `PrOpenCommand` in `aisdlc-engine`. `Main` in `aisdlc-cli` adds it under `pr`.
- `SourceUrl` in `aisdlc-install` has its own copy of the Azure DevOps address forms. Look at it when you change `AdoLinks`.
- The tests run real git against a bare repo in a temp folder (`Fixture`). To check exact git command lines, use a fake runner as `GitRemoteTest` does.
- A paused rebase is shared work with `aisdlc-engine`. `Restack` writes the field `conflict` of the feature's state (`FeatureState.Conflict` in `aisdlc-core`) and saves the branch's old tip under `refs/aisdlc/conflicts/`. `ConflictPath` in the engine settles the stops and runs the build, then calls `Restack.finishPaused`. The commands `aisdlc conflict ask`, `status` and `undo` are in the engine too. `RestackPauseTest` covers this module's part, `ConflictPathTest` the engine's.
- `restack` and `sync` are human-only: the guard asks the developer before each one, because both force-push. The rule is in `GuardRules` of `aisdlc-guard`. In the commands, `VcsCommand.restackFor` builds the `Restack` with the setting `conflicts.help`.
- Two more places run a git command that reaches the network: `SiblingClone` (the clone) and `LibraryWork` in `aisdlc-engine` (it fetches the base branch of a library's clone). Agents run none of them.
- Where a clone goes is decided in one method, `SiblingClone.folderFor`. The developer's folder comes from `install.json` (`InstallInfo.cloneDirPath` in `aisdlc-core`), never from a repo's settings.

## Extend it

### Connect the real Azure DevOps in place of the stub

1. Write a class in `aisdlc.vcs` that implements `AdoAdapter`. Let `push` go through `GitRemote`, so the branch check stays. Start an ADO command-line tool through `ProcessRunner`, as `GitCli` starts git.
2. `PrService` already takes any `AdoAdapter`. The code that makes the adapter does not: it calls `AdoStub.forFeature` directly. Put one factory method in this module and call it from each place: `VcsCommand.stub` here, `PrSteps` and `HumanActions` in `aisdlc-engine`, and `PrActions` in `aisdlc-ui`.
3. Two methods those callers use are on the stub only: `withoutFetch` and `byHandText`. For the text, call `AdoLinks.byHandText`. For `withoutFetch`, pass the choice to the factory.
4. Add a setting that picks the adapter to `platform/platform.yaml` and to `defaults.yaml` in `aisdlc-core`. Add its key to `PLATFORM_ONLY_KEYS` in `Config`, so that no repo can change which host is called.
5. If the adapter needs a token, ask for it in `SetupService` (`aisdlc-install`). Today that step prints "ADO token: skipped"; `SetupServiceTest` checks the text.
6. Add your class to the list in `AdoAdapterTest.noMethodNameOfTheInterfaceOrTheStubIsAForbiddenAction`. Copy `AdoStubTest` for its own tests, with a fake `ProcessRunner` and no network.
7. Try it on a throwaway ADO repo. Check 12 of `aisdlc doctor --probe` prints the steps.

### Add a remote host for the prefilled pull request link

1. For another address form of Azure DevOps, add a pattern and a branch to `AdoLinks.repoWebUrl`. Match the whole address from `^` to `$`, so that a look-alike host gives no link.
2. For another product, such as GitHub, add the branch to `AdoLinks.pullRequestLink` instead. The text after the repo's address (`/pullrequestcreate?sourceRef=...`) is ADO's own.
3. Encode branch names with `ref`, as the ADO link does.
4. Add a test for each form to `AdoLinksTest`, and the form to `linkForEachRemoteFormComesFromTheConfiguredUrlWithoutContactingIt` in `AdoStubTest`. Keep `otherRemotesGiveNoLink` passing.
5. Another product also writes another merge message. Extend `AdoStub.detectMerge`, or tell the users to record merges by hand.

### Add a `pr` command

1. Copy `PrStatusCommand`. Extend `VcsCommand`, which gives you `--feature`, `--json` and the helpers.
2. Put the work in `PrService`, and only the printing in the command.
3. Name the class in `subcommands` of `PrCommand`. Add the name to its help text, and to the list in `everyCommandIsRegistered` in `CommandsTest` of `aisdlc-cli`.
4. Test it in `VcsCommandsTest`.
5. Agents cannot run the new command while their step is open. If only the developer may run it at any time, make it human-only: see the README of `aisdlc-guard`.

## Do not break

- `AdoAdapter` has no method to merge, approve, complete, vote or deploy. That is how the tool guarantees that it never merges. `AdoAdapterTest` checks the exact list of methods and their names.
- Only branches under `<prefix>/<feature>/` are pushed. `GitRemote` checks this in code, not in the settings.
- The only force-push is the one in `Restack`, and always with a lease. The lease makes git refuse when the remote has moved.
- `Restack` refuses before it moves anything when the remote branch has commits the local one lacks. A force-push would delete them.
- After a conflict, `Restack` pushes nothing of that rebase. With `conflicts.help` off it undoes the rebase at once. With it on, the rebase stays paused and the branch's old tip is saved, so `aisdlc conflict undo` can put the branch back. In both cases, phases it moved earlier keep their new base.
- A paused rebase is pushed only by `Restack.finishPaused`, with the same lease, and the engine calls it only after a green build.
- `SiblingClone` builds the address from this repo's own remote, with only the repo's name changed. So a clone can never come from another host, organisation or project. A failed clone leaves no folder behind.
- The setting `branches.remote` is a plain name such as `origin`, never an address. Otherwise a repo's settings could send code elsewhere.
