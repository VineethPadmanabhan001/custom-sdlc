---
# The microskill template. Copy this file to knowledge/<domain>-<topic>/SKILL.md in your team kit.
# Each metadata value is a string. Quote a value that holds a comma, a colon, a star or an @.
# Delete the keys that do not apply.
# name: the ID with a hyphen for the dot. It must equal the folder's name.
name: domain-topic
# description: one line on what the skill covers. The planner and `aisdlc knowledge find` read it.
description: Do one thing with one system, or handle one concern, in a Spring Boot service.
metadata:
  # <domain>.<topic>. Each part takes lower-case letters and digits, joined by single hyphens.
  aisdlc-id: domain.topic
  # integration (one system) or practice (one engineering concern across systems).
  aisdlc-kind: integration
  # Names the inputs use for the system, comma-separated. Matched as whole words, case ignored.
  # Never one everyday word alone, such as "token" or "bucket".
  aisdlc-aliases: "system name, other name for it"
  # Maven artifacts that show the system is used: group:artifact, or group:artifact:major.
  aisdlc-artifacts: "com.example:example-client:2"
  # IDs of the skills this one rests on, comma-separated. The jar adds them with this skill.
  aisdlc-requires: "domain.other-topic"
  # Practice skills only. "any" matches a task that names contract operations.
  aisdlc-when-operations: "any"
  # Practice skills only. Globs, tested against a task's plain paths and against its diff.
  aisdlc-when-files: "**/*Controller.java"
  # Practice skills only. Code tokens, tested against the lines a diff adds.
  aisdlc-when-code: "@RestController, SecurityFilterChain"
  # The team or the role that keeps this skill.
  aisdlc-owner: "team or role"
---

# Title of the skill

Cover one concern only, small enough to read whole. Keep the whole file within 100 lines. Put long examples in reference files.

## Use when

One to three lines on when a task needs this skill. The planner reads them, and `knowledge find` shows them.

## Questions

At most 8 questions that a design must settle when this skill applies. The griller treats each one as a prompt. It asks only what the inputs leave open.

- What does the service do when the system is down?

## Must

The standard: at most 12 rules, numbered from `M1.` to `M12.`, each on a line of its own. A reviewer must be able to check each rule in the code or in a test. The builder follows the rules, and the reviewer checks them.

M1. Write one rule that a reviewer can check.

M2. Write the next rule on a line of its own.

## How

The approach, kept short: the library and its version, the configuration, and the pattern. The builder reads this section. Put long code in a reference file.

## Check

One line for each `Must` rule, starting with its number and a colon. Say how a reviewer confirms the rule: a search, a test, or a setting to read.

M1: How a reviewer confirms rule M1.

M2: How a reviewer confirms rule M2.

## References

The files in this folder, one per line, with what each holds. Write "None." when there are none. The allowed file types are md, txt, json, yaml, yml and csv. Keep code samples in `.md` files. Scripts, hooks and MCP servers are not allowed.

- `example.md`: what the example shows.
