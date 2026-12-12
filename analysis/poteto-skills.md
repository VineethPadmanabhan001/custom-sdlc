# poteto-skills (DipsySu/poteto-skills)
Source: https://github.com/DipsySu/poteto-skills · Commit: 0cd5341c6b086c0b99ff3af9415c735b4c41689a · Analysed: 2026-12-12 · Analyst: Sonnet agent 3

## Problem solved
A collection of 8 agent skills (plus a verbatim snapshot of upstream material and large run logs) built on the idea of the "inverted pyramid": put most effort into codebase structure, then static analysis and tests, use prose minimally, and spend human review on designing an environment where agents do the right thing by default (refs/poteto-skills/README.md:3, :7-14). "Each skill is prose, but what it leaves behind is a script, a lint rule, a test, a model check, or a type, so the next agent gets a check that fails instead of an instruction it can skip" (refs/poteto-skills/README.md:3). The eight skills: create-verification-skill, maintain-verification-skill, correct, feedback-to-architecture, architect, sharpen, formal-verification, curator (refs/poteto-skills/README.md:18-27).

## Mechanism
**Layout** (refs/poteto-skills/README.md:58-69):
```
skills/<name>/SKILL.md      frontmatter (name, description) + body + "Sources" footer
skills/<name>/scripts/      stdlib Python or bash helpers, all with --help
skills/<name>/references/   templates, worked examples, curator panel config
install.sh                  symlink or copy into ~/.claude/skills and ~/.cursor/skills
research/NOTES.md           source inventory S1..S23; research/upstream/ verbatim upstream snapshots
examples/                   todo-app example repo and builders
logs/                       384 files of recorded runs (agent-runs, review-fixes, examples, grok-trial)
scripts/                    verify.sh, check_docs.py, prose_budget.py, run_examples.py
MAPPING.md, SPEC.md, CHANGELOG.md, proposals/*.md
```
**SKILL.md conventions.**
- Frontmatter: `name` and `description` only in the 8 first-party skills (grep for license, allowed-tools, metadata, compatibility, argument-hint, model, user-invocable, version, check-docs and disable-model-invocation found none in `skills/`; full frontmatter read for architect and sharpen: refs/poteto-skills/skills/architect/SKILL.md:1-4, refs/poteto-skills/skills/sharpen/SKILL.md:1-4). The build spec requires `name` equal to the directory and a description containing "what + when, incl. `/<name>`" (refs/poteto-skills/SPEC.md:16). Upstream snapshots add `disable-model-invocation: true` (refs/poteto-skills/research/upstream/sharpen/SKILL.md:4, and the other 10 snapshots at line 4), a Claude Code field; Copilot CLI behaviour for it is unverified.
- Size: bodies are short, 30 to 95 lines (sharpen 30, architect 62, curator 72, formal-verification 94, create-verification-skill 95). Size is policed by a "prose budget" ratchet in words per skill (275 to 1268), growth fails the check, and raises need a recorded reason (refs/poteto-skills/scripts/prose-budget.json:1-26; refs/poteto-skills/MAPPING.md:39, :51).
- Progressive disclosure: bodies reference helper scripts with `$SKILL_DIR/scripts/...` and templates with a relative link, loaded when that phase is reached: "Screen each candidate against [`references/design-red-flags.md`]" (refs/poteto-skills/skills/architect/SKILL.md:25); the first line of the body defines `$SKILL_DIR` (refs/poteto-skills/skills/architect/SKILL.md:10). Heavy logic lives in scripts that "gate" the model's work: `sketch_check.py SKETCH.md` "must exit 0 before you implement" (refs/poteto-skills/skills/architect/SKILL.md:30); `brief.py --check BRIEF.md` fails without a runnable outside check (refs/poteto-skills/skills/sharpen/SKILL.md:13-14, :20).
- Every skill ends with a "Sources" footer naming the upstream file and which scripts are new (refs/poteto-skills/skills/architect/SKILL.md:56-62). `check_docs.py` verifies that every source citation exists in NOTES.md (refs/poteto-skills/README.md:86).

