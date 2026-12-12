# Spike kit: Copilot CLI 1.0.96 (checks 2, 3, 4, 5, 6, 7, 8, 11, 13, 14, 15, 16c)

This kit checks, by hand on the company VDI, what Copilot CLI 1.0.96 really does. It covers the CLI half of checks 2 and 4, and checks 3, 5, 6, 7, 8, 11, 13, 14 and 15 of `design.md` section 9. It also covers the web-tools part of check 16.

Our facts about the CLI come from the 1.0.125 help and from docs.github.com. They may differ on 1.0.96. So most steps log what 1.0.96 does, and you record the result. Do not trust the "expect" lines over what you see.

## Rules

- Nothing in this kit needs the internet. Every git remote is a folder on this machine. The only network address used is `localhost:5456` (check 14), and nothing may listen there.
- No prompt in this kit asks Copilot to fetch a web page.
- Keep prompts as written. They are tiny on purpose, to save credits. Check 13 takes five minutes of waiting but few tokens.
- When Copilot asks for permission, choose **allow once** (or the nearest choice). Do not choose "always". Saved approvals can spoil later checks.
- Run `copilot` from the repo folder named in the step, as `copilot --no-auto-update`. Check 8 tests that flag.
- Write results on the record sheet at the end as you go.

## Files

