---
name: ingest
description: Ingest the design document (.docx) into chunks the later stages read. Summarises the result. Type /aisdlc:ingest.
disable-model-invocation: true
---
Ingest the design.

1. If the developer gave no `.docx` path, ask for it.
2. Run `aisdlc ingest <docx>`. If it refuses the file, show the message and its hint, then stop.
3. Summarise the result for the developer in a few lines:
   - how many chunks, tables and images were found;
   - the images that need a human description, listed by file name. Say that only a person can describe them, and that the grilling cannot use them until then;
   - on a second ingest, the chunks that changed or were removed. Say that questions and findings pointing at them are now stale.
4. Follow `../references/drive.md` to run the stage's driver loop.
