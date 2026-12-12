---
name: start
description: Start an aisdlc feature. Creates the feature folder, the plan branch and the local state, then runs the driver. Type /aisdlc:start.
disable-model-invocation: true
---
Start a feature.

1. If the developer gave no feature name, ask for one. It uses lower case letters, digits and hyphens, 2 to 40 characters, and starts with a letter. Example: `order-status`.
2. If the developer gave no mode, ask which one:
   - `full`: every stage, from design to code (the default).
   - `understand`: stages 0 to 5 only. Grill the design and write the clarifications. No code.
3. Run `aisdlc start <feature> --mode <mode>`. Show the result in plain words. If it fails, show the message and stop.
4. Follow `../references/drive.md` to run the stage's driver loop.