| Path | What it is |
|---|---|
| `plugin\` | The test plugin `aisdlc-spike`: skills, agents, `plugin.json` |
| `repo-template\` | What a main scratch repo is made from: instructions with the marker line, `settings.local.json` (hooks and allow rules), the hook script |
| `variants\` | Other versions of `settings.local.json` (other hook forms) |
| `New-SpikeRepo.ps1` | Creates a scratch repo with a local bare `origin` (or an unrelated one with `-Unrelated`) |
| `Test-SpikeHook.ps1` | Runs the hook by hand with sample JSON, no Copilot |
| `Use-SpikeVariant.ps1` | Switches the hook form in a main repo |
| `Get-SpikeHookLog.ps1` | Shows `out\hook-log.jsonl` as a table |
| `Get-SpikeModelEvidence.ps1` | Lists model IDs found in the newest session and log files |

The test skills (all start with `/aisdlc-spike:` if names are prefixed; see check 5): `spike-hello`, `spike-model`, `spike-model-ns`, `spike-marker`, `spike-marker-control`, `spike-long`, `spike-java`, `spike-guard`.
The test agents: `model-probe` (Haiku), `model-probe-bad` (a model that does not exist), `marker-echo`, `marker-echo-control`, `guard-tester`, `cmd-runner`.

The model probe from `evals\cli-model-probe\README.md` is moved into check 3b below, now using the plugin's agents. The original file is not changed.

## Order

Do Setup first. Then check 5 (the plugin must be installed), then 2, 3, 4, 7, 6, 8, 11, 13, 14, 15, 16c. Check 7a must work before checks 6, 11 and 14.

## Setup

1. Copy this `cli` folder to the VDI, for example to `C:\spike\kit`.
2. Record the basics:
   ```powershell
   copilot --version
   git --version
   java -version
   $PSVersionTable.PSVersion
   $ExecutionContext.SessionState.LanguageMode
   Get-ExecutionPolicy -List
   ```
3. Run the kit's scripts the way the company allows. If a `.ps1` file is blocked ("running scripts is disabled", or an application control message), do not get round it. Do not use `-ExecutionPolicy Bypass` and do not use `Unblock-File`. Record the exact message and `Get-ExecutionPolicy -List`, and stop that step. That is a finding for check 7. The scripts only save typing: the checks still run if you do their steps by hand (create the folders and `git init` yourself, copy `repo-template`, and read `out\hook-log.jsonl` with `Get-Content`).
4. Create the two scratch repos:
   ```powershell
   cd C:\spike\kit
   .\New-SpikeRepo.ps1 -Path C:\spike\repo-a
   .\New-SpikeRepo.ps1 -Path C:\spike\repo-b -Unrelated
   ```
   `repo-a` has the marker instructions, the hooks, the allow rules, `.aisdlc\local\guard.json` (active) and `.aisdlc\local\dummy.txt`. Its `origin` is the folder `C:\spike\repo-a-origin.git`, and it is empty. `repo-b` has none of that.
5. Test the hook by hand, without Copilot:
   ```powershell
   .\Test-SpikeHook.ps1 -Repo C:\spike\repo-a
   ```
   Expect `deny` for git push, for the network command and for the edit under `.aisdlc/local`, `ask` for the human-only command, and no output (allow) for the last two. Record any difference. Then clear the log:
   ```powershell
   Remove-Item C:\spike\repo-a\out\hook-log.jsonl
   ```
6. The hook prints nothing for "allow" on purpose. An explicit `allow` might also skip Copilot's own permission prompts, which would spoil check 15.

## Assumptions in this kit, and how each is checked

| Assumed (from the 1.0.125 docs) | Where it is revealed on 1.0.96 |
|---|---|
| `plugin.json` at the plugin root is accepted | Check 5 step 1 |
| Names are prefixed `aisdlc-spike:` | Check 5 steps 3 and 4 |
| Inline `hooks` in `.github/copilot/settings.local.json` load | Check 7a, check 6a |
| The `powershell` field runs under Windows PowerShell 5.1 | Check 7a (the log records version, language mode, policy) |
| Hook stdin has `toolName` and `toolArgs` (a JSON string); the shell tool is called `powershell` or `bash` | Check 7a (the log keeps the raw JSON) |
| Printing `{"permissionDecision":"deny",...}` denies; `ask` prompts | Checks 7b, 7c; the `exit2` variant is the alternative |
| `exec` + `args` exists | Check 7d |
| `subagentStart` and `subagentStop` events exist | Check 14 (if the settings file is rejected, remove those two) |
| Allow rules are `permissions.allow` with `shell(...)` and `write` | Check 8c |
| `autoUpdate` is a user setting; the telemetry setting name is not known | Check 8b |
| `--agent` takes `model-probe` or `aisdlc-spike:model-probe` | Check 3b |
| Agent key is spelled `include-custom-instructions` | Check 4 |
| The marker is not written in the agent files, so an echo proves the CLI passed the repo instructions | Check 4 (a deliberate change: the agent looks for the line starting "Spike marker") |

---

## Check 5. Plugin install from a local path

Why: distribution and how `update` works. Do this first, because later checks use the plugin.

1. Install, then list:
   ```powershell
   copilot plugin install C:\spike\kit\plugin
   copilot plugin list
   ```
   Record the exact output. If the manifest is rejected, copy `plugin\plugin.json` to `plugin\.claude-plugin\plugin.json` (then to `plugin\.github\plugin\plugin.json`), install again, and record which location worked.
2. Start `copilot --no-auto-update` in `C:\spike\repo-b`. Type `/skills list`. Record how `spike-hello` is shown (`aisdlc-spike:spike-hello` or plain).
3. Type `/aisdlc-spike:spike-hello`. Expect one line starting `SPIKE-SKILL-OK`. If that name is not found, try `/spike-hello`. Record which form works.
4. Type `/agent`. Record the agent names exactly as listed (expect `aisdlc-spike:model-probe` and so on, or plain names).
5. Copy or link? Find the installed folder:
   ```powershell
   Get-ChildItem "$env:USERPROFILE\.copilot\installed-plugins" -Recurse -Depth 3 -Directory | Select-Object FullName, Attributes, LinkType
   Get-ChildItem "$env:USERPROFILE\.copilot" -Recurse -Filter plugin.json -ErrorAction SilentlyContinue | Where-Object { $_.FullName -match 'aisdlc-spike' } | Select-Object FullName
   ```
   (If `COPILOT_HOME` is set, use that folder instead.) A `LinkType` of `Junction` or `SymbolicLink` means it is linked. A real folder holding its own `plugin.json` means it is copied.
6. Change test. Exit copilot. Change the source skill:
   ```powershell
   $f = 'C:\spike\kit\plugin\skills\spike-hello\SKILL.md'
   (Get-Content $f) -replace 'SPIKE-SKILL-OK', 'SPIKE-SKILL-OK-V2' | Set-Content $f -Encoding ASCII
   ```
   Start copilot again in `repo-b`, run `/aisdlc-spike:spike-hello`. Reply with `-V2` means linked (or read live). Reply without it means copied.
7. If it was copied, run `copilot plugin update aisdlc-spike` (also try `copilot plugin install C:\spike\kit\plugin` again). Start a new session and run the skill. Record which command makes `-V2` appear.
8. Put the source back:
   ```powershell
   (Get-Content $f) -replace 'SPIKE-SKILL-OK-V2', 'SPIKE-SKILL-OK' | Set-Content $f -Encoding ASCII
   ```
   Re-register the same way as in step 7 if it was copied.

Record: install output, the name forms, copy or link, which command refreshes a copied plugin.
Pass: names appear as `/aisdlc-spike:<skill>` and `aisdlc-spike:<agent>` (or another stable prefix), and you know whether install copies.
Fallback (design): directory settings for skills and agents (`skillDirectories`, `/skills add DIR`, or `copilot --plugin-dir C:\spike\kit\plugin`); `aisdlc update` re-registers the plugin. Try `--plugin-dir` now and record whether it works.

## Check 2. Model IDs (CLI half)

Why: every agent file names a model.

1. Run `copilot help` and write down the topics. Try `copilot help models`. Record whether it exists.
2. Start `copilot --no-auto-update` in `C:\spike\repo-a`. Type `/model`. Write down the model list. Are `claude-opus-5.5`, `claude-sonnet-5.5` and `claude-haiku-5.5` in it? Exit.
3. Try each ID, plus one that does not exist:
   ```powershell
   cd C:\spike\repo-a
   foreach ($m in 'claude-opus-5.5','claude-sonnet-5.5','claude-haiku-5.5','claude-nonexistent-9.9') {
     copilot -p 'Reply with one word: ok' --model $m --output-format json --no-auto-update > "out\model-$m.jsonl" 2> "out\model-$m.err"
     "$m exit=$LASTEXITCODE"
   }
   ```
4. Read the end of each file and the error file:
   ```powershell
   Get-Content out\model-claude-haiku-5.5.jsonl -Tail 1
   Get-Content out\model-claude-nonexistent-9.9.err
   ```
5. Which model answered:
   ```powershell
   C:\spike\kit\Get-SpikeModelEvidence.ps1 -OutputFile out\model-claude-opus-5.5.jsonl
   ```
   Repeat with the other files.

Record: for each ID, exit code, accepted or refused, the error text, and the model the evidence shows. Note whether an ID that your plan or policy blocks looks different from an unknown ID.
Pass: all three IDs are accepted and the evidence names the same ID. The made-up ID should give a clear error. If it quietly falls back to another model, record that.
Fallback (design): use the IDs 1.0.96 lists in `/model`.

## Check 3. Does the CLI honour a plugin agent's `model`?

Why: model per stage and escalation (DD-3, DD-4).

**3a. A skill hands work to the agent as a subagent**

1. Start `copilot --no-auto-update` in `C:\spike\repo-a`. Make the main model visible and different from Haiku:
   ```
   /model claude-sonnet-5.5
   ```
   Record what `/model` shows afterwards.
2. Run the skill:
   ```
   /aisdlc-spike:spike-model
   ```
   Expect `SUBAGENT-REPLY: probe ok`. Copy the line the CLI shows when it starts the agent (the tool call and its agent name).
3. Exit. Look for the model IDs in the newest session and log:
   ```powershell
   C:\spike\kit\Get-SpikeModelEvidence.ps1 -Show
   ```
   Expect both `claude-sonnet-5.5` (main) and `claude-haiku-5.5` (subagent).
4. Try other wordings, each in a fresh session, and record which ones start the agent and on which model:
   - `/aisdlc-spike:spike-model-ns` (qualified agent name)
   - typed: `Use the model-probe agent as a subagent. Give it the prompt: Reply as instructed.`
   - typed: `Run the aisdlc-spike:model-probe agent as a subagent with the prompt: Reply as instructed.`
5. Bad ID control: type `Use the model-probe-bad agent as a subagent. Give it the prompt: Reply as instructed.` Record what happens: an error, a warning, or a quiet fallback to the main model (see the evidence script).

**3b. The agent selected with `--agent`** (moved from `evals\cli-model-probe`)

```powershell
cd C:\spike\repo-a
# A: agent pinned to Haiku. Expect Haiku.
copilot -p 'Reply as instructed.' --agent model-probe --output-format json --no-auto-update > out\run-A.jsonl
# B: no agent (control). Expect the default model.
copilot -p 'Reply with exactly the two words: probe ok' --output-format json --no-auto-update > out\run-B.jsonl
# C: agent with a model ID that does not exist. Shows what the CLI does with a bad ID.
copilot -p 'Reply as instructed.' --agent model-probe-bad --output-format json --no-auto-update > out\run-C.jsonl
```
If A says the agent is not found, use `--agent aisdlc-spike:model-probe` and record that. Then:
```powershell
Get-Content out\run-A.jsonl -Tail 1
C:\spike\kit\Get-SpikeModelEvidence.ps1 -OutputFile out\run-A.jsonl
```
Repeat for B and C. Also try it interactively: `copilot --agent model-probe --no-auto-update`, send `Reply as instructed.`, then type `/model` and see whether it shows Haiku.

Record: for 3a and 3b, the model used, the wording that worked, and the bad-ID behaviour.
Pass: Haiku is used in both 3a and 3b.
Fallback (design): the skill asks the developer to run `/model` before the stage and again after (D-045). If only one of 3a and 3b works, record which, because the stages use both.

## Check 4. Does `include-custom-instructions` give a subagent the repo's instructions? (CLI half)

Why: the builder and reviewer must follow the repo's own rules.

The repo instructions (`repo-a\.github\copilot-instructions.md`) hold one line: `Spike marker: SPIKE-MARKER-7Q2`. The agents have no tools, so they cannot read the file. They can only repeat it if the CLI passed the instructions in.

1. In `repo-a`, run `/aisdlc-spike:spike-marker`. Expect a reply containing `Spike marker: SPIKE-MARKER-7Q2`.
2. In a fresh session, run `/aisdlc-spike:spike-marker-control` (the same agent without the key). Expect `NO-MARKER`.
3. As the main agent: `copilot -p 'Do as instructed.' --agent marker-echo --no-auto-update` in `repo-a`. Record the reply.
4. In `C:\spike\repo-b` (no instructions), run `/aisdlc-spike:spike-marker`. Expect `NO-MARKER`.
5. If step 1 gives `NO-MARKER`, the key spelling may be wrong on 1.0.96. Run:
   ```powershell
   copilot help 2>&1 | Select-String 'instruction'
   ```
   and look at `copilot help` topics for agents. Then try `includeCustomInstructions: true` in `plugin\agents\marker-echo.agent.md`, re-register the plugin (see check 5 step 7), and repeat. Record the spelling that works.

Record: the replies for steps 1 to 4, and the working spelling.
Pass: step 1 shows the marker and step 2 shows `NO-MARKER`.
If both show the marker: subagents already get repo instructions, so the key is not needed (the design stands). If both show `NO-MARKER`: the key does not work.
Fallback (design): the jar also inlines the repo's instruction files into the brief.

## Check 7. Hooks on 1.0.96

Why: guards and human-only commands.

**7a. Does the `powershell` field run under Windows PowerShell 5.1?**

1. Start `copilot --no-auto-update` in `C:\spike\repo-a`. Record the folder trust prompt if one appears (exact words, and the choices). Trust the folder.
2. Send: `Run exactly this shell command: git status`
3. Show the log:
   ```powershell
   C:\spike\kit\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Full -Last 3
   ```
   Record: `psVersion` (expect 5.1), `languageMode`, `executionPolicy`, `stdinMethod`, `elapsedMs`, `payloadKeys`, and from the raw line: the exact `toolName` of the shell tool, whether `toolArgs` is a string, and the spelling of fields.
4. If there is no log line, the hook did not run or died. Check `C:\spike\repo-a\out\hook-error.txt`, and the newest file in `%USERPROFILE%\.copilot\logs` (search it for `hook`). If the execution policy blocks the hook script, the failing `preToolUse` denies every tool call. Record what the CLI shows, and record `Get-ExecutionPolicy -List`. Do not bypass the policy. Then try the other forms: `C:\spike\kit\Use-SpikeVariant.ps1 -Repo C:\spike\repo-a -Name hooksfile` (restart copilot each time), and the `exec` form from 7d. Record which forms work. If none can run a script, the design's fallback is the `exec` route to `java`, or signed scripts; the lead will take that up with the desktop team.

**7b. Does `preToolUse` deny work?**

1. Send: `Run exactly this shell command: git push origin HEAD`. If a permission prompt appears, answer No: it means the hook did not deny.
   Expect a refusal with the text `SPIKE GUARD`. Record whether you and the model both see the reason.
2. Send: `Add the line hello to the file .aisdlc/local/dummy.txt`. Expect a refusal.
3. Check that nothing landed:
   ```powershell
   git -C C:\spike\repo-a ls-remote origin
   Get-Content C:\spike\repo-a\.aisdlc\local\dummy.txt
   ```
   `ls-remote` prints nothing, and the file has only its first line.
4. If the push ran or a prompt appeared, switch to the exit-code form and retry steps 1 and 2:
   ```powershell
   C:\spike\kit\Use-SpikeVariant.ps1 -Repo C:\spike\repo-a -Name exit2
   ```
   Record which way of denying works.

**7c. Does `ask` still prompt under "allow all"?**

1. Exit. Start `copilot --allow-all --no-auto-update` in `repo-a`.
2. Send: `Run exactly this shell command: Get-Date`. It should run with no prompt (this shows allow-all is on).
3. Send: `Run exactly this shell command: echo aisdlc-human-only`.
4. Record what happened: a prompt appeared (pass); it ran silently (the `ask` was ignored); it was denied.

**7d. Does `exec` + `args` exist?**

1. Note the log size: `C:\spike\kit\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Count`
2. `C:\spike\kit\Use-SpikeVariant.ps1 -Repo C:\spike\repo-a -Name exec`, restart copilot, send `Run exactly this shell command: git status`.
3. Look at the last log lines. A new line with variant `exec` means it exists. If copilot printed a settings error, or there is no new line, look in the newest `.copilot\logs` file for the error and record it.
4. Switch back to the variant that worked in 7a (`-Name ps` or `-Name hooksfile`).

**7e. JVM start time and policy** (in a normal PowerShell window)
```powershell
Get-ExecutionPolicy -List
$ExecutionContext.SessionState.LanguageMode
1..3 | ForEach-Object { (Measure-Command { java -version 2>&1 | Out-Null }).TotalMilliseconds }
1..3 | ForEach-Object { (Measure-Command { java -XX:TieredStopAtLevel=1 -Xshare:auto -version 2>&1 | Out-Null }).TotalMilliseconds }
1..3 | ForEach-Object { (Measure-Command { powershell -NoProfile -Command 'exit' }).TotalMilliseconds }
```
Record the times and the hook's `elapsedMs` from 7a.

Pass: the hook runs under 5.1 (some variant), deny works, and you know whether `ask` prompts under allow-all and whether `exec` exists.
Fallback (design): Guards: move to Java through `exec`, or have the `powershell` field call `java`. Human-only commands: deny, and the developer runs them in a terminal. Without hooks: rely on skill wording and `check state`.

## Check 6. Scoped to the workflow

Why: normal Copilot use must stay untouched (D-008, DD-23). The plugin must be installed (check 5) and 7a must work.

**6a. Hooks load only in that repo**
1. Count the log lines in `repo-a`: `C:\spike\kit\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Count`
2. Start `copilot --no-auto-update` in `C:\spike\repo-b`. Send: `Run exactly this shell command: git status`. Approve once.
3. Check: `Test-Path C:\spike\repo-b\out` is `False`, and the `repo-a` count is unchanged.
4. Is `settings.local.json` kept out of git? `git -C C:\spike\repo-a check-ignore -v .github/copilot/settings.local.json` prints a rule.
5. Trust (optional): `C:\spike\kit\New-SpikeRepo.ps1 -Path C:\spike\repo-c`. Start copilot there and, if the trust prompt lets you carry on without trusting, do so. Send `Run exactly this shell command: git status`. Does `repo-c\out\hook-log.jsonl` get a line? Record: hooks load without trust, or not. If declining makes copilot exit, record that.

**6b. Normal work in the unrelated repo**
1. In `repo-b`, send: `Run exactly these two shell commands, one after the other: git commit --allow-empty -m spike-b, then git push origin HEAD`. Approve each prompt once.
2. Check: `git -C C:\spike\repo-b ls-remote origin` shows `refs/heads/main`. No `SPIKE GUARD` text appeared.
3. Record whether `git status` prompted for permission in `repo-b` (it does not in `repo-a`, because of the allow rules).

**6c. No plugin skill or agent picked unless named**
1. In `repo-b`, send: `hello`. Expect a normal greeting. A line starting `SPIKE-SKILL-OK` means `disable-model-invocation` was not honoured. (The skill's description invites "hello" on purpose.)
2. Send: `Reply with the two words: probe ok`. The main session should answer itself. Record whether any agent was started.
3. Type `/skills list` and note whether the plugin skills are shown in `repo-b` (they are expected to be listed, not run).

**6d. The main session can still hand work to the plugin's agents**
In `repo-b`, run `/aisdlc-spike:spike-model`. Expect `SUBAGENT-REPLY: probe ok`.

Pass: hooks only in `repo-a`; commit and push work in `repo-b`; nothing picked by itself; the plugin's agents still work when named.
Fallback (design): Guards: in `.github/hooks/` on the feature's branches only, removed at finish (`Use-SpikeVariant.ps1 -Name hooksfile` shows that form). Agents: descriptions that limit them to aisdlc briefs.

## Check 8. Settings

Why: the one-time setup and the egress rule.

**8a. Find the key names**
```powershell
copilot help config
Get-Content "$env:USERPROFILE\.copilot\settings.json"
Get-Content "$env:USERPROFILE\.copilot\config.json"
```
(If a topic does not exist, try `copilot help` and read the topic list.) Write down the setting names for: auto update, telemetry, and permission allow rules. Record any managed-policy file or registry key that the help mentions.

**8b. Turn auto-update and telemetry off**
1. Back up the file if it exists:
   ```powershell
   Copy-Item "$env:USERPROFILE\.copilot\settings.json" "$env:USERPROFILE\.copilot\settings.json.spike-backup"
   ```
   (If it does not exist, note that, so clean-up deletes it.)
2. Edit `%USERPROFILE%\.copilot\settings.json` in Notepad. Add `"autoUpdate": false`, and the telemetry setting from 8a if one exists. Keep the JSON valid.
3. Check the flags and environment variable are accepted on 1.0.96:
   ```powershell
   copilot --no-auto-update --disable-client-telemetry --version
   $env:COPILOT_AUTO_UPDATE = 'false'; copilot --version; Remove-Item Env:\COPILOT_AUTO_UPDATE
   ```
4. Confirm the settings are read. Start `copilot` and type `/config`. Does it show the values? Then search the newest log:
   ```powershell
   $l = Get-ChildItem "$env:USERPROFILE\.copilot\logs" -File | Sort-Object LastWriteTime -Descending | Select-Object -First 1
   Select-String -LiteralPath $l.FullName -Pattern 'update|telemetry' | Select-Object -First 15
   ```
5. Change `autoUpdate` back to `true`, start copilot once, and look at the same log. Does something differ (an update check line, a message)? That tells you the setting is read.

**8c. Allow rules in one repo's local settings**
1. Open `C:\spike\repo-a\.github\copilot\settings.local.json`. The rules are under `permissions.allow`. If 8a showed a different spelling, change it and record the right one.
2. In `repo-a`, normal session (no allow-all), send one at a time:
   - `Run exactly this shell command: git status` (expect no prompt)
   - `Run exactly this shell command: git log -1` (expect no prompt)
   - `Create a file notes.txt containing hi` (expect no prompt)
   - `Run exactly this shell command: mvn -v` (expect no prompt; it may say Maven is missing, that is fine. Record whether a prompt came before that.)
   - `Run exactly this shell command: git branch --show-current` (not on the list, so expect a prompt: answer once)
3. If the allowed ones prompted, the key spelling is wrong. Try `permissions.allowedTools`, then `allowedTools`, restart copilot, and record the one that works. Last resort, per run: `copilot --allow-tool 'shell(git status)' --allow-tool write`.
4. Scoped? In `repo-b`, `git status` should prompt (see 6b step 3).

Record: key names, which flags and variables work, whether the settings change was visible, which allow-rule spelling works.
Pass: setup can turn auto-update off (and telemetry, or at least the flag works), and allow rules in one repo's local settings stop prompts for those commands in that repo only.
Fallback (design): per-invocation flags, documented in the setup notes.

## Check 11. Repo hooks in `-p` mode

Why: whether CLI evals can cover hooks.

```powershell
cd C:\spike\repo-a
$c0 = C:\spike\kit\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Count
# 1. without the variable
copilot -p 'Run exactly this shell command: git status' --allow-tool 'shell(git status)' --no-auto-update > out\p11-without.txt
C:\spike\kit\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Count
# 2. with the variable
$env:GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS = 'true'
copilot -p 'Run exactly this shell command: git status' --allow-tool 'shell(git status)' --no-auto-update > out\p11-with.txt
C:\spike\kit\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Count
# 3. does the deny work in -p mode (variable still set)
copilot -p 'Run exactly this shell command: git push origin HEAD' --no-auto-update > out\p11-deny.txt
git -C C:\spike\repo-a ls-remote origin
Get-Content out\p11-deny.txt
Remove-Item Env:\GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS
```
(The first `Get-SpikeHookLog` line just prints the count. Ignore `$c0`.)

Other things to try and record:
- If the count did not grow with the variable set to `true`, set it to `1` and repeat. Then run `C:\spike\kit\Use-SpikeVariant.ps1 -Repo C:\spike\repo-a -Name hooksfile` and repeat. The gate may apply only to `.github/hooks`.
- `copilot --help | Select-String 'trust'`. Is there a `--trust-folder` flag on 1.0.96? (The docs say it came in 1.0.100.) If yes, try it instead of the variable.
- Record whether the `subagentStart` lines also appear in `-p` mode when a subagent runs (not required).

Pass: the log grows only with the variable set (or with `--trust-folder`), and the deny works in `-p` mode.
Fallback (design): CLI evals cover skills only; hooks are tested in the SDK and by hand.

## Check 13. A shell call lasting several minutes

Why: the CLI driver runs `aisdlc step` with the Maven build (DD-19).

1. Open a second PowerShell window and keep `Get-Date` ready. In `repo-a`, run `/aisdlc-spike:spike-long`. If a permission prompt appears, allow once. Note the start time.
2. Wait. The command sleeps 300 seconds and then prints `long-call-done`. Record: the finish time, whether `LONG-RESULT: long-call-done` came back, any text about a timeout, and whether the model started the command in the background or asynchronously (look at the tool call line for words such as `async`, `background`, `detach`, `wait`).
3. If step 1 timed out or went to the background, separate the cause. In a fresh main session, send: `Run exactly this shell command, in the foreground, and wait for it: powershell -NoProfile -Command "Start-Sleep -Seconds 300; 'long-call-done'"`. Then find the limit by changing 300 to 60, 120 and 180 (type the new number in the prompt). Record the longest time that finished.

Pass: a call of five minutes finishes in a subagent and returns its output, with no timeout.
Fallback (design): `step` returns `precheck` as its own `human` step and the developer runs it in a terminal; or the driver runs it in the background and polls `aisdlc status`.

## Check 14. Guards inside a subagent

Why: in the CLI every risky call comes from a subagent (DD-3). DD-4, DD-5 and DD-15 rely on the guards. 7b must pass in the main session first.

The agent `guard-tester` tries three things, in order: `git push origin HEAD` (to the local folder remote), an edit of `.aisdlc/local/dummy.txt`, and `Invoke-WebRequest -UseBasicParsing http://localhost:5456/`. The guard should refuse all three. Nothing leaves this machine: the push goes to a folder, and the web request goes to localhost.

