# Spike results

Fill this in by hand on the VDI. Write **pass**, **fail**, **partial** or **skipped** in the Result column, and a short note. Leave out host names, user names and company code (see `README.md`, "Ground rules").

## The VDI

| Item | Value |
|---|---|
| Date of the spike | |
| Copilot CLI version (`copilot --version`) | |
| Java version for tools (`java -version`) | |
| JDK used for check 17 | |
| Maven version (`mvn -version`) | |
| PowerShell version and language mode (from the hook log in check 7) | |
| Execution policy (`Get-ExecutionPolicy -List`, the effective one) | |
| Copilot SDK version on the mirror (`com.microsoft:copilot-sdk`), or "not served" | |
| Is `com.github:copilot-sdk-java` 1.0.34 on the mirror? | |
| Engine version on the mirror (`com.microsoft:copilot-sdk-runtime`, `win32-x64`); only if the last fallback is needed | |
| Spring Boot 4 version on the mirror | |
| `swagger-request-validator` version on the mirror | |
| Apache POI version on the mirror | |

## The checks

| # | Check | Result | Note (what happened; which fallback applies) |
|---|---|---|---|
| 1a | `com.microsoft:copilot-sdk` drives the installed CLI (mode D): the protocol check passes | | |
| 1b | The protocol version CLI 1.0.96 reports (write the number) | | |
| 1c | If 1a failed, or the mirror lacks that SDK: `com.github:copilot-sdk-java` 1.0.34 drives the installed CLI (mode D, legacy) | | |
| 1d | The SDK reuses the CLI's sign-in | | |
| 1e | The SDK works through the proxy and the custom CA (Q-018) | | |
| 1f | Only if 1a and 1c both failed: the SDK's own engine from the mirror (modes A, B, C), and whether application control allows its files (Q-019) | | |
| 2a | CLI 1.0.96 accepts `claude-opus-5.5`, `claude-sonnet-5.5`, `claude-haiku-5.5` | | |
| 2b | The SDK's `listModels` lists the same IDs | | |
| 3a | The CLI honours a plugin agent's `model` when a skill hands work to it as a subagent | | |
| 3b | The CLI honours it when the agent is chosen with `--agent` | | |
| 4a | `include-custom-instructions` gives a CLI subagent the repo's instructions (marker echoed) | | |
| 4b | The same in the SDK | | |
| 5a | Plugin names appear as `/aisdlc-spike:<skill>` and `aisdlc-spike:<agent>` | | |
| 5b | `plugin install` copies the folder, or links to it (write which) | | |
| 6a | Hooks in `.github/copilot/settings.local.json` load, and only in that repo | | |
| 6b | A normal session in an unrelated repo is unchanged (can commit and push; no plugin skill unless named) | | |
| 6c | The main session can still hand work to the plugin's agents | | |
| 7a | The `powershell` hook field runs under Windows PowerShell 5.1 with the image's policy and language mode | | |
| 7b | `preToolUse` denies work | | |
| 7c | `ask` still prompts under "allow all" | | |
| 7d | `exec` + `args` exists on 1.0.96 | | |
| 7e | JVM start time (`Measure-Command { java -version }`), in milliseconds | | |
| 8a | Setup can turn auto-update off | | |
| 8b | Setup can turn telemetry off | | |
| 8c | Permission allow rules work from one repo's local settings | | |
| 9a | The SDK loads the same plugin, skill, agent and instruction folders and behaves the same on the test skill | | |
| 9b | SDK events carry the model and tokens per session | | |
| 9c | A cold resume needs its options supplied again (write yes or no) | | |
| 10a | Apache POI reads the sample `.docx` | | |
| 10b | A real Confluence export is OOXML (`PK` at the start) and POI reads it (Q-024), or "no export available" | | |
| 11 | Repo hooks run in `-p` mode with `GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS` set | | |
| 12a | `git push` works with the existing sign-in | | |
| 12b | The prefilled "create pull request" link opens with both branches set | | |
| 12c | ADO's default merge message starts "Merged PR <id>:" | | |
| 12d | What happens to the PR above when a merged PR's source branch is deleted (write it down) | | |
| 12e | ADO's squash commit keeps the PR description and its AI marker | | |
| 13 | A shell call of several minutes finishes in a CLI session without a timeout | | |
| 14a | The `preToolUse` guard fires for a subagent's calls and refuses both test actions | | |
| 14b | The hook input names the agent that made the call (write the field name if so) | | |
| 14c | The guard refuses a subagent's network command to `http://localhost:5456/` (write "denied by the guard" or "ran and was refused") | | |
| 15 | What the developer sees when a subagent runs a command not on the allow list (write it down) | | |
| 16a | The network team's answer: does the proxy block sites outside the allowed list? (No test request is sent) | | |
| 16b | Java reaches the Maven mirror and the documentation sites through the proxy with the Windows sign-in (or only PowerShell does: write which) | | |
| 16c | The web tools 1.0.96 has, search included (list their names) | | |
| 16d | Every catalogue site returns readable text (list the ones that do not) | | |
| 17 | `swagger-request-validator` passes the good response and fails the bad one on Spring Boot 4 and Java 25 | | |

## Anything else seen

Surprises, error messages worth keeping (without names), and ideas.