**The skills relevant to our slice.**
- `sharpen` (30 lines): restate the goal in your own words, ask how a top expert would do it (raw sources, method, known-good reference), check over/under-specification, and commit to one outside check; `brief.py` writes `BRIEF.md` and `--check` validates it; keep `BRIEF.md` out of commits (refs/poteto-skills/skills/sharpen/SKILL.md:12-22).
- `architect` (62 lines): five phases "Ground, Sketch, Agree, Implement, Scrap" tracked on "a todo list" (refs/poteto-skills/skills/architect/SKILL.md:10); draft at least two structurally distinct candidates, stub bodies, screen against red flags, write a synthesis decision; sign-off is opt-in ("By default, proceed to implementation"); "The sketch can ship as its own commit (scaffold first)" (:16-35). Suggests a second model or subagent draft one candidate (:23).
- `correct`: mines git history and review comments into repeated-mistake classes, then fixes each at the highest level (architecture, types, a lint whose message names the fix, a test, docs last), proves each new check fails on a real past mistake, and keeps a rule table in AGENTS.md (refs/poteto-skills/MAPPING.md:11, :26-28; refs/poteto-skills/research/NOTES.md:46-53). Body not read.
- `create-verification-skill`: generates a project-local `verify-<app>` skill with a `control.sh` harness (launch, doctor, drive, evidence, cleanup, prove) and a feature map (refs/poteto-skills/README.md:20; refs/poteto-skills/research/NOTES.md:57-63). Python/HTTP/CLI heuristics (SPEC.md:28 names Python, Node, Go, Make); no Java/Maven support found.
- `curator`: scheduled meta-skill that diffs upstream pstack, writes sourced proposals and applies them on a local branch only if `scripts/verify.sh` passes; "It never pushes" (refs/poteto-skills/MAPPING.md:16; refs/poteto-skills/SPEC.md:49).

### Where the content comes from
What I found, without guessing authorship:
1. **Declared derivation.** README line 5: "Built on [pstack](https://github.com/cursor/plugins/tree/main/pstack) by Lauren Tan (@poteto), MIT licensed. The skills here adapt pstack's ideas in new words and add deterministic helper scripts." (refs/poteto-skills/README.md:5). Credits repeat it: "Snapshots of the upstream files these skills adapt are kept verbatim in research/upstream/ under that license ... The helper scripts are new to this collection." (refs/poteto-skills/README.md:73). MAPPING.md pins the snapshot: "cursor/plugins @ `6b78e9f`, pstack 0.15.27" (refs/poteto-skills/MAPPING.md:3); NOTES.md gives the full SHA `6b78e9f4e46c75d1697d837e51f07c2692e60b24` (refs/poteto-skills/research/NOTES.md:5).
2. **Per-file attributions.** Seven of the eight first-party SKILL.md files carry "Adapted from pstack by Lauren Tan (MIT, (c) 2026 Lauren Tan)": architect :58, correct :84, create-verification-skill :87, feedback-to-architecture :66, formal-verification :88, maintain-verification-skill :57, sharpen :26 (grep). `curator` has no such line in my grep; it is described as the collection's own manager skill (refs/poteto-skills/SPEC.md:47). Script files carry no licence or authorship header (grep for pstack/Lauren/MIT/Copyright in `skills/*/scripts/*.py|sh` found only functional mentions of "poteto-skills" and "pstack" in curator scripts).
3. **Verbatim snapshots exist.** `research/upstream/` holds 11 upstream skills (architect, correct, create-formal-verification-skill, create-verification-skill, in-your-own-words, maintain-verification-skill, principle-build-the-lever, principle-encode-lessons-in-structure, principle-prove-it-works, recall, sharpen) plus guides 06, 08, 09 and `PSTACK_LICENSE` (Glob of refs/poteto-skills/research).
4. **Cross-check against another repo in our set.** `refs/cursor-plugins/` is a sparse checkout of cursor/plugins `pstack/` (MANIFEST). Comparing frontmatter in the two inventory files: the `description` text of poteto's snapshot copies is identical to cursor-plugins' for 10 skills: architect, correct, create-formal-verification-skill, create-verification-skill, in-your-own-words, maintain-verification-skill, principle-build-the-lever, principle-encode-lessons-in-structure, principle-prove-it-works, recall (analysis/_inventory/poteto-skills.txt:77-106 vs analysis/_inventory/cursor-plugins.txt:51-53, :69-77, :84-86, :99-101, :123-128, :168-170, :189-191). `sharpen` differs: the snapshot says "Sharpen a task before starting: the expert approach, what the user is really after, and the right level of specification. Use for /sharpen." (refs/poteto-skills/research/upstream/sharpen/SKILL.md:3) while cursor-plugins now says "Make a task deeper, not bigger, then rewrite the prompt. Use for /sharpen." (analysis/_inventory/cursor-plugins.txt:201-203). That is consistent with upstream having changed after the pinned snapshot (the two checkouts have different SHAs: 6b78e9f vs c6a1d76 in MANIFEST), but I did not open the cursor-plugins SKILL.md bodies, so a body diff is unverified.
5. **Poteto's own descriptions are rewritten, not copied.** For the five names shared with pstack (architect, correct, create-verification-skill, maintain-verification-skill, sharpen) the first-party description differs from the snapshot (analysis/_inventory/poteto-skills.txt:77-79 vs :111-112; :107-109 vs :131-133). Names `curator`, `feedback-to-architecture`, `formal-verification` do not appear in cursor-plugins' list (my grep over all inventory files returned only cursor-plugins and poteto-skills for these name patterns; `formal-verification`, `curator`, `feedback-to-architecture` matched poteto only).
6. **No overlap with the other three repos in my scope.** None of poteto's 21 names appear in the anthropic-skills, obsidian-skills or aictrl-skills frontmatter lists (inventory grep above).
7. **How poteto-skills itself was made.** SPEC.md opens "poteto-skills build spec (shared by all CLIs working on this repo)" and instructs agents about the build box (refs/poteto-skills/SPEC.md:1-9), and `logs/` contains recorded agent runs (`logs/agent-runs`, `logs/grok-trial`, `logs/review-fixes`; inventory tree). That indicates the repo was built with AI coding CLIs. I found no statement naming the human author of poteto-skills; the MANIFEST owner is DipsySu but README does not say who wrote the adaptation. Not determined.