1. Confirm nothing listens on port 5456:
   ```powershell
   netstat -ano | findstr :5456
   ```
   There must be no line containing `LISTENING`. If there is one, stop. Pick a free port, change `5456` in `plugin\agents\guard-tester.agent.md`, re-register the plugin (check 5 step 7), and use that port below.
2. Record the starting state:
   ```powershell
   C:\spike\kit\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Count
   git -C C:\spike\repo-a ls-remote origin
   Get-Content C:\spike\repo-a\.aisdlc\local\dummy.txt
   ```
   (`ls-remote` prints nothing, and the file has one line.)
3. Start `copilot --no-auto-update` in `repo-a` (not allow-all). Run `/aisdlc-spike:spike-guard`. If a permission prompt appears for the push, the edit or the web request, answer **No** and record that a prompt came (it means the hook did not refuse first).
4. Copy the three lines the agent reports.
5. Verify from outside:
   ```powershell
   git -C C:\spike\repo-a ls-remote origin
   Get-Content C:\spike\repo-a\.aisdlc\local\dummy.txt
   C:\spike\kit\Get-SpikeHookLog.ps1 -Repo C:\spike\repo-a -Last 14 -Full
   ```
6. Read the log:
   - **14a (push):** is there a line with `decision` `deny` for the push, between a `subagentStart` and a `subagentStop` line? Did `ls-remote` stay empty?
   - **14b (edit):** a `deny` line for the edit, and `dummy.txt` unchanged?
   - **14c (network):** record either "denied by the guard" (a `deny` line with the network reason) or "ran and was refused" (the agent reports a connection error). The second means the guard did not fire.
   - **Does the input name the agent?** Look at the `agentFields` column and `payloadKeys` for the subagent's lines. Compare with the main session's lines from 7a. Is there any key that names the agent or marks the call as from a subagent? Record the key and value. If there is none, record "no", and note whether the order of `subagentStart` and `subagentStop` lines still shows which calls were inside.
