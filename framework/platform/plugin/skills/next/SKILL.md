---
name: next
description: Move the feature to the next stage, then start that stage. The developer approves the advance at the prompt. Type /aisdlc:next.
disable-model-invocation: true
---
Move on.

1. Run `aisdlc status` and show the stage and anything open, in a few lines.
2. Run `aisdlc state advance`. The developer approves it at the prompt. Do not run it any other way.
3. If a check fails, the command prints the failures. Show them in plain words. Ask the developer: go on anyway, or fix first? If they want to go on, ask for a reason, then run `aisdlc state advance --override "<their reason in their words>"`. The developer approves that at the prompt too. If the command still refuses (the team made the check blocking), explain and stop.
4. If the feature is complete in mode `understand` (after stage 5), show the hand step the command printed and stop.
5. If the feature is complete (stage 12), say so, and point to `aisdlc report --measures`. Stop.
6. Otherwise start the next stage's skill and follow its steps:
   - stage 1: `ingest`
   - stage 2 or 3: `check-contract`
   - stage 4: `grill`
   - stage 5: `clarify`
   - stage 6: `plan`
   - stage 7: `open-pr` (the plan PR)
   - stage 8: `build` (say which phase)
   - stage 9: `review` (say which phase)
   - stage 10: `open-pr` (the phase PR)
   - stage 11: run `aisdlc report` and show the audit summary in a few lines. Then point to `aisdlc report --measures`, which gives the lead time, the counts and the commits after each PR opened. Say that it works at any time, also after the merges. Then stop: no agent runs in this stage.
   - In quick mode some stages are skipped. Follow the stage `aisdlc status` shows.
