# Spike kit: the 17 checks in `design.md` section 9

> **Since D-054 (2026-12-13), this kit is not carried to the VDI on its own.** Code reaches the VDI only once, with the finished solution. The kit is now used in three ways:
> - **Laptop** (D-056): once the laptop has a Copilot licence and CLI 1.0.96, the CLI parts (`cli/`) and the SDK probe (`sdk-probe/`) run here. They show how those versions behave, not the VDI's policy, network or application control.
> - **VDI notes** (D-055): `vdi-notes.md` lists what to look at and type on the VDI by hand, carrying no code.
> - **Self-test:** the probes become the source of `aisdlc doctor --probe`, which runs first on the VDI after delivery (DD-25).
>
> The steps below still describe each check. Where they say "on the VDI", read "on the laptop" for the laptop checks.

`design.md` section 9 lists 17 assumptions that the build relies on, and says where each is settled. Each has a fallback, which the solution builds in (DD-25). A failed check changes which path is used; it does not stop the project.

The kit is plain text: Markdown, PowerShell 5.1 scripts, Java sources and Maven POMs. There are no binaries. Nothing in it has been run yet.

## Before you start

**You need, on the VDI:**
- Copilot CLI 1.0.96, signed in. Run `copilot --version` and write the version down.
- Java (17 or later for the tools) and a JDK 25 for check 17.
- Maven, with `settings.xml` pointing at the internal mirror (`mirrorOf *`).
- Git, with your usual sign-in to ADO.
- For check 12 only: a throwaway repo in ADO, in a project where you may create branches and PRs. Use no real service.
- This `spike/` folder, copied over by whatever route your company allows for bringing files onto the VDI.

**Ground rules:**
- Work in the scratch repos the kit creates, never in a real service.
- Keep the prompts as short as the steps give them. Each one uses AI credits.
- **No request goes to a site outside the allowed destinations.** The network probe contacts only the Maven mirror and the documentation catalogue sites (D-047); check `probes/net-probe/targets.txt` before you run it. Whether the proxy blocks other sites (check 16a) is a question for the network team, not a test. The guard test in check 14 uses `http://localhost:5456/`, which never leaves the VDI.
- **Bring back only what you may take off the VDI.** The results sheet (`results.md`) is meant to be filled in by hand: pass or fail, the version numbers, and short notes. Leave out host names, user names, file paths that name people, and any company code. The detailed logs in each `out/` folder can stay on the VDI.

## Order

Some checks need others first. Run them in this order:

| Step | Checks | Where | Needs |
|---|---|---|---|
| 1 | 16: network reach and the documentation sites (16c is in `cli/README.md`) | `probes/README.md` | Nothing. Run it first: every Maven build below needs the mirror |
| 2 | 10: Word ingest with Apache POI | `probes/README.md` | The mirror |
| 3 | 17: the contract validator on Spring Boot 4 and Java 25 | `probes/README.md` | The mirror, JDK 25 |
| 4 | 2 (CLI half): model IDs | `cli/README.md` | The CLI |
| 5 | 5: plugin install from a local path | `cli/README.md` | Step 4 |
| 6 | 3, 4 (CLI half), 7, 8, 6, 14, 15, 11, 13 | `cli/README.md` | The plugin from step 5, the scratch repos |
| 7 | 1, 2 (SDK half), 4 (SDK half), 9: the Copilot Java SDK | `sdk-probe/README.md` | The mirror; the plugin folder and scratch repo from steps 5–6 |
| 8 | 12: the hand PR steps in ADO | `ado/README.md` | A throwaway ADO repo |
| 9 | Fill in `results.md`; clean up | each README's clean-up section | — |

## Where each check lives

| # | Check (short) | Folder |
|---|---|---|
| 1 | The UI's SDK drives the installed CLI (D-053): `com.microsoft:copilot-sdk` first, `com.github:copilot-sdk-java` 1.0.34 if that fails; sign-in, proxy and CA. The SDK's own engine only as the last fallback | `sdk-probe/` |
| 2 | The three model IDs work in the CLI and in the SDK's `listModels` | `cli/`, `sdk-probe/` |
| 3 | The CLI honours a plugin agent's `model`, as a subagent and with `--agent` | `cli/` |
| 4 | `include-custom-instructions` gives a subagent the repo's instructions | `cli/`, `sdk-probe/` |
| 5 | Plugin install from a local path: names, and copy or link | `cli/` |
| 6 | Repo-scoped hooks; normal sessions elsewhere unchanged | `cli/` |
| 7 | Hooks under PowerShell 5.1: deny, `ask`, `exec`, JVM start time | `cli/` |
| 8 | Auto-update and telemetry off; allow rules in one repo | `cli/` |
| 9 | The SDK loads the same folders; usage events; cold resume | `sdk-probe/` |
| 10 | Apache POI reads the sample `.docx` (and a real Confluence export, if available) | `probes/poi-probe/` |
| 11 | Repo hooks in `-p` mode | `cli/` |
| 12 | Hand PR steps in ADO: push, prefilled link, merge message, stacked PRs, squash | `ado/` |
| 13 | A shell call of several minutes finishes in a CLI session | `cli/` |
| 14 | Guards fire inside a subagent | `cli/` |
| 15 | Permission prompts inside a subagent | `cli/` |
| 16 | Network reach: the mirror and the documentation sites through the proxy (16b, 16d); the CLI's web tools (16c); the proxy's policy, asked of the network team (16a) | `probes/net-probe/`, `cli/` (16c) |
| 17 | `swagger-request-validator` on Spring Boot 4 and Java 25 | `probes/validator-probe/` |

## After the spike

Bring the filled-in `results.md` back to the design session. For each failed check, the lead applies its fallback from `design.md` section 9, updates the design, and records the change in `decisions.md`. Then slice 1a starts.