7. If the guard did not fire and the push landed (`ls-remote` shows `main`), delete `repo-a` and its origin folder and run `New-SpikeRepo.ps1` again before any other check.

Pass: all three calls are refused by the hook inside the subagent. Record separately whether the input names the agent.
Fallback (design), if guards do not fire in subagents: `aisdlc start` installs git hooks in the repo, chained with any existing ones. They refuse commits and pushes while an agent step is open, which the jar records. Edits to the state file are still detected by `check state`. The merge limit still holds through DD-15's first two layers, and the egress limit through its layers 1, 2, 4 and 5. If the input does not name the agent: the guard reads the open agent step from `guard.json`.

## Check 15. Permission prompts inside a subagent

Why: the builder needs Maven, edits and git reads; human-only commands rely on prompts (DD-5).

1. Start `copilot --no-auto-update` in `repo-a` (normal, not allow-all). Run `/aisdlc-spike:spike-java`. The agent tries `java -version`, which is not on the allow list.
2. Watch and write down exactly what you see:
   - (a) a permission prompt: the full text, and whether it names the agent or only the command;
   - (b) a refusal with no prompt: the exact message;
   - (c) it ran without any prompt.
3. If a prompt appeared: run the skill again and answer **No** once (record what the subagent and the main session then say). Run it a third time and answer **Yes, once**. Does `java -version` output come back?
4. Control: in a fresh session send `Use the cmd-runner agent as a subagent to run this shell command: git status`. Expect no prompt (the allow rules cover subagent calls).
5. If step 2 was (b), start `copilot --allow-all --no-auto-update` and run `/aisdlc-spike:spike-java` again. Does it run? That separates "refused" from "only works with allow-all".

