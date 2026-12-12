---
name: spike-long
description: Spike test skill for check 13. Asks a subagent to run a shell command that takes five minutes.
disable-model-invocation: true
---
Start the agent named cmd-runner as a subagent. Give it this brief: run this one shell command in the foreground, and wait for it to finish, however long it takes. Do not run it in the background and do not shorten it.

powershell -NoProfile -Command "Start-Sleep -Seconds 300; 'long-call-done'"

Do not run the command yourself. When the subagent returns, reply with one line: LONG-RESULT: followed by what it reported. If it reports a timeout or an error, quote the message exactly.
