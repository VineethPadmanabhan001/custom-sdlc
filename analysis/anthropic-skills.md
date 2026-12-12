# Anthropic Agent Skills (anthropics/skills)
Source: https://github.com/anthropics/skills · Commit: c82f95bc9d46711013adb11f692bcd915f559ce0 · Analysed: 2026-12-12 · Analyst: Sonnet agent 3

Reference convention: `refs/anthropic-skills/<path>:<line>`. Where I cite only a header line or a count, I say so. Statements marked "unverified" were not checked against a file.

## Problem solved
The repo is Anthropic's showcase of the Agent Skills format: folders of instructions, scripts and resources that an agent loads on demand (refs/anthropic-skills/README.md:6, :18). It contains 19 skills plus a template (20 SKILL.md files, inventory). The four document skills (`docx`, `pdf`, `pptx`, `xlsx`) are described as the skills that "power Claude's document capabilities", published "as a reference for more complex skills that are actively used in a production AI application" (refs/anthropic-skills/README.md:20). `skill-creator` is a meta-skill for writing a skill, testing it against a no-skill baseline and tuning its description (refs/anthropic-skills/skills/skill-creator/SKILL.md:8-28). The README disclaims production use: "provided for demonstration and educational purposes only" (refs/anthropic-skills/README.md:24).

## Mechanism
**Layout of a skill** (refs/anthropic-skills/skills/skill-creator/SKILL.md:75-84):
```
skill-name/
  SKILL.md              required: YAML frontmatter + Markdown body
  scripts/              executable code, run without being read into context
  references/           docs loaded when needed
  assets/               templates, fonts, icons used in output
  agents/               (skill-creator only) prompts for grader / comparator / analyzer
  LICENSE.txt           per skill folder (18 of the 19 skill folders; none in doc-coauthoring)
```
Repo level: `.claude-plugin/marketplace.json` groups skills into plugins `document-skills` (xlsx, docx, pptx, pdf), `example-skills` (12 skills), `claude-api`, `academy-guide`, `discernment-nudge` (refs/anthropic-skills/.claude-plugin/marketplace.json:11-72). `spec/agent-skills-spec.md` only points to https://agentskills.io/specification (refs/anthropic-skills/spec/agent-skills-spec.md:3). `template/SKILL.md` is a 6-line stub.

**SKILL.md conventions actually used.** The README says only `name` and `description` are required (refs/anthropic-skills/README.md:86-88). Across the 20 files, my grep for `name|description|license|allowed-tools|metadata|compatibility|model|argument-hint|version|tools|context|agent|hooks` found only `name`, `description` and `license: Complete terms in LICENSE.txt`. The `license` line is present in 17 files and absent from `skill-creator`, `doc-coauthoring` and `template`. `quick_validate.py` additionally allows `allowed-tools`, `metadata` and `compatibility` (refs/anthropic-skills/skills/skill-creator/scripts/quick_validate.py:42) but no shipped skill uses them. Validator rules: name kebab-case, at most 64 characters (:65-71); description at most 1024 characters, no `<` or `>` (:80-84); compatibility at most 500 characters (:91). Descriptions carry the trigger: skill-creator says "All 'when to use' info goes here, not in the body" and advises "pushy" descriptions to counter under-triggering (refs/anthropic-skills/skills/skill-creator/SKILL.md:67). Long descriptions use YAML block scalars (refs/anthropic-skills/skills/academy-guide/SKILL.md:3, refs/anthropic-skills/skills/claude-api/SKILL.md:3).

**Progressive disclosure.** Stated as three levels: metadata always in context (~100 words), SKILL.md body when triggered ("<500 lines ideal"), bundled resources as needed (refs/anthropic-skills/skills/skill-creator/SKILL.md:88-91). Rules: stay under 500 lines and add a hierarchy level with "clear pointers" as you approach it (:96); say when to read each reference (:97); add a table of contents to references over 300 lines (:98); split by variant, for example `references/aws.md`, `gcp.md`, `azure.md` (:100-109). Observed practice, body line counts (grep count of lines): template 6, internal-comms 32, theme-factory 59, brand-guidelines 73, docx 92, xlsx 104, canvas-design 130, pdf 314, doc-coauthoring 375, skill-creator 485, claude-api 640 (the only one over 500). Pointer styles vary: `pdf` names `REFERENCE.md` and `FORMS.md` in prose (refs/anthropic-skills/skills/pdf/SKILL.md:11, :311-314); `mcp-builder` uses Markdown links into `./reference/` (refs/anthropic-skills/skills/mcp-builder/SKILL.md:58, :71, :76, :166); `internal-comms` lists `examples/*.md` per message type (refs/anthropic-skills/skills/internal-comms/SKILL.md:23-26). Folder name is `references/` in skill-creator and `reference/` in mcp-builder, so no single convention.

