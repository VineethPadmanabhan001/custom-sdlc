---
name: grill
description: Grill the design in rounds. The griller agent writes the questions, and you answer them one at a time. Use --batch to write the questions and ask nothing. Type /aisdlc:grill.
disable-model-invocation: true
---
Grill the design.

- Normal run: follow `../references/drive.md`. The griller agent writes each round's questions. You ask the developer the ones meant for them, one at a time. Questions for a BA or an API designer are exported by the jar. When the jar asks for it, give the developer the export step and end your turn.
- With `--batch`: follow `../references/drive.md` and add `--batch` to every `aisdlc step` call that asks for an answer (not to `--after`). Ask the developer nothing. When the answer is `done`, say how many questions were written, how many block, and stop.
