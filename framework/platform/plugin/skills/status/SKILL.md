---
name: status
description: Show where the feature is: stage, mode, open questions, findings, stale items and any open run. Type /aisdlc:status.
disable-model-invocation: true
---
Run `aisdlc status` and explain the result in plain words:

- the stage and the mode;
- open questions, by who should answer (developer, BA, API designer), with the blocking ones first;
- stale items, which need a fresh look after a re-ingest;
- open findings;
- an open run, and how old it is. If it is old, say that `aisdlc step --abandon` (the developer runs it) clears it;
- overrides and skipped stages.

End by saying what `/aisdlc:next` or the current stage's skill would do now.
