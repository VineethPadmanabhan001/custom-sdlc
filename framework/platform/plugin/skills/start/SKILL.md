---
name: start
description: Start an aisdlc feature. Creates the feature folder, the plan branch and the local state (in a full, understand or quick mode), then runs the driver. Type /aisdlc:start.
disable-model-invocation: true
---
Start a feature.

1. If the developer gave no feature name, ask for one. It uses lower case letters, digits and hyphens, 2 to 40 characters, and starts with a letter. Example: `order-status`.
2. If the developer gave no mode, ask which one:
   - `full`: every stage, from design to code (the default).
   - `understand`: stages 0 to 5 only. Grill the design and write the clarifications. No code.
   - `quick`: a small change (a bug fix, a new field, a mapping change). One short plan, one branch, one pull request.
3. For `full` and `understand`, run `aisdlc start <feature> --mode <mode>`. Show the result in plain words. If it fails, show the message and stop.
4. For `quick`, ask two questions, one at a time:
   - "Describe the change in one line."
   - "Does this change the API?" The answer is yes or no. Do not guess it.

   Run `aisdlc start <feature> --mode quick --make-folder`. The jar makes the empty feature folder and prints the description file's path. Write the description, as the developer typed it, to that file with your file-creation tool (never through a shell command).

   Then run `aisdlc start <feature> --mode quick --description-file docs/aisdlc/<feature>/quick-description.txt --api-change <yes|no>`. The jar reads the file and keeps it in the feature folder. Show the result in plain words. If it fails, show the message and stop. With "no", the jar skips the contract steps and the grilling. With "yes", the contract is pinned first, and a short griller run looks for deviations.
5. Follow `../references/drive.md` to run the stage's driver loop.