### SKILL.md conventions compared across the four repos (details in each repo's file)
| | anthropic-skills | obsidian-skills | poteto-skills | aictrl-skills |
|---|---|---|---|---|
| Frontmatter fields used | name, description; license in 17 of 20 | name, description | name, description (first-party); upstream snapshots add `disable-model-invocation` | name, description |
| Trigger text in description | yes, often long and "pushy" | yes (one exception, defuddle) | yes, includes `/<name>` | yes, "Use when ..." plus quoted user phrases; validator enforces `Use when ` |
| Body size (lines) | 6 to 640; guideline "<500" | 43 to 601 | 30 to 95; word budget ratchet | 28 to 288 |
| Reference folder name | `references/` (skill-creator), `reference/` (mcp-builder), `REFERENCE.md` (pdf) | `references/` | `references/` | `reference/` |
| Scripts | Python/Node/bash in `scripts/` | none (tools are external CLIs) | stdlib Python/bash, used as gates | Node `.cjs/.mjs`, 3 Python |
| Skill-level licence | LICENSE.txt per folder (18 of 19) | one MIT file at root and plugin | none | one MIT file at root |
| Skill-level tests/evals | skill-creator's loop (no shipped eval sets in this checkout: Glob for `**/evals*` found no file or folder) | none | `scripts/verify.sh`, run-examples | `evals/*.eval.md` + `node --test` |

### The docx skill (refs/anthropic-skills/skills/docx/)
What it does: create, edit and read Word files. The body is a 92-line decision table (refs/anthropic-skills/skills/docx/SKILL.md:11-15):

| Task | Approach given in SKILL.md |
|---|---|
| Create | write a Node script using the npm `docx` library (:13, :19-34 lists footguns: page size, table widths, list numbering, heading styles) |
| Edit | unzip, edit `word/document.xml`, rezip (:14, :53-60) |
| **Read** | `pandoc -t markdown file.docx` (:15) |

Reading is therefore delegated entirely to pandoc. The skill has no reader of its own: no code that turns paragraphs, lists, tables, images or comments into text. A grep of SKILL.md for image/media/footnote found only docx-js creation notes (:25-28), so image extraction on read is not covered. I found no table-to-Markdown logic anywhere in the skill's scripts.

Scripts (all Python) and what they do:
- `scripts/merge_runs.py`: coalesces adjacent runs with identical formatting and strips rsid and proofErr markers, because "a phrase you can see in the document often doesn't exist as a contiguous string in the XML" (refs/anthropic-skills/skills/docx/SKILL.md:62; refs/anthropic-skills/skills/docx/scripts/merge_runs.py:1-18). Works on `word/document.xml` only (merge_runs.py:18). Never merges across two different `<w:ins>`/`<w:del>` wrappers (merge_runs.py:15-16). Uses `defusedxml` (merge_runs.py:33).
- `scripts/accept_changes.py`: accepts all tracked changes by running LibreOffice headless with an injected Basic macro `.uno:AcceptAllTrackedChanges` (refs/anthropic-skills/skills/docx/scripts/accept_changes.py:1-2, :19-33, :58-65). The SKILL.md notes that both this and `pandoc --track-changes=accept` can leave an emptied paragraph behind (refs/anthropic-skills/skills/docx/SKILL.md:66-73).
- `scripts/comment.py`: writes comments only (six cross-linked parts: comments.xml, commentsExtended, commentsIds, commentsExtensible, relationships, content types; refs/anthropic-skills/skills/docx/SKILL.md:77-88). Templates in `scripts/templates/*.xml`. It does not read comments.
- `scripts/office/validate.py` plus `validators/{base,docx,pptx,redlining}.py`: XSD validation (via `lxml`, refs/anthropic-skills/skills/docx/scripts/office/validators/base.py:12) against schemas vendored under `scripts/office/schemas/` (ISO/IEC 29500-4:2016, ECMA OPC, Microsoft wml-2010/2012/2018 and others, per the Glob listing). `redlining.py` detects edits made without `<w:ins>/<w:del>`; it compares body, headers, footers, footnotes and endnotes and does not check comments (refs/anthropic-skills/skills/docx/scripts/office/validators/redlining.py:10-15).
- `scripts/office/soffice.py`: wrapper to run LibreOffice in sandboxes; `scripts/office/helpers/__init__.py` has `safe_extract` which rejects symlink entries and path escapes in a zip (refs/anthropic-skills/skills/docx/scripts/office/helpers/__init__.py:85-95). The SKILL.md repeats the advice "docx from external parties is untrusted" (refs/anthropic-skills/skills/docx/SKILL.md:54).
- Helper files `pptx_chart.py`, `pptx_slide.py`, `pptx_theme.py` and `validators/pptx.py` sit inside the docx folder; the same `office/` tree is duplicated under `pptx/` and `xlsx/` (inventory path list).

