# CLI model probe (decisions.md Q-021)

Checks whether Copilot CLI runs a custom agent on the model named in its `model:` field.

Run from this folder, in PowerShell. Each run is one tiny prompt.

```powershell
# A: agent pinned to Haiku. Expect modelMetrics to show claude-haiku-5.5.
copilot -p 'Reply as instructed.' --agent model-probe --add-dir . --output-format json --no-auto-update > run-A.jsonl

# B: no agent (control). Expect the default model.
copilot -p 'Reply with exactly the two words: probe ok' --output-format json --no-auto-update > run-B.jsonl

# C: agent with a model ID that does not exist. Shows what the CLI does with a bad ID: error, warning or fallback.
copilot -p 'Reply as instructed.' --agent model-probe-bad --add-dir . --output-format json --no-auto-update > run-C.jsonl
```

Read the last line of each file (`"type":"result"`) and any model metrics in it, and check `~/.copilot/logs/` for the model the session used.

History: first attempted 2026-12-12 on the user's personal laptop (not the company VDI), CLI 1.0.125, personal Copilot account. Runs A and B both failed before any model call with 403 "not authorized to use this Copilot feature" (Q-033). Run C was not attempted.