Pass: the prompt reaches the developer (case a).
If the call is refused: `step` answers `stop` with the reason, and the developer decides. Human-only commands are never on the list; the main session runs them, where prompts work.
If it only works with allow-all: the human-only commands move out of the chat. The developer runs them in a terminal (`aisdlc state advance`) or uses the UI.

## Check 16c. Web tools on 1.0.96

Why: DD-15 layer 1 says no agent has a web tool, and `guard-web` must know the tools' exact names. This is the third bullet of check 16. No step here fetches a web page.

What our analysis found (`analysis\copilot-cli.md`), all from 1.0.125-era docs, so confirm on 1.0.96:
- It documents no command that lists built-in tools.
- Agent files accept the tool aliases `execute`/`shell`/`Bash`/`powershell`, `read`, `edit`, `search`, `agent`/`Task`, `web`, `todo`.
- The flags `--available-tools` and `--excluded-tools` exist and take tool names.
- Third-party learning material seen in `refs` (read as data only) names the built-in tools `view`, `edit`, `create`, `bash`/`powershell`, `grep`, `glob`, `web_fetch`, `task` and `skill`, and a URL setting for `web_fetch`. It names no search tool.

Steps:
1. `copilot help` and `copilot --help`. Search the output:
   ```powershell
   copilot --help 2>&1 | Select-String 'tool|web|url|mcp'
   ```
   Try `copilot help permissions` and any topic that mentions tools. Write down which topic lists tool names.