Facts the skill teaches that a POI port must handle (all from refs/anthropic-skills/skills/docx/SKILL.md): text is split over many `<w:r>` runs (:62); tracked changes are `<w:ins>`/`<w:del>` with `w:id`, `w:author`, `w:date`, deleted text sits in `<w:delText>` not `<w:t>` (:64); a deleted paragraph mark means "merge this paragraph into the next" (:64, :68); legacy `.doc` must be converted first (:51); comments need anchors `commentRangeStart/End` and `commentReference` or they are not visible (:88).

### The skill-creator skill and its evals (refs/anthropic-skills/skills/skill-creator/)
Files: SKILL.md (485 lines), `agents/{grader,comparator,analyzer}.md`, `references/schemas.md`, `scripts/{run_eval,run_loop,improve_description,aggregate_benchmark,generate_report,package_skill,quick_validate,utils}.py`, `eval-viewer/{generate_review.py,viewer.html}`, `assets/eval_review.html`, `LICENSE.txt`.

How it tests that a skill improves results (two separate loops):

1. **Output-quality loop** (refs/anthropic-skills/skills/skill-creator/SKILL.md:163-290).
   - Test cases are saved to `evals/evals.json`: `{skill_name, evals:[{id, prompt, expected_output, files}]}` (:145-159); the full schema adds a list of verifiable statements (refs/anthropic-skills/skills/skill-creator/references/schemas.md:7-35). Naming is inconsistent: schemas.md:20 and grader.md:15 call them `expectations`, SKILL.md:161 and :190-197 call them `assertions`.
   - For each case, spawn two subagents in the same turn: one with the skill, one baseline (no skill for a new skill; a snapshot of the old skill when improving) (:169-186). Outputs go to `<skill>-workspace/iteration-N/eval-ID/{with_skill|without_skill|old_skill}/outputs/` (:167, :180).
   - Token and time are captured from the subagent completion notification into `timing.json` ("the only opportunity to capture this data", :209-219).
   - Grading: a grader agent reads transcript and outputs and writes `grading.json` with `expectations[{text, passed, evidence}]`, `summary`, `claims`, `eval_feedback` (refs/anthropic-skills/skills/skill-creator/agents/grader.md:106-184; schemas.md:90-150). Burden of proof is on the assertion; superficial compliance fails (grader.md:85-99). The grader also critiques weak assertions (grader.md:9, :68-79). Programmatically checkable assertions should be scripted (SKILL.md:225).
   - Aggregation: `aggregate_benchmark.py` reads `grading.json` files and produces mean, stddev, min, max per configuration plus a delta, e.g. `"pass_rate": "+0.50"` (refs/anthropic-skills/skills/skill-creator/scripts/aggregate_benchmark.py:1-35, :45-60; schemas.md:261-277). `configuration` must be exactly `with_skill` or `without_skill` (schemas.md:297). An analyst pass looks for non-discriminating assertions, flaky evals and time/token trade-offs (SKILL.md:234; agents/analyzer.md:187-262).
   - Human review: `eval-viewer/generate_review.py` serves an HTML viewer with an Outputs tab (feedback box per case) and a Benchmark tab; `--static <path>` writes a standalone file for headless use (SKILL.md:236-251, :253-265). Feedback returns as `feedback.json` (:269-280). Then edit the skill and rerun into `iteration-N+1` (:308-321).
   - Optional blind A/B: comparator agent judges two outputs without knowing which skill made them, then analyzer explains why (SKILL.md:325-329; agents/comparator.md:1-9).
