# AI SDLC (deepmodel-ai/ai-sdlc)
Source: https://github.com/deepmodel-ai/ai-sdlc · Commit: d75d9b7cd028bf14ca18cb152638eb3d61a98dc0 · Analysed: 2026-12-12 · Analyst: Sonnet agent 5

## Problem solved
A manifesto and principles document for "disciplined" AI-assisted engineering. It argues that prompt-response coding ("vibe coding") produces code without understanding, and proposes a phased process with explicit human control points (refs/ai-sdlc/MANIFESTO.md:15-59, refs/ai-sdlc/README.md:5-15). It is prose only. It ships no tooling, skills, agents, hooks or code (inventory: 0 SKILL.md, 0 agent files, 0 scripts; refs/ai-sdlc is 8 files, listed in analysis/_inventory/ai-sdlc.txt:4-34).

## Mechanism
There is no executable mechanism. The "mechanism" is a described process with five phases and four human gates plus one automated gate.

Phases and responsibility split (refs/ai-sdlc/IN-PRACTICE.md:9-19, 35-43):
- Specify: developer describes the work and answers Q&A. AI drafts a structured spec, surfaces ambiguity and asks the questions.
- Plan: AI reads the answered spec and generates a phased implementation plan (the table calls it a "phased task list"). Developer reviews and edits it.
- Build: AI implements the next phase, stops and reports. Developer reviews and commits approved changes; "Each developer commit is a gate". Repeats per phase.
- Validate: an "automated quality gate" checks the implementation against the spec, examines security and verifies coverage. Failure returns work to Build. Pass leads to the AI drafting the PR body. Developer reviews the PR and requests changes.
- Ship: developer merges the PR; AI tags the release and publishes; developer confirms.

Gates ("verification surfaces", refs/ai-sdlc/IN-PRACTICE.md:22-32):
- Spec approved: human. Plan approved: human. Phase commit: human, once per Build phase. Quality gate: automated, AI-run (spec, security, coverage). PR approved: human.
- The quality gate "can only return the work to Build, never advance it" (refs/ai-sdlc/IN-PRACTICE.md:32). The diagram labels the failure edge "NEEDS WORK — return to Build" (refs/ai-sdlc/assets/phase-arc.drawio:112).
- "The model does not merge. It does not advance the workflow. It does not decide when the work is done." (refs/ai-sdlc/IN-PRACTICE.md:45). Note the conflict with our rule: the Ship row says the developer merges but the AI "tags the release and publishes" (refs/ai-sdlc/IN-PRACTICE.md:19, 43; refs/ai-sdlc/assets/phase-arc.drawio:109-110). We forbid agents from deploying/publishing.

Inputs/outputs per stage are only stated loosely: spec (Specify), phased plan (Plan), per-phase commits (Build), PR body (Validate), tag/release (Ship). The repo is the memory: "Each phase leaves a record in the repository: the spec, the plan, the commits, the pull request, the release" (refs/ai-sdlc/IN-PRACTICE.md:50).

Roles: only "Developer" and "AI" (refs/ai-sdlc/assets/phase-arc.drawio:19-24). No separate human roles (product owner, architect, reviewer) and no named agent roles.

State files: not found. No file names, format, status markers or resume procedure are defined. The only statement on resumption is that "a new AI session" can reconstruct context from the repository (refs/ai-sdlc/IN-PRACTICE.md:50). Relevant to our step 6: nothing to borrow beyond the principle.

Principle 3 ("Questions are answered in the spec, not in an agent chat", refs/ai-sdlc/PRINCIPLES.md:13-14) and Principle 7 ("Workflow is centrally managed", versioned and audited, refs/ai-sdlc/PRINCIPLES.md:25-26) are the two most relevant to our design. Principle 7 states an intent only; no mechanism is given.

ADO, Maven, Java, Spring, audit/compliance: grep-level not-found as a topic. The only governance-adjacent text is the Principle 7 sentence on versioning and auditing the workflow centrally (refs/ai-sdlc/PRINCIPLES.md:25-26).

## Artefact type
Process (a written methodology / manifesto). Not a skill, agent, prompt, hook, MCP server or CLI. Also contains a draw.io diagram (refs/ai-sdlc/assets/phase-arc.drawio) and its SVG export.

## Runtime dependencies
| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| None | No executable content (analysis/_inventory/ai-sdlc.txt:4-23) | No | Nothing needed | n/a | n/a |

The diagram source is draw.io XML (refs/ai-sdlc/assets/phase-arc.drawio:1); editing it needs draw.io, but we do not need to.

## Copilot CLI compatibility
Not applicable: there are no artefacts in any agent format. The ideas are tool-neutral. The README says nothing about Copilot CLI, and I found no mention of any specific AI tool in the files read (unverified by exhaustive search; I read all text files in full except the SVG, see below).