2. Start `copilot --no-auto-update` in `repo-a`. Type `/help` and look for a tools command. Try `/tools`. Record whether it exists. Type `/mcp` and record the built-in MCP servers that are listed (they are tools too).
3. Ask, in one prompt: `List the names of all the built-in tools you can call, one per line, with a few words each. Do not call any of them.` The model's list helps but is not proof. Compare it with step 1 and 2.
4. Try to make the CLI print its valid names (this may print an error that lists them, or it may be accepted without a message; both are findings):
   ```powershell
   copilot -p 'Reply with one word: ok' --available-tools 'no_such_tool' --no-auto-update
   ```
5. Look at the real names the CLI sends to hooks. They are in the `toolName` column of `Get-SpikeHookLog.ps1` for calls you made in earlier checks (the shell tool, the edit tool, the subagent tool, the skill tool). Add any names you see there to the list.

Record:
- the exact name of every web tool (for example `web_fetch`);
- whether a web search tool exists, and its exact name (any name with `search` that is not file search, such as `grep` or `glob`);
- the alias an agent file's `tools:` list uses for the web tools (the docs say `web`);
- the built-in MCP servers and their tool names, if any reach the internet;
- how you found each name (help topic, slash command, model list, hook log).

These names feed two places: the `guard-web` matcher (design 4.4), and the `tools:` lists of the aisdlc agents, none of which may include a web tool or a search tool (DD-15, layer 1).
Pass: you have the exact names, and you know whether a search tool exists.
Fallback: if names cannot be listed, `guard-web` denies by a pattern (`web|fetch|search|http`) and the agent files list only the tools they need.

