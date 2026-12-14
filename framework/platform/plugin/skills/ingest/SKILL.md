---
name: ingest
description: Gather the feature's inputs in stage 1: the design (.docx), other documents or a folder, allowed URLs, and the developer's notes. Ends the stage only on the developer's word. Type /aisdlc:ingest.
disable-model-invocation: true
---
Gather the inputs of stage 1. The developer decides when they are complete.

1. Ask the developer what to add, if they did not say. Each input is one of these:
   - the design, a Word file: run `aisdlc ingest <design.docx>`;
   - another document or a folder of them (`.docx`, `.md`, `.txt`, `.html`, `.xlsx`, `.pptx`): run `aisdlc input add <file|folder> --kind <functional|technical|both>`. The kind is `both` unless the developer names one. A path in quotes is fine;
   - a URL on the documentation allow list: run `aisdlc input add <url>`. For any other page, tell the developer to save it as a file first;
   - a note, the developer's own direction: write their words, exactly as given, to `docs/aisdlc/<feature>/note.txt` with your file-creation tool. Then run `aisdlc note add --from docs/aisdlc/<feature>/note.txt`. Never put the words on a command line.
2. After each command, summarise the result in a few lines:
   - what was added, and what was skipped with its reason;
   - the images that need a human description. Say that only a person can describe them;
   - on a second add of the same file, the chunks that changed or were removed. Say that questions pointing at them are now stale.
3. If a command refuses a file, show the message and its hint.
4. Run `aisdlc input list` and show the inputs so far. Ask the developer whether the inputs are complete.
5. Run `aisdlc input done` only when the developer says the inputs are complete. Never decide it yourself.
6. Then follow `../references/drive.md` to run the stage's driver loop.

To take an input back, the developer runs `aisdlc input remove <name>` or `aisdlc note withdraw <DN-id> --reason <why>`. Run one only when the developer asks.
