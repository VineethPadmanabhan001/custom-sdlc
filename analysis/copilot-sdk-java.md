# GitHub Copilot SDK for Java (stand-alone repo, archived documentation site)
Source: https://github.com/github/copilot-sdk-java · Commit: 4324542353a9ce61b629a7526ab8bb3302190cec · Analysed: 2026-12-12 · Analyst: Sonnet agent 8

Short answer to "what is this repo now": an **archived, documentation-only repository**. It contains no SDK source. It builds a Maven Site (Javadoc plus Markdown pages) from Java source checked out of the monorepo `github/copilot-sdk` (now `microsoft/copilot-sdk`) at a release tag, and publishes it to GitHub Pages. The SDK itself is maintained in the `java/` folder of the monorepo (see `analysis/copilot-sdk.md`). Do not use this repo as a source of API facts: its Markdown pages describe an older API generation.

## Problem solved
It served the documentation site (version-indexed GitHub Pages) for the Java SDK after the SDK code moved to the monorepo. Before the move it was the community-era stand-alone Java SDK repo. Evidence:
- README: "This stand-alone repository is archived. The official GitHub Copilot SDK for Java is now maintained in the `java` directory at github/copilot-sdk. This site remains for serving the `gh-pages` documentation only." (refs/copilot-sdk-java/README.md:5)
- GitHub repo page shows an archived banner and no releases (https://github.com/github/copilot-sdk-java, fetched 2026-12-12; summarised by the fetch tool).
- `pom.xml` header: "Site-only POM ... builds the Maven Site ... from Java source code checked out from the monorepo ... at a release tag. It is NOT used for compiling/testing the SDK itself." (refs/copilot-sdk-java/pom.xml:2-17)
- Workflow `deploy-site.yml`: "Java source code is checked out from the monorepo (github/copilot-sdk) at a release tag", inputs `monorepo_tag` must start `java/v` (refs/copilot-sdk-java/.github/workflows/deploy-site.yml:3,17-20,55-59,66-71).
- Its version index lists old "community releases" `0.3.0-java.2` ... `1.0.9` (refs/copilot-sdk-java/.github/workflows/deploy-site.yml:160-164).

## Mechanism
- Files (31): `README.md` (archive notice), `.lastmerge` (one line: `60104052cd914949ddf8c7a31e1856cd6db0a57c`, refs/copilot-sdk-java/.lastmerge:1; most likely the monorepo or upstream commit up to which this repo was merged; the file does not say what the hash refers to, so **unverified**), `pom.xml` (site-only, packaging `pom`, groupId `com.github`, artifactId `copilot-sdk-java-site`, version `${site.version}`, refs/copilot-sdk-java/pom.xml:24-27), `src/site/` (Markdown pages, `site.xml`, CSS, images), `.github/workflows/deploy-site.yml`, `.github/templates/index.html` and `styles.css`, `scripts/prepare-site-versions.mjs` and test (Node, used only in CI), `.githooks/pre-commit` (Spotless check, refs/copilot-sdk-java/.githooks/pre-commit:3), `.github/skills/documentation-coverage/SKILL.md` and `.github/prompts/documentation-coverage.prompt.md` (a docs-coverage helper skill; read only the SKILL.md, which delegates to the prompt).
- Build: `mvn site` with `maven-site-plugin 3.21.0`, `doxia-module-markdown 2.1.0`, `maven-javadoc-plugin 3.11.2`, SpotBugs, taglist, dependency report (refs/copilot-sdk-java/pom.xml:166-263). Provided-scope dependencies are for Javadoc link resolution only: Jackson 2.21.x, spotbugs-annotations, JNA 5.19.1 (pom.xml:44-82).
- CI is a manual `workflow_dispatch` that checks out this repo and the monorepo tag, compiles with `./mvnw -pl sdk -am clean compile` on JDK 25 (Microsoft distribution), runs `node scripts/prepare-site-versions.mjs`, runs `mvn site`, and force-pushes to `gh-pages` (refs/copilot-sdk-java/.github/workflows/deploy-site.yml:36-113,211-228). It uses the Javadoc package `com.github.copilot` (pom.xml:203), whereas the monorepo now uses `com.microsoft.copilot` (the path `refs/copilot-sdk/java/sdk/src/main/java/com/microsoft/copilot/CopilotClient.java` itself shows the package). **The site's Javadoc package filter is therefore stale for current monorepo sources** (inference from the two files; not tested).
- The site pages are the only substantive content: `index.md`, `getting-started.md`, `documentation.md`, `advanced.md`, `setup.md`, `hooks.md`, `mcp.md`, and `cookbook/*.md` (not read: cookbook pages, `site.xml`, CSS). Their code samples use `com.github.copilot.*`, `SessionConfig`, `setSkillDirectories`, `setCliPath`, `setCliUrl`, `copilot server --port 4321` (refs/copilot-sdk-java/src/site/markdown/setup.md:130-139,246-249; documentation.md:684-711). The monorepo's current API is `com.microsoft.copilot.*`, `CreateSessionOptions`, `SessionSkillOptions.setDirectories`, `RuntimeConnection.forSpawnedStdio()/forTcp()` and a bundled native runtime. So the archived pages are a **previous API generation**, in which the SDK always drove an external CLI process.

## Capability sheet
This sheet describes what the archived pages claim for the older API generation. Treat every row as historical. For the current API use `analysis/copilot-sdk.md`.

| Capability | Yes / No / Partial / Unknown | Version or date it applies to | Source |
|---|---|---|---|
| This repo contains SDK code | No (0 `.java` files; 31 files total) | commit 4324542 | refs/copilot-sdk-java/ (inventory: analysis/_inventory/copilot-sdk-java.txt:4-23) |
| Repo status | Archived; docs-only | 2026-12-12 | refs/copilot-sdk-java/README.md:5; https://github.com/github/copilot-sdk-java (fetched 2026-12-12) |
| Official GitHub product | Yes: "official Java SDK for GitHub Copilot ... supported as GitHub open source projects"; Java treats .NET and Node.js SDKs as reference implementations | archived page text | refs/copilot-sdk-java/src/site/markdown/index.md:3 |
| Maturity at time of the page | Public Preview; "minor breaking changes may still occur between releases" | archived page text | refs/copilot-sdk-java/src/site/markdown/index.md:3 |
| Needs Copilot CLI binary at run time | Yes (old API): "GitHub Copilot CLI 1.0.55 or later installed and in PATH (or provide custom `cliPath`)"; SDK spawns the CLI and uses its stored credentials | archived page text | refs/copilot-sdk-java/src/site/markdown/index.md:12; refs/copilot-sdk-java/src/site/markdown/setup.md:31 |
| Transport (old API) | JSON-RPC over stdio (default) or TCP; external server via `setCliUrl("host:port")` | archived page text | refs/copilot-sdk-java/src/site/markdown/setup.md:111-124,359-363 |
| Current API still needs an installed CLI | No (default in-process runtime from classifier JAR); this contradicts the old site | monorepo 2026-12 | refs/copilot-sdk/README.md:44-45,53-63 |
| Sessions, streaming, tools, hooks, MCP, custom agents, skills, permission handlers | Yes in the old API (pages exist for each) | archived page text | refs/copilot-sdk-java/src/site/markdown/documentation.md:25-47,273-298; advanced.md:63-91,514-555,615-653,790-846; hooks.md:21-43; mcp.md:7-26 |
| Skills from folders | Yes (old API): `setSkillDirectories`, `disabledSkills`, `SKILL.md` with frontmatter | archived page text | refs/copilot-sdk-java/src/site/markdown/advanced.md:615-653 |
| Instruction directories | Yes (old API): `setInstructionDirectories`, `.github/instructions/*.instructions.md` | archived page text | refs/copilot-sdk-java/src/site/markdown/advanced.md:657-668 |
| Custom agents with a `model` field | Yes (old API): `CustomAgentConfig` table includes `model` falling back to the parent session model | archived page text | refs/copilot-sdk-java/src/site/markdown/advanced.md:559-569 |
| Model per session / mid-session / per call | Per session yes (`setModel`); mid-session yes (`session.setModel(...)`, effective next message); per call not documented | archived page text | refs/copilot-sdk-java/src/site/markdown/documentation.md:386-391; advanced.md:156-183 |
| Auth for multi-user server (old API) | Per-user OAuth token via `CopilotClientOptions.setGitHubToken` with one client per user; token types `gho_`, `ghu_`, `github_pat_`; "Active Copilot subscription" required for local CLI | archived page text | refs/copilot-sdk-java/src/site/markdown/setup.md:33-35,39-103 |
| BYOK | Yes (static key/bearer only; no Entra ID) | archived page text | refs/copilot-sdk-java/src/site/markdown/advanced.md:346-460 |
| Minimum Java | 17; JDK 25 recommended; multi-release JAR | archived page text | refs/copilot-sdk-java/src/site/markdown/index.md:11 |
| Maven coordinates (old) | `com.github:copilot-sdk-java:${artifact.version}` (rolling `-SNAPSHOT` for previews). Current coordinates are `com.microsoft:copilot-sdk` | archived page text | refs/copilot-sdk-java/src/site/markdown/index.md:24-29; refs/copilot-sdk/java/sdk/pom.xml:15-17 |
| Latest version | Not stated here; archived repo has no releases. Latest known: see monorepo analysis (Maven Central 2.0.12, fetched 2026-12-12) | 2026-12-12 | https://github.com/github/copilot-sdk-java (fetched 2026-12-12); https://central.sonatype.com/artifact/com.microsoft/copilot-sdk (fetched 2026-12-12) |
| Spring integration | No (no mention in the pages grepped; no sample) | archived page text | not found in refs/copilot-sdk-java/src/site/markdown/ (checked by reading index, getting-started, documentation, advanced, setup, mcp; hooks and cookbook only by heading grep / not read) |
| Windows support | Old pages show a Windows-binary example (`copilot-windows-<arch>.exe`) for a bundled CLI | archived page text | refs/copilot-sdk-java/src/site/markdown/setup.md:274-290 |
| Needs Node/Python at run time | The old API needed the Copilot CLI installed (Node-based install paths exist, see docs.github.com install page: Node 22+ is a prerequisite only for npm install; fetched 2026-12-12) | archived page text; web 2026-12-12 | https://docs.github.com/en/copilot/how-tos/copilot-cli/set-up-copilot-cli/install-copilot-cli |
| Site build needs Node | Yes in CI (`prepare-site-versions.mjs`), irrelevant to consumers | commit 4324542 | refs/copilot-sdk-java/.github/workflows/deploy-site.yml:105-107 |

## Artefact type
A documentation-site repository (Maven Site project with Markdown sources and a GitHub Pages deployment workflow). Not a library, not a CLI wrapper. Its `.github/skills/documentation-coverage` is an internal helper for checking documentation against SDK features (frontmatter `license: MIT`, refs/copilot-sdk-java/.github/skills/documentation-coverage/SKILL.md:1-7).

## Runtime dependencies
Nothing is needed at run time by consumers (it is not a runtime artefact). Build-time only:

| Dependency | Used for (ref) | Outside Java/PowerShell? | What we would build instead | Effort | Already covered by Copilot CLI / ADO / Maven? |
|---|---|---|---|---|---|
| Maven site plugin, Doxia Markdown, Javadoc plugin | Site generation (pom.xml:166-263) | No (Maven) | If we want a similar site: our own Maven site | S | Maven |
| Node.js script `prepare-site-versions.mjs` | Rewrites version placeholders in site Markdown (workflow lines 105-107) | Yes | Not needed; do this with Maven resource filtering or a PowerShell script | S | Maven resource filtering (the POM already filters `${artifact.version}`, pom.xml:101-110) |
| Bash `sed` / `ls` steps in `deploy-site.yml` | Version index page | Yes | Not needed | S | n/a |
| GitHub Actions / GitHub Pages | Hosting | Yes (GitHub) | ADO Pipelines + any static host, if we ever publish docs | M | ADO Pipelines |

## Copilot CLI compatibility
Historical only. The archived pages target "GitHub Copilot CLI 1.0.55 or later" in PATH, with SDK and CLI always separate (refs/copilot-sdk-java/src/site/markdown/index.md:12). The current SDK instead requires a matching protocol version (4) and ships the runtime in a classifier JAR (refs/copilot-sdk/java/sdk/src/main/java/com/microsoft/copilot/CopilotClient.java:843-932; refs/copilot-sdk/java/README.md:34-37). Relationship to the monorepo Java code: this repo's workflow and POM compile and document the code in `monorepo/java/sdk/src/main/java` and `src/generated/java` at tag `java/v<version>` (refs/copilot-sdk-java/pom.xml:9-17,86,202).

## Model use
Archived pages describe per-session `setModel`, per-agent `model`, and mid-session `session.setModel(model, reasoningEffort)` (refs/copilot-sdk-java/src/site/markdown/documentation.md:386-391; advanced.md:156-183,559-569). Per-call model selection is not documented. The current API facts (also no per-call model) are in `analysis/copilot-sdk.md`. Do not rely on the archived page for model IDs.

## Licence
- **No licence file at any depth** (MANIFEST: "Licence/notice files: none found at any depth", refs/MANIFEST.md entry `copilot-sdk-java`). `pom.xml` has no `<licenses>` element (read in full). `README.md` has no licence text. Weak signals only: the helper SKILL.md frontmatter says `license: MIT` (refs/copilot-sdk-java/.github/skills/documentation-coverage/SKILL.md:4) and the site template footer links to the monorepo's MIT LICENSE (refs/copilot-sdk-java/.github/templates/index.html:89).
- What that means: under default copyright law, content with no licence is "all rights reserved" even if publicly visible. We have no explicit permission to copy, modify or redistribute this repo's text or scripts. The MIT licence of the monorepo (`refs/copilot-sdk/LICENSE`, "Copyright GitHub, Inc.") covers the monorepo, not necessarily this archived repo. I am not giving legal advice; ask legal. Practical effect for us is small: we should not copy anything from here (the code lives in the MIT monorepo and the pages are outdated). Reading and learning from public pages is fine.

## Coverage of first-slice steps
| Step | Helps? | How |
|---|---|---|
| 1. Confluence .docx export | No | Not related. |
| 2. Ingest (.docx to text, chunks) | No | Nothing here. |
| 3. Grilling session | No | Only describes old `onUserInputRequest` API (advanced.md:745-786). Use the monorepo docs. |
| 4. Spec | No | |
| 5. Phased plan | No | |
| 6. Task list with saved state | No | Mentions session resume only in the old API (documentation.md:615-678). |
| 7. TDD | No | |

## Verdict
**Skip** as a source. Use only as a pointer: it proves the Java SDK moved into the monorepo and shows the previous API shape. Use `refs/copilot-sdk` (`java/`) for everything. Reasons: no code, no licence file, archived, outdated API names and a stale install story (separate CLI vs bundled runtime).

## Not read and unknowns
How I chose: the repo has 31 files, so I read every file that carries meaning: `README.md`, `.lastmerge`, `pom.xml`, `deploy-site.yml`, the SKILL.md, and the site pages `index.md`, `getting-started.md`, `documentation.md`, `advanced.md`, `setup.md`, `mcp.md` in full; `hooks.md` by heading/setter grep only; the first 30 lines of `scripts/prepare-site-versions.mjs`.
- Not read: `src/site/markdown/cookbook/*.md` (5 pages), `src/site/markdown/hooks.md` body, `.github/prompts/documentation-coverage.prompt.md` (apart from a grep hit), `.github/templates/*`, `src/site/site.xml`, CSS, images, `.githooks/pre-commit` body, `scripts/prepare-site-versions.test.mjs`, `.gitattributes`, `.gitignore`.
- Unknown: what `.lastmerge` hash `60104052...` points to (no file says; likely the monorepo commit when site content was last merged; unverified); whether `gh-pages` content differs from `src/site` (not in checkout); whether the old community releases on Maven (`com.github:copilot-sdk-java`) are still resolvable.
- The `com.github` coordinate in the site POM is the site artefact (`copilot-sdk-java-site`), not an SDK artefact (pom.xml:24-27).
- Web claims come from fetch-tool summaries of https://github.com/github/copilot-sdk-java (fetched 2026-12-12).

## Questions for us
1. Do we want to pin to the monorepo Java SDK only and ban any dependency on the old `com.github:copilot-sdk-java` coordinate and its docs (to avoid mixing API generations in our design docs)?
2. Do we need our own internal docs site for the factory (skills, agents, how to run the UI)? If yes, is Maven Site plus ADO Pipelines enough, or do we prefer Markdown in the repo only?
3. Should our reference-repo policy treat repos without a licence file as "read for ideas only, no copying", and should the lead record that rule?

## Lead verification (Step 4)
Mechanical check 2026-12-12: all template headings and the capability sheet present; 38 cited paths, all exist.
- **Checked:** "This stand-alone repository is archived. The official GitHub Copilot SDK for Java is now maintained in the `java` directory at github/copilot-sdk" (`refs/copilot-sdk-java/README.md:5`). That repo has since moved to microsoft/copilot-sdk.
