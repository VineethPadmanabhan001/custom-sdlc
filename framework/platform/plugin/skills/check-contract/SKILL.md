---
name: check-contract
description: Pin the service's OpenAPI contract and check it against the design's final API mapping table. Explains the findings. Type /aisdlc:check-contract.
disable-model-invocation: true
---
Pin and check the contract.

1. If the contract is not pinned yet, ask the developer for the path of the OpenAPI file (YAML or JSON), then run `aisdlc contract pin <file>`. If it fails, show the message and stop.
2. Follow `../references/drive.md` to run the stage's driver loop. The jar runs the check itself.
3. When the loop says `done`, read `findings.md` in the feature folder and explain the findings in plain words:
   - how many there are, and of which kind (missing in the contract, missing in the design, type, format, required, enum);
   - for each one, what the design says and what the contract says, with its ID (F-001, ...).
4. Say that these are not pass or fail. They go into the grilling, where the questions about them are asked.
