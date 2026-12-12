---
name: plan
description: Write the plan (phases as pull requests, tasks with files and tests), or revise it when the jar opens a revision. Type /aisdlc:plan.
disable-model-invocation: true
---
Write or revise the plan.

Follow `../references/drive.md`. The planner agent writes `plan.md`, and the jar checks it. A revision run (a late answer, review comments, or a split task) is opened by the jar. It uses the same loop, so carry out whatever answer comes.

When the answer is `done`:
1. Read `plan.md` in the feature folder. Summarise it in a few lines: the approach that was chosen, each phase with its title and task count, and how the deviations are handled.
2. If the plan is not locked yet (the plan PR is not open), tell the developer how to ask for changes: write comments in `reviews/plan.md` in the feature folder, then type `/aisdlc:plan` again. The planner then answers them.
3. After the plan PR is open, the plan is locked. A change goes through `aisdlc plan revise` (the developer runs it, with a reason), then `/aisdlc:plan`.

If the jar stops with failures (`check-failed`), show each one in plain words and end your turn.
