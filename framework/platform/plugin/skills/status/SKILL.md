---
name: status
description: Show where the feature is, with its stage, mode, phases, tasks, attempts, PRs, open questions, findings, stale items and any open run. Type /aisdlc:status.
disable-model-invocation: true
---
Run `aisdlc status` and explain the result in plain words:

- the stage and the mode;
- the plan's phases, and for the current phase its tasks (done, open, superseded) and the attempts on each, saying which attempts ran on the stronger builder;
- the pull requests: for each, its branch, target, number and whether it is merged, and any PR completed into a phase branch;
- an open fix (a phase being fixed after PR comments), and "red until" a task, when the contract changed in the middle of the build;
- open questions, by who should answer (developer, BA, API designer), with the blocking ones first;
- stale items, which need a fresh look after a re-ingest;
- open findings;
- an open run, and how old it is. If it is old, say that `aisdlc step --abandon` (the developer runs it) clears it;
- overrides and skipped stages.

End by saying what `/aisdlc:next` or the current stage's skill would do now.