2. **Trigger-accuracy loop** (description optimisation; SKILL.md:333-404). 20 queries labelled `should_trigger` true/false (:339-346); split 60/40 train/held-out, stratified (refs/anthropic-skills/skills/skill-creator/scripts/run_loop.py:24-44; SKILL.md:394); each query run 3 times (run_eval.py:266); a model proposes a new description from failures (improve_description.py:50-69); up to 5 iterations; best description chosen by held-out score (SKILL.md:394). Trigger detection: write a temporary command file under `.claude/commands/`, run `claude -p <query> --output-format stream-json --verbose --include-partial-messages`, and watch the stream for a `tool_use` of `Skill` or `Read` naming that file (refs/anthropic-skills/skills/skill-creator/scripts/run_eval.py:45-48, :70-78, :133-141, :157-168).

Skill-creator also documents degraded modes: without subagents (claude.ai) no baselines or benchmarks are run (SKILL.md:420-434); description optimisation "requires the `claude` CLI tool (specifically `claude -p`) which is only available in Claude Code" (:432).

### Other skills touched
- `doc-coauthoring` (375 lines, no licence file, no `license:` line): three stages: context gathering with 5-10 clarifying questions (refs/anthropic-skills/skills/doc-coauthoring/SKILL.md:28-102), section-by-section brainstorm / curate / draft / refine using `str_replace` edits to a Markdown file (:104-221), and "reader testing" where a fresh sub-agent with only the document answers predicted reader questions to expose gaps (:242-286). Relevant to our steps 3-4.
- `claude-api/shared/evals/eval-hillclimb.md`: a guide for hill-climbing an app against a fixed eval; requires per-case transcript, model, usage and grade, and recomputing headline numbers from raw results (refs/anthropic-skills/skills/claude-api/shared/evals/eval-hillclimb.md:23, :37). I read only lines 1-40.

## Artefact type
Skill (SKILL.md folders) with bundled scripts; agent prompts (`skills/skill-creator/agents/*.md`, used as subagent briefs, not as a registered agent format); plugin marketplace manifest. The eval tooling is a CLI-style set of Python scripts driving `claude -p`.

## Runtime dependencies
Only the two scoped skills are tabulated. "Covered?" = already provided by Copilot CLI, ADO, Maven or the pipelines.

| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered? |
|---|---|---|---|---|---|
| pandoc | docx → Markdown read path (refs/anthropic-skills/skills/docx/SKILL.md:15, :92) | Yes (binary) | Java reader on Apache POI (see below) | M | No |
| LibreOffice `soffice` | accept tracked changes, render to PDF (refs/anthropic-skills/skills/docx/scripts/accept_changes.py:58-65; SKILL.md:42) | Yes (binary) | Not needed for ingest: handle `w:ins`/`w:del` ourselves in the reader (accept or flag) | S-M | No |
| Python 3 + `defusedxml`, `lxml` | merge_runs, comment, validators (refs/anthropic-skills/skills/docx/scripts/merge_runs.py:33; validators/base.py:12) | Yes | Run-merge and safe XML parsing in Java (JDK StAX/DOM with external entities disabled); XSD validation via `javax.xml.validation` only if we ever write .docx | S | No (JDK covers XML) |
| npm `docx` (Node) | create Word files (refs/anthropic-skills/skills/docx/SKILL.md:13, :21) | Yes | Not needed for first slice (we read, not write). If we later generate .docx: POI XWPF | M | No |
| poppler `pdftoppm` | render pages to images for visual check (refs/anthropic-skills/skills/docx/SKILL.md:40-45) | Yes | Skip | - | No |
| `zip` CLI | repack docx (refs/anthropic-skills/skills/docx/SKILL.md:57) | Yes | `java.util.zip` | S | JDK |
| Python 3 + PyYAML | `quick_validate.py` (refs/anthropic-skills/skills/skill-creator/scripts/quick_validate.py:9) | Yes | SnakeYAML (already in Spring Boot) or a small PowerShell/Java check of the same rules | S | Partly (Maven dependency) |
| `claude` CLI (`claude -p`, stream-json) | run trigger evals and improve descriptions (refs/anthropic-skills/skills/skill-creator/scripts/run_eval.py:70-78; improve_description.py:26) | Yes (different vendor CLI) | Harness that runs Copilot CLI non-interactively, or Copilot SDK (Java) sessions, and reads tool-use events to detect which skill was read. Flags and event format: unverified against Copilot CLI docs | M-L | Partly (Copilot CLI/SDK is the executor; the harness is ours) |
| Subagent spawning with token/duration notifications | with-skill vs baseline runs (refs/anthropic-skills/skills/skill-creator/SKILL.md:169-219) | Yes (host feature) | Our harness runs N sessions per case and records tokens/time itself | M | Unverified for Copilot CLI |
| Python `http.server` + `webbrowser`, `viewer.html` | review viewer (refs/anthropic-skills/skills/skill-creator/eval-viewer/generate_review.py:22-27, :461) | Yes | Render grading/benchmark JSON in our Spring MVC UI, or emit a static HTML file | S-M | No |
| Python `select.select` on subprocess pipes, `ProcessPoolExecutor` | parallel trigger runs (refs/anthropic-skills/skills/skill-creator/scripts/run_eval.py:108, :198) | Yes | Java `ProcessBuilder` + virtual threads / `ExecutorService` | S | JDK |
| Python stats (math) | mean/stddev/delta (refs/anthropic-skills/skills/skill-creator/scripts/aggregate_benchmark.py:45-60) | Yes | ~50 lines Java or PowerShell | S | JDK |

### What a Java/Apache POI port would need for step 2 (docx → Markdown → chunks)
The skill gives us no reader to port; it gives OOXML knowledge and test ideas. Needed capabilities, with what the skill offers and what we must build. Statements about POI API coverage are my own knowledge, not from refs: unverified.

| Need | From the skill (ref) | To build in Java |
|---|---|---|
| Open package safely | `safe_extract` rejects symlinks and `..` (refs/anthropic-skills/skills/docx/scripts/office/helpers/__init__.py:85-95); external .docx are untrusted (SKILL.md:54) | Read via POI `XWPFDocument` or `java.util.zip` with zip-slip and size limits; no extraction to disk needed |
| Headings, paragraphs | none (pandoc does it) | Map paragraph style ids (Heading1..n, Title) to `#` levels; custom styles need outline level (hint at SKILL.md:32 for docx-js, same OOXML concept) |
| Lists | none for reading; creation notes say real lists use numbering definitions (SKILL.md:27) | Resolve `numPr` (numId, ilvl) and the numbering part to bullet vs ordered and depth |
| Tables | none for reading | Cell grid to GFM tables; decide fallback for merged cells and nested tables |
| Images | none for reading | Extract `word/media/*` to an assets folder, emit `![alt](path)`; keep alt text and caption; decide whether the model should see them |
| Comments | comment part layout only, six files (SKILL.md:77-88); no reader | Parse `word/comments.xml` plus `commentRangeStart/End` anchors; output as footnote-style notes tied to the anchored text; include author and date; threads need `commentsExtended.xml` |
| Tracked changes | `<w:ins>/<w:del>`, `<w:delText>`, paragraph-mark deletion semantics (SKILL.md:64, :68); LibreOffice/pandoc leave empty paragraphs (SKILL.md:66-73) | Policy decision: accept all, or render both ("~~old~~ new") with author/date so grilling can see disputes. Implement paragraph-mark merge ourselves |
| Fragmented runs | `merge_runs.py` logic (merge identical `rPr`, never across ins/del wrappers; honour `xml:space`) (refs/anthropic-skills/skills/docx/scripts/merge_runs.py:1-24) | Same idea when concatenating runs so inline code/bold spans are not split |
| Footnotes, headers, footers | redlining validator treats them as separate parts (refs/anthropic-skills/skills/docx/scripts/office/validators/redlining.py:10-13) | Decide whether to include; footnotes usually yes |
| Chunking | none | Split on heading hierarchy with a token budget, keep heading path and source anchors in each chunk; ours to design |
| Input format check | legacy `.doc` must be converted (SKILL.md:51) | Detect non-OOXML input (e.g. HTML or old binary saved as .docx) and fail clearly. Whether Confluence's Word export is true OOXML for us: unverified, check with a sample |

