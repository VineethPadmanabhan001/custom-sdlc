# Inventory of reference repos

Generated 2026-12-12 19:02 by the inventory script (Step 2), from the files checked out in `refs/` (excluding `.git`). Each repo name links to its path list, two-level tree and SKILL.md frontmatter. Exact counts by file name and path; nothing was opened except SKILL.md frontmatter.

Matching rules: a file can fall in more than one category (for example `agents/foo.md` and a `.py` file under `hooks/`). "Agent files" includes every file under any `agents/` folder. "Hook configs" includes every file under any `hooks/` folder. Script categories count loose files, so they show runtime dependencies that manifests alone miss.

## Agent artefacts

| Repo | Files | SKILL.md | Agent files | *.prompt.md | *.instructions.md | AGENTS/CLAUDE/copilot-instructions.md |
|---|---:|---:|---:|---:|---:|---:|
| [awesome-copilot](_inventory/awesome-copilot.txt) | 4451 | 493 | 232 | 0 | 197 | 10 |
| [addyosmani-agent-skills](_inventory/addyosmani-agent-skills.txt) | 290 | 26 | 5 | 0 | 0 | 3 |
| [poteto-skills](_inventory/poteto-skills.txt) | 486 | 21 | 0 | 5 | 0 | 1 |
| [cursor-plugins](_inventory/cursor-plugins.txt) | 646 | 63 | 2 | 0 | 0 | 0 |
| [context-mode](_inventory/context-mode.txt) | 881 | 13 | 0 | 0 | 0 | 0 |
| [context7](_inventory/context7.txt) | 665 | 10 | 5 | 0 | 0 | 2 |
| [plannotator](_inventory/plannotator.txt) | 10260 | 25 | 102 | 0 | 0 | 4 |
| [anthropic-skills](_inventory/anthropic-skills.txt) | 469 | 20 | 3 | 0 | 0 | 0 |
| [obsidian-skills](_inventory/obsidian-skills.txt) | 29 | 7 | 0 | 0 | 0 | 0 |
| [superpowers](_inventory/superpowers.txt) | 239 | 15 | 0 | 0 | 0 | 1 |
| [aiworkspace](_inventory/aiworkspace.txt) | 94 | 4 | 0 | 0 | 0 | 4 |
| [spec-gate](_inventory/spec-gate.txt) | 121 | 4 | 11 | 0 | 0 | 1 |
| [ai-sdlc](_inventory/ai-sdlc.txt) | 8 | 0 | 0 | 0 | 0 | 0 |
| [spec-kit](_inventory/spec-kit.txt) | 1100 | 2 | 0 | 0 | 0 | 2 |
| [kiro](_inventory/kiro.txt) | 59 | 0 | 0 | 0 | 0 | 0 |
| [aictrl-skills](_inventory/aictrl-skills.txt) | 212 | 17 | 0 | 0 | 0 | 1 |
| [ai-native-sdlc](_inventory/ai-native-sdlc.txt) | 54 | 8 | 4 | 0 | 0 | 1 |
| [copilot-sdk](_inventory/copilot-sdk.txt) | 5898 | 0 | 0 | 0 | 0 | 3 |
| [copilot-sdk-java](_inventory/copilot-sdk-java.txt) | 31 | 1 | 0 | 1 | 0 | 0 |
| **Total** | **25993** | **729** | **364** | **6** | **197** | **33** |

## Configuration and stack markers

