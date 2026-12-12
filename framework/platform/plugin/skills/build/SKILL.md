---
name: build
description: Build the current phase, one task at a time. The builder agent writes the code, and the jar runs the build and the tests. Type /aisdlc:build.
disable-model-invocation: true
---
Build the current phase.

Follow `../references/drive.md`. The builder agent builds one task for each run. After each run the jar runs the full build and the tests, ticks the task when they are green, and commits it. You carry out each answer. The loop may take many minutes for each task, so give every `aisdlc step` call a long timeout.

- Before the first agent starts, tell the developer: `aisdlc watch` in a second terminal, in the repo folder, shows the agents at work and the build's lines (`aisdlc watch --agent builder` for the builder alone). It only reads, and Ctrl+C stops it.
- After a red build, the jar tries again, and then hands the task to the stronger builder. Say so in one line when the answer shows a later attempt.
- A `files` or `tests` choice is for the developer. Show it as the drive file says, and never choose for them.
- When the answer is `stop`, show its options as they are. The usual ones are to split the task (`aisdlc plan revise --split <task>`) or to finish it by hand (`aisdlc task done <task> --by-hand`). Both are the developer's to run.
- When the answer is `done`, say which phase is built and how many tasks it had, then that `/aisdlc:next` moves on to the review.
