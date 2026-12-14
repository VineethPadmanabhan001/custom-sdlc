---
name: retro
description: Run the retro of a feature (stage 12, or again at any time after it): the jar gathers the evidence of how the microskills served the feature, and the retro agent suggests changes only when there is a new signal. Type /aisdlc:retro.
disable-model-invocation: true
---
Run the retro.

1. Run `aisdlc retro --front-end cli`. Add `--feature <name>` if the developer named a feature. The answer is one JSON object, in the same form as the answer of `aisdlc step`.
2. If the command is refused because the feature is not at the retro yet, show the message and stop. `aisdlc retro --evidence` shows the evidence so far.
3. Carry out the answer with the loop in `../references/drive.md`, from its step 2. An `agent` answer starts the `aisdlc:retro` agent. Report it with `aisdlc step --after <id> --token <token>`, as the loop says.
4. When the loop ends with `done` and no agent ran, say the message in a few lines. "Nothing to review" and "nothing new to review" mean that no model was called. Stop there.
5. When the retro agent ran, read the report `.aisdlc/local/retro/<feature>.md`. For each suggestion, give the skill, its source and owner, the kind, the confidence and the proposed text. Say which ones come from model memory, and that each of those needs a check.

A suggestion changes nothing by itself. Tell the developer to take an accepted one to the repo of the skill's source as a PR, by hand. For a shared source the developer cannot push to, the text goes to the source's owner.

At stage 12, `/aisdlc:next` completes the feature after the retro. Type `/aisdlc:retro` again at any time after that, for example when review comments on a PR led to a fix. It calls the model only for a signal that no earlier run saw.