| Repo | Hook configs | MCP configs | Plugin manifests | package.json | Python manifests | pom.xml / Gradle | *.java | Dockerfile |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| [awesome-copilot](_inventory/awesome-copilot.txt) | 33 | 7 | 116 | 35 | 5 | 0 | 8 | 4 |
| [addyosmani-agent-skills](_inventory/addyosmani-agent-skills.txt) | 9 | 0 | 4 | 2 | 0 | 0 | 0 | 0 |
| [poteto-skills](_inventory/poteto-skills.txt) | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| [cursor-plugins](_inventory/cursor-plugins.txt) | 0 | 0 | 2 | 2 | 0 | 0 | 1 | 0 |
| [context-mode](_inventory/context-mode.txt) | 22 | 2 | 7 | 2 | 0 | 0 | 0 | 0 |
| [context7](_inventory/context7.txt) | 0 | 6 | 8 | 9 | 0 | 0 | 0 | 1 |
| [plannotator](_inventory/plannotator.txt) | 322 | 1 | 6 | 54 | 0 | 0 | 0 | 1 |
| [anthropic-skills](_inventory/anthropic-skills.txt) | 0 | 0 | 1 | 0 | 2 | 0 | 0 | 0 |
| [obsidian-skills](_inventory/obsidian-skills.txt) | 0 | 0 | 6 | 0 | 0 | 0 | 0 | 0 |
| [superpowers](_inventory/superpowers.txt) | 6 | 0 | 8 | 2 | 0 | 0 | 0 | 0 |
| [aiworkspace](_inventory/aiworkspace.txt) | 0 | 4 | 0 | 1 | 0 | 0 | 0 | 0 |
| [spec-gate](_inventory/spec-gate.txt) | 1 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| [ai-sdlc](_inventory/ai-sdlc.txt) | 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| [spec-kit](_inventory/spec-kit.txt) | 5 | 0 | 0 | 0 | 1 | 0 | 0 | 0 |
| [kiro](_inventory/kiro.txt) | 0 | 0 | 0 | 1 | 0 | 0 | 0 | 0 |
| [aictrl-skills](_inventory/aictrl-skills.txt) | 0 | 1 | 3 | 2 | 0 | 0 | 0 | 0 |
| [ai-native-sdlc](_inventory/ai-native-sdlc.txt) | 9 | 0 | 3 | 0 | 0 | 0 | 0 | 0 |
| [copilot-sdk](_inventory/copilot-sdk.txt) | 10 | 0 | 0 | 3 | 1 | 3 | 4309 | 0 |
| [copilot-sdk-java](_inventory/copilot-sdk-java.txt) | 0 | 0 | 0 | 0 | 0 | 1 | 0 | 0 |
| **Total** | **417** | **21** | **164** | **113** | **9** | **4** | **4318** | **6** |

## Scripts and binaries

| Repo | .sh/.bash | .ps1/.psm1/.psd1 | .bat/.cmd | .py | JS/TS | Binaries |
|---|---:|---:|---:|---:|---:|---:|
| [awesome-copilot](_inventory/awesome-copilot.txt) | 22 | 18 | 0 | 73 | 687 | 0 |
| [addyosmani-agent-skills](_inventory/addyosmani-agent-skills.txt) | 9 | 0 | 0 | 7 | 44 | 0 |
| [poteto-skills](_inventory/poteto-skills.txt) | 11 | 0 | 0 | 99 | 0 | 0 |
| [cursor-plugins](_inventory/cursor-plugins.txt) | 2 | 0 | 0 | 0 | 90 | 0 |
| [context-mode](_inventory/context-mode.txt) | 0 | 0 | 0 | 1 | 331 | 0 |
| [context7](_inventory/context7.txt) | 0 | 0 | 0 | 0 | 233 | 0 |
| [plannotator](_inventory/plannotator.txt) | 45 | 3 | 1 | 15 | 8665 | 0 |
| [anthropic-skills](_inventory/anthropic-skills.txt) | 2 | 0 | 0 | 74 | 4 | 0 |
| [obsidian-skills](_inventory/obsidian-skills.txt) | 2 | 0 | 0 | 0 | 0 | 0 |
| [superpowers](_inventory/superpowers.txt) | 54 | 0 | 1 | 6 | 19 | 0 |
| [aiworkspace](_inventory/aiworkspace.txt) | 1 | 2 | 0 | 0 | 38 | 0 |
| [spec-gate](_inventory/spec-gate.txt) | 8 | 0 | 0 | 2 | 0 | 0 |
| [ai-sdlc](_inventory/ai-sdlc.txt) | 0 | 0 | 0 | 0 | 0 | 0 |
| [spec-kit](_inventory/spec-kit.txt) | 13 | 12 | 0 | 735 | 6 | 0 |
| [kiro](_inventory/kiro.txt) | 2 | 0 | 0 | 0 | 24 | 0 |
| [aictrl-skills](_inventory/aictrl-skills.txt) | 3 | 0 | 0 | 3 | 54 | 0 |
| [ai-native-sdlc](_inventory/ai-native-sdlc.txt) | 8 | 0 | 0 | 0 | 0 | 0 |
| [copilot-sdk](_inventory/copilot-sdk.txt) | 5 | 0 | 1 | 160 | 119 | 0 |
| [copilot-sdk-java](_inventory/copilot-sdk-java.txt) | 0 | 0 | 0 | 0 | 2 | 0 |
| **Total** | **187** | **35** | **3** | **1175** | **10316** | **0** |

