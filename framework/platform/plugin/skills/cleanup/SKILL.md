---
name: cleanup
description: Remove the scratch files aisdlc left on this machine, at the end of a work session or of a finished feature. The record, the branches and the clones stay. Type /aisdlc:cleanup.
disable-model-invocation: true
---
Clean up what aisdlc left on this machine.

1. Ask the developer one thing: the whole repo (the end of a work session), or one finished feature. If they name a feature, use its name below.
2. Run `aisdlc cleanup --dry-run` (or `aisdlc cleanup <feature> --dry-run`). It lists the files by kind, with their sizes, and says what stays. Show that to the developer as it is. If it says there is nothing to clean up, say so and stop.
3. Run `aisdlc cleanup` (or `aisdlc cleanup <feature>`). The guard asks the developer to confirm it; the choice is theirs. If they decline, stop.
4. Say in one line what was removed. If it names a feature it skipped because a step is open or a build runs, say that a later cleanup removes those files.

The cleanup never removes a feature's record (its state and history, the agents' briefs, the check results, the approvals, the retro), a branch, a stash or a library clone.