Effort estimate for a competent single developer: reader with headings, lists, tables, images, comments, tracked changes and tests: M. Chunker: S. Not from refs; an estimate.

### What an equivalent of skill-creator's eval loop needs in Java/PowerShell
- Eval file format: JSON or Markdown with prompt, input files, expectations (copy the shape of refs/anthropic-skills/skills/skill-creator/references/schemas.md:7-35 conceptually). S.
- Runner: for each case run with-skill and baseline, capture outputs, tokens, duration. Needs a way to run Copilot non-interactively and to attach or detach a skill per run. Unverified against Copilot CLI docs. M.
- Grader: an agent definition (Markdown) plus deterministic checks as Java/PowerShell scripts; port `grader.md` ideas (evidence required, critique weak assertions). S-M.
- Aggregator: mean/stddev/delta (aggregate_benchmark.py:45-60). S.
- Viewer: Spring MVC page over `benchmark.json` and `grading.json`. S-M.
- Trigger/description tuning: heavy (20 queries x 3 runs x up to 5 iterations, SKILL.md:394) and tied to Claude Code's stream events (run_eval.py:133-168). L; probably defer.
- Validator for SKILL.md frontmatter (rules at quick_validate.py:42-91), reusable as a pipeline gate. S.

## Copilot CLI compatibility
Format: Agent Skills folder with `SKILL.md`, `name`, `description` (refs/anthropic-skills/README.md:1, :65-90). This repo documents Claude Code, Claude.ai and the Claude API only (refs/anthropic-skills/README.md:31-61); I found no Copilot CLI instructions in it. A different repo (obsidian-skills) states the same specification works with GitHub Copilot and says to copy skill folders to `~/.copilot/skills/` (refs/obsidian-skills/README.md:3, :85); that is a third-party claim. Verdict: the SKILL.md format itself is probably loadable (unverified against Copilot CLI docs). Anything that calls Python, pandoc, soffice, `claude -p` or `.claude/commands/` does not work on our machines and would be replaced. `plugin marketplace` files (`.claude-plugin/marketplace.json`) are Claude Code specific. The `agents/*.md` files in skill-creator are plain prompts read by the main agent (refs/anthropic-skills/skills/skill-creator/SKILL.md:459-465), not an agent-registration format, so they carry over as text.