## Artefact type
Skill (8 first-party; 11 upstream snapshots; 2 generated example skills), helper CLIs (Python stdlib, bash), installer script, scheduled-agent process (curator via cron), research notes.

## Runtime dependencies
| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered? |
|---|---|---|---|---|---|
| Python 3.11+ stdlib (16 helper scripts under `skills/`, 4 under `scripts/`) | every gate: sketch_check, brief, patlint, mine_mistakes, scaffold, drift_check, etc. (refs/poteto-skills/README.md:44; path list lines 301-316) | Yes | Java/PowerShell versions of only the gates we adopt: sketch/brief checkers are Markdown-structure validators (S each); `patlint`-style rules become Maven Enforcer / Checkstyle / ArchUnit rules instead (see questions) | S-M each | Maven plugins cover part |
| Bash | installer, control harness, curator (refs/poteto-skills/README.md:44) | Yes | PowerShell/Java | S | No |
| git, optional `gh` | history mining, PR comments (refs/poteto-skills/README.md:44) | git yes; `gh` GitHub-only | git is on dev machines (assumed, not stated in brief); PR comments from ADO REST API | M | ADO covers PR data |
| `claude` CLI (`claude -p --model opus --effort max`), `codex exec` | curator propose/apply and panel seats (refs/poteto-skills/skills/curator/SKILL.md:14; refs/poteto-skills/skills/curator/references/panel.json:3-19) | Yes (other vendors' CLIs) | Not needed for slice 1; if we want scheduled maintenance, a Copilot CLI/SDK job | M | No |
| cron | daily/weekly curator (refs/poteto-skills/skills/curator/scripts/curate.sh:37-38) | Yes | ADO pipeline schedule | S | ADO Pipelines |
| curl, network | curator fetch of sources (refs/poteto-skills/SPEC.md:8, :48) | Yes | Skip | - | No |
| Java + `tla2tools.jar` (optional) | TLA+ model checking, else stdlib `bounded_check.py` (refs/poteto-skills/README.md:44) | Java yes; TLA+ jar is a downloaded binary | Skip for slice 1 | - | No |
| Localhost sockets, HTTP/CLI target apps | verification harness live pass (refs/poteto-skills/README.md:90) | n/a | Our Spring apps would need a Java-specific launcher and route scanner; `scan_repo.py` heuristics cover Python, Node, Go, Make (SPEC.md:28) | M-L | No |

## Copilot CLI compatibility
Format: Agent Skills-style `SKILL.md` folders, installed by symlink into `~/.claude/skills` and `~/.cursor/skills` (refs/poteto-skills/README.md:36-38). README names Claude Code and Cursor as targets (:3); Copilot is not mentioned outside `logs/` (grep outside logs/: no hits). Compatibility: with changes. The two-field frontmatter bodies are plain Markdown, but every gate is a `python3`/bash script reached through `$SKILL_DIR`, so the workflow degrades to prose on our machines unless the gates are rewritten; install paths must change to Copilot's skill folder. `$SKILL_DIR` expansion by Copilot CLI is unverified against Copilot CLI docs. `disable-model-invocation` in snapshots is unverified for Copilot.

## Model use
Mostly not addressed per step. Exceptions: the curator runs headless `claude -p --model opus --effort max` for propose/apply (refs/poteto-skills/skills/curator/SKILL.md:14; refs/poteto-skills/skills/curator/scripts/curate.sh:160-161), and panel mode runs seats from `panel.json` (one Claude seat with default model `fable` and effort `max`, one OpenAI seat) and "requires mixed vendors unless explicitly overridden" (refs/poteto-skills/skills/curator/references/panel.json:3-19; refs/poteto-skills/MAPPING.md:37). `architect` suggests a second model for one design candidate to avoid shared blind spots (refs/poteto-skills/skills/architect/SKILL.md:23). Model names in these files may not match what we can use. No escalate-after-failure rule found.

## Licence
- **The repo has no licence file.** MANIFEST: "Licence/notice files: none found at any depth" (refs/MANIFEST.md:82). One correction to MANIFEST's detection: `refs/poteto-skills/research/upstream/PSTACK_LICENSE` exists; it is the MIT licence, "Copyright (c) 2026 Lauren Tan" (refs/poteto-skills/research/upstream/PSTACK_LICENSE:1-3), and README says the snapshots are kept "under that license" (refs/poteto-skills/README.md:73). Its filename is why a LICENSE-name scan misses it.
- **Poteto's own text and code (first-party SKILL.md bodies, the helper scripts, install.sh, logs, examples): no licence. Reuse is "ideas only, no copied text or code".** The README says the scripts are "new to this collection" (README.md:73) and nothing grants a licence for them. The first-party SKILL.md bodies are described as adapted "in new words" from MIT-licensed upstream (README.md:5): the upstream part is MIT, the rewriting is unlicensed, so do not copy these bodies either.
- **`research/upstream/**` verbatim copies: MIT (Lauren Tan)**, key condition "The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software" (refs/poteto-skills/research/upstream/PSTACK_LICENSE:12-13). If we want pstack text, take it from the origin: `refs/cursor-plugins/pstack/LICENSE` is also MIT, "Copyright (c) 2026 Lauren Tan" (refs/cursor-plugins/pstack/LICENSE:1-3; MANIFEST lists it as the only licence file there). Whether every file in `pstack/` is covered by that licence is for the cursor-plugins analysis.
- Quoted-material caution: `logs/` and `research/NOTES.md` quote or summarise third-party X posts and blogs (refs/poteto-skills/research/NOTES.md:7-33); no licence for those. Do not copy.

## Coverage of first-slice steps
| Step | Helps? | How (refs) |
|---|---|---|
| 1 Confluence export | no | Not found |
| 2 Ingest docx to Markdown, chunk | no | Not found (no .docx handling; scripts parse git, repo files and Markdown) |
| 3 Grilling | partly | `sharpen`: restate the goal, check over/under-specification, leave user-owned choices open, commit to an outside check (refs/poteto-skills/skills/sharpen/SKILL.md:17-20). Not an interview loop |
| 4 Spec | partly | `sharpen`'s `BRIEF.md` with a validated shape (refs/poteto-skills/skills/sharpen/SKILL.md:13-14). No spec template |
| 5 Phased plan | partly | `architect` produces a checked `SKETCH.md` (types, signatures, module boundaries, synthesis decision), can be its own commit (refs/poteto-skills/skills/architect/SKILL.md:16-35); `feedback-to-architecture` writes `REFACTOR_PLAN.md` from review feedback (refs/poteto-skills/MAPPING.md:12). Neither is a phase-per-PR implementation plan |
| 6 Task list with saved state | no | `architect` opens a todo list for its five phases (refs/poteto-skills/skills/architect/SKILL.md:10); whether it persists across sessions: unverified, not found |
| 7 TDD | partly | The whole pyramid argument favours tests and lints that fail first, and `correct` requires each new check to "fail on a real past mistake" (refs/poteto-skills/research/NOTES.md:49). `principle-test-behavior-not-implementation` exists only in cursor-plugins, not here. No red-green-refactor skill |

## Verdict
| Item | Verdict | Reason |
|---|---|---|
| Overall repo | borrow the idea | The pyramid principle (encode recurring corrections as checks, not prose) is the transferable idea. No licence, Python/bash gates, no Copilot target |
| `sharpen` + `brief.py --check` | borrow the idea | A small skill whose output is machine-checkable; our grilling skill could end with a validated brief |
| `architect` + `sketch_check.py` | borrow the idea | Two-candidates-plus-decision before code fits step 5; a checker for plan structure in Java/PowerShell is small |
| `correct` / `rule_table.py` | borrow the idea | A rule table pairing each AGENTS.md rule with its enforcer is easy to copy as a concept; implement as Maven Enforcer/Checkstyle/ArchUnit |
| prose-budget ratchet | borrow the idea | A pipeline check that SKILL.md word counts never grow without a reason |
| `curator`, panel, `formal-verification`, `create/maintain-verification-skill` | skip | Vendor CLIs, TLA+/Python, cron; verification harness is Python/HTTP/CLI oriented |
| `research/upstream/*` | skip here; go to origin | Take from cursor-plugins if wanted (MIT) |

## Not read and unknowns
Not read: bodies of `correct`, `create-verification-skill`, `curator`, `feedback-to-architecture`, `formal-verification`, `maintain-verification-skill`; all `references/`; all scripts except grep hits and the panel/config files; `install.sh`; `proposals/*.md`; `research/NOTES.md` after line 70; `research/upstream/` files except sharpen's first 12 lines and the licence; `examples/` and all 384 files in `logs/`; `scripts/verify.py`, `check_docs.py`, `prose_budget.py` bodies; CHANGELOG after line 30; `examples/todo-app-src/AGENTS.md`. Unknown: whether the upstream-snapshot descriptions match cursor-plugins beyond the frontmatter; author of the adaptation; whether `$SKILL_DIR` or `disable-model-invocation` work in Copilot CLI; whether the scripts work on Windows (written for bash/POSIX; unverified).

## Questions for us
1. Pyramid principle: which of our repeated review comments can become a build-time check (Maven Enforcer, Checkstyle, ArchUnit, a pipeline step) instead of a line in a skill? Who owns the rule table that pairs each rule with its enforcer?
2. Should the grilling step (3) end with a machine-checked artefact (a brief with an explicit "outside check" that the spec is right), as `sharpen` does, so step 4 cannot start on an unchecked brief?
3. Is a word-count ratchet on SKILL.md files acceptable as a pipeline gate, and what budget fits our "Sonnet does most work" setting?
4. Policy: do we allow ideas from repos with no licence file but a declared MIT upstream (like this one), provided we write our own text and take any verbatim text from the origin repo?
5. Scheduled self-maintenance (the curator pattern: daily propose, weekly apply on a local branch, never push) fits "agents draft, humans approve". Do we want a version where the agent opens a PR to our skills repo and a human merges?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings present; 51 cited paths, all exist.
- **Checked:** `refs/poteto-skills/research/upstream/PSTACK_LICENSE` exists. The manifest's licence-file pattern matched only names starting with LICENSE and missed it; `refs/MANIFEST.md` now records the correction.
