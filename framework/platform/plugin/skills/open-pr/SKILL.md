---
name: open-pr
description: Prepare the plan pull request or a phase pull request, and give the developer the steps to open it in ADO. Never merges. Type /aisdlc:open-pr.
disable-model-invocation: true
---
Prepare a pull request.

Follow `../references/drive.md`. The jar commits the documents and the audit report, pushes the branch, and writes the title and the description to a file. This skill serves stage 7 (the plan PR) and stage 10 (a phase PR).

When the answer is `human` with the action `open-pr`, show the developer:
1. The link, if there is one. If there is none, name the source branch and the target branch to pick by hand in ADO.
2. The title, and the description file (`human.pr.descriptionFile`). Offer to show the file's content.
3. The four steps: open the link; paste the title and the description; create the PR; then run `aisdlc pr record <number>` (the developer runs this; it needs their approval).

Say that the target is the branch below this one, as the answer shows. Remind the developer never to complete a PR whose target is another phase branch.

This skill never merges, approves or completes a pull request, and never runs `aisdlc pr record` or `aisdlc pr merged` itself.

End your turn after the `human` answer. When the developer has recorded the number, they type `/aisdlc:open-pr` again, and the jar answers `done`. Then say that `/aisdlc:next` moves on.
