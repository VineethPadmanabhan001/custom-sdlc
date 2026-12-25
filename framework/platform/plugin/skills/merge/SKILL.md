---
name: merge
description: Finish a restack or sync that paused at a conflict. An agent settles the files and asks you what it cannot decide, then the jar runs the full build and pushes. Type /aisdlc:merge.
disable-model-invocation: true
---
Finish a paused restack or sync.

1. Run `aisdlc conflict status`. If it says nothing is paused, say so and stop.
2. Show the developer, in a few lines: the branch, what it is moved onto, the files in conflict, and any questions with their answers.
3. Follow `../references/drive.md`. The jar continues the rebase. For each conflict it starts the resolver, or asks the developer:
   - a question the resolver recorded;
   - whether to keep or delete a file one side deleted;
   - which version to keep of a file git cannot merge line by line.
   After the last conflict the jar runs the full build. It can take many minutes, so give every `aisdlc step` call a long timeout. When the build is green, the jar pushes the branch, and the phases above follow.
4. If the developer settled the files by hand, the same loop goes on from there. The jar still runs the full build and pushes.
5. When the loop ends with `done`, say what moved and what was pushed, in a few lines. If a pull request needs a new target, give the step the message names.
6. To give up, the developer runs `aisdlc conflict undo` in a terminal. Never run it yourself. It puts the branch back where it was. It keeps the rebased work under a git ref, and anything left in the files in a git stash. The command prints both.