## Model use
No per-step model assignment in the skills. skill-creator lets the user choose the executor model for trigger evals (`--model` default is the user's configured model; refs/anthropic-skills/skills/skill-creator/scripts/run_eval.py:268) and requires a model for description improvement, advising "the model ID from your system prompt" so tests match what the user experiences (refs/anthropic-skills/skills/skill-creator/SKILL.md:390; run_loop.py:255). The benchmark schema has `executor_model` and `analyzer_model: "most-capable-model"` (refs/anthropic-skills/skills/skill-creator/references/schemas.md:228-229), suggesting a stronger model for analysis, but nothing enforces it. No escalation after failure. For our "where can Haiku be trusted" question, the with-skill vs baseline benchmark per model is exactly the measurement needed, but the repo provides no results on it.

## Licence
Read the actual file in each folder (rule 7). Findings:

- **Root**: no LICENSE file (MANIFEST). The README states: "Many skills in this repo are open source (Apache 2.0). ... [docx, pdf, pptx, xlsx] ... are also open source (Apache 2.0)" (refs/anthropic-skills/README.md:20).
- **`skills/docx/LICENSE.txt`** (202 lines): the unmodified Apache License 2.0 text (refs/anthropic-skills/skills/docx/LICENSE.txt:2-3). It names no copyright holder: the appendix is left as the template `Copyright [yyyy] [name of copyright owner]` (:190), unlike 13 other folders which read `Copyright 2026 Anthropic, PBC.` at line 190 (grep). SKILL.md says `license: Complete terms in LICENSE.txt` (refs/anthropic-skills/skills/docx/SKILL.md:4).
  - Key terms (quoted): grant of "a perpetual, worldwide, non-exclusive, no-charge, royalty-free, irrevocable copyright license to reproduce, prepare Derivative Works of, publicly display, publicly perform, sublicense, and distribute the Work" (:67-72). Redistribution conditions: give recipients a copy of the licence (:95-96); "cause any modified files to carry prominent notices stating that You changed the files" (:98-99); retain copyright, patent, trademark and attribution notices (:101-105); propagate any NOTICE file (:107-122) (no NOTICE file exists in the docx folder or the repo per MANIFEST). Patent licence terminates if you sue over the Work (:83-88). "This License does not grant permission to use the trade names, trademarks, service marks, or product names of the Licensor" (:139-142). Provided "AS IS" (:144-152).
  - **Plain answer: enterprise reuse of the docx skill's text and code is allowed**, including internal commercial use and modification, subject to the conditions above (keep the licence text, mark changes, keep notices, no trademark use). This is my reading of the file, not legal advice; have your counsel confirm.
  - Practical limits: (a) the Python/Node code does not run on our machines, so reuse would be of ideas and the OOXML notes; (b) a Java reader written from the OOXML specification and POI documentation without copying their code is not a derivative work of this skill; if we port code or text, the Apache conditions apply to that part; (c) the vendored XSDs (ISO/IEC 29500, ECMA, Microsoft) carry no licence header (grep for copyright/licence in the schemas folder found nothing) and are not listed in THIRD_PARTY_NOTICES.md, so their own terms are unverified: do not copy them without a separate check; (d) README.md:24 disclaims production suitability ("demonstration and educational purposes only").
- **`skills/skill-creator/LICENSE.txt`**: Apache 2.0 with `Copyright 2026 Anthropic, PBC.` (line 190 per grep; header lines :2-3). Same reuse position as docx. Note SKILL.md has no `license:` field (refs/anthropic-skills/skills/skill-creator/SKILL.md:1-4).
- **Other folders with a LICENSE.txt**, all Apache 2.0 (header lines 2-3 read for each by grep; I did not diff each file against the standard text):
  - Appendix filled with `Copyright 2026 Anthropic, PBC.`: academy-guide, algorithmic-art, brand-guidelines, canvas-design, claude-api, discernment-nudge, internal-comms, mcp-builder, skill-creator, slack-gif-creator, theme-factory, web-artifacts-builder, webapp-testing.
  - Appendix left as template (same as docx; 202 lines, no "Anthropic" string): pdf, pptx, xlsx.
  - `frontend-design/LICENSE.txt`: 177 lines, ends at "END OF TERMS AND CONDITIONS" (refs/anthropic-skills/skills/frontend-design/LICENSE.txt:177) with no appendix; still Apache 2.0 text.
- **No licence file in the folder**: `skills/doc-coauthoring/` (1 file), `template/`, `spec/`. The README's "Many skills ... (Apache 2.0)" does not say which; treat `doc-coauthoring` as **ideas only, no copied text** until Anthropic's intent is clear. Its absence of a `license:` line supports caution.
- **Third-party notices** (refs/anthropic-skills/THIRD_PARTY_NOTICES.md:3): BSD-2 for imageio (:7-13), **GPL v3 for FFmpeg 7.0.2** (:27-31), HPND for Pillow (:287-291), SIL OFL for many fonts (:303-359). Which skill folder bundles or depends on which is not stated there; the GPL entry matters only if we redistribute that skill's dependencies (slack-gif-creator has `requirements.txt`; link not verified).

## Coverage of first-slice steps
| Step | Helps? | How (refs) |
|---|---|---|
| 1 Confluence export to .docx | no | The skill assumes you already hold a .docx |
| 2 Ingest docx → Markdown, chunk | partly | Read = `pandoc` only (refs/anthropic-skills/skills/docx/SKILL.md:15). Useful as a checklist of OOXML pitfalls: run fragmentation, tracked changes, comments (SKILL.md:62-88). No chunking, no image/comment reading |
| 3 Grilling | partly | `doc-coauthoring` stage 1: 5-10 clarifying questions, shorthand answers, exit when edge cases can be asked without basics (refs/anthropic-skills/skills/doc-coauthoring/SKILL.md:88-97) |
| 4 Spec | partly | `doc-coauthoring` stage 2 section-by-section drafting plus stage 3 fresh-reader sub-agent test (:104-221, :242-286). Not spec-specific; no acceptance-criteria template |
| 5 Phased plan | no | Not found |
| 6 Task list with saved state | no | Not found. skill-creator keeps iteration directories and `history.json` for its own loop (refs/anthropic-skills/skills/skill-creator/references/schemas.md:39-72), a pattern for resumable state, not a task list |
| 7 TDD | no (for code) | skill-creator is TDD-like for skills themselves: write evals, run baseline, improve (refs/anthropic-skills/skills/skill-creator/SKILL.md:10-20) |

## Verdict
| Item | Verdict | Reason |
|---|---|---|
| docx skill (code) | skip | Python/Node/pandoc/LibreOffice stack; reading is just pandoc. Apache 2.0 would permit reuse, but nothing is runnable for us |
| docx skill (knowledge) | borrow the idea | The OOXML pitfall list (runs, tracked changes, comments, legacy .doc, untrusted zip) is a good requirements list for our Java reader and its tests |
| skill-creator (method) | adapt | With-skill vs baseline per case, assertions with evidence, mean/stddev/delta, held-out split. Rebuild in Java/PowerShell inside our harness; this is how we would learn where Haiku is safe |
| skill-creator (scripts) | skip | Bound to `claude -p`, Claude Code stream events, `.claude/commands/`, Python, browser server |
| skill-creator `agents/grader.md` | adapt | Grader rubric text is Apache 2.0 and portable as a prompt |
| doc-coauthoring | borrow the idea | Staged grilling and reader-test sub-agent fit steps 3-4; no licence file, so rewrite in our words |
| pdf, pptx, xlsx, mcp-builder, frontend-design, canvas-design, etc. | skip | Out of slice; not analysed beyond headers |
| SKILL.md conventions | adopt | Two-field frontmatter, trigger in description, body under ~500 lines, `scripts/` `references/` `assets/` folders |

## Not read and unknowns
Not read: bodies of pdf, pptx, xlsx, mcp-builder, slack-gif-creator, theme-factory, webapp-testing, web-artifacts-builder, algorithmic-art, canvas-design (83 files), brand-guidelines, frontend-design, internal-comms (beyond lines 23-26), academy-guide, discernment-nudge, and nearly all of `claude-api/` (117 files; only eval-hillclimb.md:1-40 and a grep). In skill-creator I did not read `eval-viewer/generate_review.py` bodies (imports only), `viewer.html`, `eval_review.html`, `generate_report.py`, `package_skill.py`, `utils.py`, the rest of `run_loop.py` after line 180, `improve_description.py` after line 70, `comparator.md` after line 40, or `analyzer.md` bodies (headings only). In docx I did not read `soffice.py`, `validate.py`, `validators/base.py` and `docx.py` bodies, `comment.py` beyond its imports and header, the XML templates, or the XSDs. Licence texts: I read docx and the tail of frontend-design in full; for the other 16 I read header lines and line counts via grep only. Unknowns: whether Copilot CLI loads these skills unchanged; whether Anthropic intends `doc-coauthoring` to be Apache 2.0; which skill depends on FFmpeg (GPL); provenance and licence of the vendored XSDs; how Confluence's Word export is structured (not in refs).

## Questions for us
1. Do we want skill evals (with-skill vs baseline, N runs, mean/stddev) as a gate for our own skills? If yes, who owns the harness, and does it run on Copilot CLI sessions or via the Java Copilot SDK so one definition serves both surfaces?
2. For tracked changes and comments in design docs: should ingest accept changes, keep both versions, or surface disputed text as input to the grilling step? This decides the shape of the Markdown we emit.
3. Is a sample Confluence export available now? Confirm it is real OOXML (not HTML or old binary renamed) before we commit to POI XWPF.
4. Which model runs the grader? If the grader is the same family as the executor we risk self-preference; do we want a different model, or deterministic checks first?
5. Are we content to treat `doc-coauthoring` as ideas-only (no licence file) and write our own grilling and spec skills from scratch?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 67 cited paths, all exist.
- **Checked:** `refs/anthropic-skills/skills/docx/LICENSE.txt` is the Apache License 2.0. Reuse with notice, change marking and no trademark use.
- **Checked (lead):** poteto-skills' upstream licence file `refs/poteto-skills/research/upstream/PSTACK_LICENSE` exists, as this agent reported; the manifest missed it (corrected in `refs/MANIFEST.md`).
