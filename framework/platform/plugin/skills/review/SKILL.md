---
name: review
description: Review the current phase with a fresh reviewer agent, then fix what it proves is broken. Type /aisdlc:review.
disable-model-invocation: true
---
Review the current phase.

Follow `../references/drive.md`. The reviewer agent reads the phase's diff, the plan and the clarifications, and records findings. If a blocking finding is open, the jar hands the fixes to the builder, runs the build and tests, and asks for another round. At most three rounds run for a phase. Give every `aisdlc step` call a long timeout.

- Before the first agent starts, tell the developer: `aisdlc watch --agent reviewer` in a second terminal shows what it is doing.
- Do not judge the reviewer's findings, and do not change them. The jar reads them.
- When the answer is `done`, say how many rounds ran and how many findings were blocking and non-blocking. The files `reviews/p<N>.md` in the feature folder list each one with its proof. Then say that `/aisdlc:next` moves on to the phase's pull request.
- When the answer is `stop` after the last round, show the open blocking findings in plain words and the options the answer gives. They are for the developer to run.
