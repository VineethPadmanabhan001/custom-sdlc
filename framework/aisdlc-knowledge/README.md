# aisdlc-knowledge

It finds the team's written standards that apply to a piece of work, so that agents follow them without anybody having to remember them.

## What it does

- Reads microskills. A microskill is one `SKILL.md` file on one topic, such as "call the carrier gateway" or "secure an endpoint". It has fixed sections: when to use it, what to ask about the design, the rules (`M1`, `M2`, ...), how to do it, and how to check each rule.
- Reads them from several sources: the shared git repos listed in `knowledge.sources`, then the `knowledge/` folder of the team kit (a git repo with a team's own settings and texts).
- Builds one catalogue over all sources. It leaves out a broken skill, and each skill that needs it, and says why.
- Matches skills to the work by fixed rules: names and aliases in the design, Maven artifacts in the build, API operations and files of a task, files and code of a finished change. No AI model takes part, so a match cannot be forgotten.
- Finds skills by words, for people and agents.
- Cuts out single sections, so that each agent gets only the part it needs.

The commands under `aisdlc knowledge` are in `aisdlc-engine`, because they also need the state of the feature.

## Where it sits

- **Uses:** `aisdlc-core`
- **Used by:** `aisdlc-engine`, `aisdlc-install`, `aisdlc-lint`
- **Commands:** none
- **Main outside library:** none

## Start reading here

| Class | What it is |
|---|---|
| `Microskill` | One skill as data: every front matter key and section. |
| `MicroskillParser` | Reads a `SKILL.md` and lists its problems. Its Javadoc describes the file format. |
| `KnowledgeSources` | Finds the source folders on this machine, in their order. |
| `Catalogue` | All usable skills, the ones left out with the reason, and the file `catalogue.json`. |
| `Matcher` | The matching rules. |
| `SectionCutter` | The names of the sections, the short card of a skill, and one section's text. |
| `KnowledgeCodes` | The problem codes in three groups, and the size limits. |
| `KnowledgeFind` | The word search. |

## Look after it

Run only its tests, from the folder `framework`:

    mvn -B -pl aisdlc-knowledge -am "-Dtest=aisdlc/knowledge/**/*Test" "-Dsurefire.failIfNoSpecifiedTests=false" test

- `aisdlc setup` and `aisdlc update` write `catalogue.json` (`KnowledgeInstall` in `aisdlc-install`). After that, `Catalogue.load` trusts the file and does not look at the sources. A new skill or a changed alias has no effect until the file is written again. The text of a skill is read from its folder each time.
- Each list value in the front matter is cut at every comma, also inside a YAML list. Only a comma inside braces stays, as in the file pattern `src/{main,test}/**`. Keep this when you change `MicroskillParser.list`.
- `EverydayWords` is a list kept by hand. It holds words that make bad aliases, such as "token". Add a word when it causes false matches.
- The size limits in `KnowledgeCodes` are written again in `KnowledgeSamplesWritingTest` (`aisdlc-lint`), in `platform/templates/microskill/SKILL.md` and in `docs/usage-guide.md`. Change them together.

## Extend it

### Add a new kind of match (a "when-..." key)

The existing keys are `aisdlc-when-operations`, `aisdlc-when-files` and `aisdlc-when-code`. Follow `aisdlc-when-code` through the code.

1. Add the key to `METADATA_KEYS` in `MicroskillParser` and read it in `parse`. Without that, each skill that uses the key counts as broken. Add the value to `Microskill`, and to the empty skill that the parser makes for a missing file.
2. Carry it into the catalogue: the record `Catalogue.Entry`, the method `entry`, and `write` and `read`, next to the other keys under `when`. An older `catalogue.json` without it then reads as "no rule".
3. Write the rule in `Matcher`, with a new `BY_` constant. Put it into the method for the moment it belongs to: `text` and `artifacts` for the whole feature, `task` for a task of the plan, `diff` for the finished change. Each method gives at most one match for a skill.
4. Use it in `aisdlc-engine`. `KnowledgeLayers` calls `text`, `artifacts` and `task`; `GapCheck` calls `diff`. Both turn the match into a sentence, and both know only two kinds: what is not "operations" is called files in `KnowledgeLayers`, what is not "files" is called code in `GapCheck`. Add your case.
5. Test it: `MicroskillParserTest` (the key is read), `MatcherTest` (it matches, and does not match too much), `theFileReadsBackAsItWasWritten` in `CatalogueTest`, and `KnowledgeLayersTest` in `aisdlc-engine`.
6. Show it to authors: the key with a comment in `platform/templates/microskill/SKILL.md`, the key table and "How the tool picks the skills for a task" in `docs/usage-guide.md`. Then add it to `KEYS` and `WHEN_KEYS` in `KnowledgeSamplesWritingTest` (`aisdlc-lint`), which compares the template with that list.

### Add a check on microskills

1. Add a code to `KnowledgeCodes` and to one group. The group decides what happens: a safety problem fails the lint, a structure problem leaves the skill out, a quality problem only warns. Start with quality. A new structure check would remove skills that teams use today.
2. Write the check in `MicroskillParser` when one file is enough. When it needs several skills, write it in `Catalogue.scan` and in `KnowledgeLint` (`aisdlc-lint`).
3. Repeat the code in `LintCodes`. In `LintCodesFixtureTest`, add a skill that breaks only this rule to `KNOWLEDGE_BREAKS`, and correct the lists in `everyKnowledgeCodeHasAFixtureAndAGroup`.
4. Add a case to `MicroskillParserTest`. The samples in `platform/samples` must stay clean: `KnowledgeSamplesLintTest` checks them.
5. Add the code to the table of knowledge rules in `docs/usage-guide.md`.

### Add a section to the microskill format

1. Add its key and heading to `KEYS` and `HEADINGS` in `SectionCutter`, and to `sectionKey` in `MicroskillParser`. `aisdlc knowledge show --section` then accepts it; correct the help text in `KnowledgeCommand` (`aisdlc-engine`).
2. Leave it out of `REQUIRED_SECTIONS` at first. A required section leaves out every existing skill that lacks it.
3. Decide which agent reads it. `KnowledgeBriefs` in `aisdlc-engine` names the sections that go into each brief, the text an agent works from.
4. Add it to the template and to the samples, to `SECTIONS` in `KnowledgeSamplesWritingTest`, and to the section table in `docs/usage-guide.md`.

## Do not break

- **Reading a bad file never throws.** It gives a list of problems. One bad skill must not stop the others.
- **A name or alias matches only as a whole word or phrase.** `s3` does not match `s3x`. Each false match adds text and questions to an agent's work.
- **The first source wins when two skills have the same ID, and the team kit comes last.** So a kit cannot quietly replace a shared standard, not even a broken one. `knowledge.replace` is the open way to do it.
- **A skill whose required skill is missing is left out too.** Otherwise an agent would get half a standard.
- **The hash of a skill ignores line ends.** It shows whether a skill changed since it was used. A Windows checkout must not look like a change.
- **It only reads files and asks git for the current commit.** No download, no model. `aisdlc setup` and `aisdlc update` do the cloning.