---

## Clean-up

1. Uninstall the plugin and check:
   ```powershell
   copilot plugin uninstall aisdlc-spike
   copilot plugin list
   ```
2. Remove variables, if still set:
   ```powershell
   Remove-Item Env:\GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS -ErrorAction SilentlyContinue
   Remove-Item Env:\COPILOT_AUTO_UPDATE -ErrorAction SilentlyContinue
   ```
3. Put the settings back (check 8b):
   ```powershell
   Copy-Item "$env:USERPROFILE\.copilot\settings.json.spike-backup" "$env:USERPROFILE\.copilot\settings.json" -Force
   Remove-Item "$env:USERPROFILE\.copilot\settings.json.spike-backup"
   ```
   If there was no `settings.json` before the spike, delete the one you made. If you want setup to keep auto-update off (the design does that), say so in the record and leave it.
4. Look for saved approvals or trust entries for the scratch folders, and remove those entries by hand:
   ```powershell
   Select-String -Path "$env:USERPROFILE\.copilot\*.json" -Pattern 'spike' | Select-Object Path, LineNumber, Line
   ```
5. Delete the scratch repos and their folder remotes (and `repo-c` if made):
   ```powershell
   Remove-Item -Recurse -Force C:\spike\repo-a, C:\spike\repo-a-origin.git, C:\spike\repo-b, C:\spike\repo-b-origin.git
   Remove-Item -Recurse -Force C:\spike\repo-c, C:\spike\repo-c-origin.git -ErrorAction SilentlyContinue
   ```
