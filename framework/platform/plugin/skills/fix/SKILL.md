---
name: fix
description: Fix a phase after review comments on its pull request. Asks for the phase and the comments file, then runs the fix. Type /aisdlc:fix.
disable-model-invocation: true
---
Fix a phase after comments on its pull request.

1. Ask the developer which phase (for example `p1`), and where the comments are. The comments are a file the developer made from the PR in ADO, for example `reviews/p1-pr.md` in the feature folder. If they have no file yet, tell them to put the comments into one, and stop.
2. Run `aisdlc fix --phase <phase>` and, if the comments file is elsewhere, add `--comments <file>`. If it fails, show the message and stop.
3. Follow `../references/drive.md`. The jar switches to the phase's branch (the tree must be clean), the builder makes the changes, and the jar runs the build and the tests, commits, and pushes. Give every `aisdlc step` call a long timeout.
4. When the loop ends with a `human` answer to restack, say that the phases above must pick up the fix, then run `aisdlc restack`. The guard asks the developer to confirm it. When it ends, it says what to do:
   - when every phase moved, `git switch` back to the branch the answer names;
   - when it paused at a conflict, type `/aisdlc:merge`. The tree is in the middle of a rebase until that ends, so do not switch branches.

The fix counts as rework after the PR was opened. The jar records that, and refreshes the phase's audit report in the same commit.