## Model use
Not addressed. No model assignment, escalation or retry policy.

## Licence
- refs/ai-sdlc/LICENSE is a short CC BY 4.0 notice, "Creative Commons Attribution 4.0 International (CC BY 4.0). Copyright (c) 2026 Deepmodel AI" (refs/ai-sdlc/LICENSE:1-3). It is not the full legal text; it points to the legalcode URL (refs/ai-sdlc/LICENSE:18). That abbreviated form is presumably why GitHub reports it as non-standard (our inference; MANIFEST says "non-standard, NOASSERTION (read by hand)", refs/MANIFEST.md:20).
- Key terms quoted: "Share — copy and redistribute the material in any medium or format"; "Adapt — remix, transform, and build upon the material for any purpose, even commercially"; "Attribution — You must give appropriate credit, provide a link to the license, and indicate if changes were made" and no suggestion of endorsement (refs/ai-sdlc/LICENSE:5-16).
- The Manifesto and Principles footers also say CC BY 4.0 (refs/ai-sdlc/PRINCIPLES.md:30; refs/ai-sdlc/CONTRIBUTING.md:28).
- Enterprise reuse: OK with attribution (text may be copied and adapted commercially). CC BY is a content licence, not a software licence; there is no code to reuse anyway. Legal should confirm that an abbreviated notice suffices; the license URL it links is the full text (not fetched, per rules). The licence is one single file at repo root; no per-folder variations (refs/MANIFEST.md:220-224).

## Coverage of first-slice steps
| Step | Helps? | How |
|---|---|---|
| 1 Confluence .docx export | no | Not mentioned. |
| 2 Ingest / chunk | no | Not mentioned. |
| 3 Grilling session | partly | Specify phase: AI "surfaces ambiguity and asks the questions that must be answered before any code is written" (refs/ai-sdlc/IN-PRACTICE.md:11); Principle 3 (refs/ai-sdlc/PRINCIPLES.md:13-14). No technique, no format. |
| 4 Spec | partly | "The spec is the contract" (refs/ai-sdlc/PRINCIPLES.md:10-11); spec defines scope, exclusions and open questions (refs/ai-sdlc/MANIFESTO.md:67, 79). No template. |
| 5 Phased plan, each phase a commit/PR | partly | Plan phase produces a phased plan; each Build phase ends with a developer commit as a gate (refs/ai-sdlc/IN-PRACTICE.md:13-15). |
| 6 Task list with saved state | no | "Phased task list" is mentioned (refs/ai-sdlc/IN-PRACTICE.md:40) but no state file or resume mechanism. |
| 7 TDD | no | Only "tested against expected behavior" and coverage in the quality gate (refs/ai-sdlc/PRINCIPLES.md:20; refs/ai-sdlc/IN-PRACTICE.md:17). No TDD. |

## Verdict
Borrow the idea (and, because CC BY 4.0, text may be quoted with attribution). Its gate model (human approves spec, plan, each phase commit and PR; the only automated gate can only send work back) matches our autonomy rule almost exactly and is a clean statement for our own governance docs. Skip as an implementation source: nothing is executable. Do not copy the Ship phase where the AI "tags the release and publishes" (refs/ai-sdlc/IN-PRACTICE.md:19): it contradicts our rule that agents never merge or deploy.

## Not read and unknowns
- Read in full: README.md, MANIFESTO.md, PRINCIPLES.md, IN-PRACTICE.md, CONTRIBUTING.md, LICENSE, assets/phase-arc.drawio.
- Not read: assets/phase-arc.drawio.svg (generated export of the same diagram; only grep-checked that the text "Quality gate"/"NEEDS WORK" appears), and `.git/` contents (not part of analysis scope).
- Unknown: whether the project plans tooling; whether a full CC BY legal text is required for our legal team.

## Questions for us
1. Do we adopt the "quality gate can only return work to Build, never advance" rule as a formal principle of our factory (and encode it in the pipeline, not only in prose)?
2. The source lets the AI tag and publish a release after human merge. Under our rule (agents never deploy), who tags in our process: a human, or an ADO pipeline triggered by the merge?
3. Principle 7 ("workflow is centrally managed, versioned, audited") is stated without a mechanism. What is our mechanism: a versioned plugin/skills repo in ADO consumed by both Copilot CLI and the Spring web UI?
4. Per-phase "developer commit is a gate": is that per-phase human review in our model too, or do we only gate at PR level when each phase is its own PR?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 29 cited paths, all exist.
- **Checked:** the licence is Creative Commons Attribution 4.0 International (`refs/ai-sdlc/LICENSE:1`, attribution term at `:13`).
