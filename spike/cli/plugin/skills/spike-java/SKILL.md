---
name: spike-java
description: Spike test skill for check 15. Asks a subagent to run java -version, which is not on the allow list.
disable-model-invocation: true
---
Start the agent named cmd-runner as a subagent. Give it this brief: run this one shell command and report its output.

java -version

Do not run the command yourself. When the subagent returns, reply with one line: JAVA-RESULT: followed by what it reported. If it was refused or not allowed, quote the message exactly.