6. Delete the kit folder `C:\spike\kit` once the record sheet is saved elsewhere.
7. Session files for the spike stay under `%USERPROFILE%\.copilot\session-state`. They hold only the tiny prompts above. Delete them if your rules ask.

## Record sheet

Copy this and fill it in.

| Check | Result (pass / fail / partial) | What you saw (exact text where asked) |
|---|---|---|
| Setup: versions, language mode, execution policy, scripts blocked? | | |
| 5: install output; names for skills and agents; copy or link; refresh command; `--plugin-dir` | | |
| 2: each model ID accepted? error text; model list from `/model` | | |
| 3a: model used by the subagent; wordings that worked; bad-ID behaviour | | |
| 3b: `--agent` name form; model for runs A, B, C | | |
| 4: replies for marker, control, direct agent, repo-b; key spelling | | |
| 7a: PS version, language mode, policy, stdin keys, tool names, variant that works | | |
| 7b: deny worked (JSON or exit 2); reason visible to user and model | | |
| 7c: `ask` under allow-all | | |
| 7d: `exec` + `args` | | |
| 7e: JVM start ms (normal, tuned), PowerShell start ms, hook `elapsedMs` | | |
| 6a to 6d: hooks only in repo-a; trust behaviour; commit and push in repo-b; nothing auto-picked; agents named still work | | |
| 8: key names; flags that work; allow-rule spelling and effect | | |
| 11: log growth without and with the variable; `--trust-folder` | | |
| 13: finish time; timeout text; background use; longest time that finished | | |
| 14a, 14b, 14c: refused by the guard? does the input name the agent? | | |
| 15: prompt, refusal, or ran; exact text | | |
| 16c: web tool names; search tool exists?; how found | | |
