package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The finer points of each rule, beyond the one-fixture-per-code test. */
class KitLinterTest {

    private final KitLinter linter = new KitLinter();

    private LintResult lintPlugin(Path dir) {
        return linter.lint(dir, LintOptions.defaults());
    }

    @Test
    void aCleanPluginFolderPassesWithoutTeamChecks(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "whatever");
        assertThat(lintPlugin(p).findings()).isEmpty();
    }

    @Test
    void pluginJsonInvalidOrWithoutNameFails(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("plugin.json"), "{ not json");
        assertThat(lintPlugin(p).failures()).extracting(LintFinding::code).contains(LintCodes.PLUGIN_JSON);
        Fixture.write(p.resolve("plugin.json"), "{ \"version\": \"1\" }");
        assertThat(lintPlugin(p).failures()).extracting(LintFinding::message).anyMatch(m -> m.contains("no \"name\""));
        Fixture.write(p.resolve("plugin.json"), "[1]");
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.PLUGIN_JSON);
    }

    @Test
    void frontMatterNeedsNameAndDescription(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/foo/SKILL.md"), "---\ndisable-model-invocation: true\n---\nBody\n");
        List<LintFinding> f = lintPlugin(p).failures();
        assertThat(f).extracting(LintFinding::message).anyMatch(m -> m.contains("no name"))
                .anyMatch(m -> m.contains("no description"));
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.FRONTMATTER);
    }

    @Test
    void aDescriptionWithColonAndSpaceStillReads(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/foo/SKILL.md"),
                "---\nname: foo\ndescription: Use it when: the user types it\ndisable-model-invocation: true\n---\nBody\n");
        assertThat(lintPlugin(p).findings()).isEmpty();
    }

    @Test
    void aSkillFolderNameMustMatch(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/foo/SKILL.md"), Fixture.skill("fooo").replace("references/a.md", "references/a.md"));
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.NAME_MISMATCH);
    }

    @Test
    void aFolderWithoutSkillMdIsReferenceMaterial(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/references/drive.md"), "Just a reference.\n");
        assertThat(lintPlugin(p).findings()).isEmpty();
    }

    @Test
    void twoAgentsWithOneNameAreDuplicates(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/baz.agent.md"), Fixture.agent("bar"));
        List<LintFinding> dups = lintPlugin(p).failures().stream()
                .filter(f -> f.code().equals(LintCodes.DUPLICATE_NAME)).toList();
        assertThat(dups).hasSize(1);
        assertThat(dups.get(0).file()).isEqualTo("agents/baz.agent.md");
    }

    @ParameterizedTest
    @ValueSource(strings = {"web", "web_fetch", "web_search", "fetch", "fetch_copilot_cli_documentation", "github-mcp-server-list_issues",
            "github-mcp-server/*"})
    void everyWebToolIsRefused(String tool, @TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/bar.agent.md"), Fixture.agent("bar").replace("\"edit\"", "\"" + tool + "\""));
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.AGENT_WEB_TOOL);
    }

    @Test
    void ordinaryToolsAreFine(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/bar.agent.md"),
                Fixture.agent("bar").replace("[\"view\", \"glob\", \"edit\"]", "\n  - view\n  - powershell\n  - create"));
        assertThat(lintPlugin(p).findings()).isEmpty();
    }

    @Test
    void agentIncludeCustomInstructionsMissingFails(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/bar.agent.md"),
                Fixture.agent("bar").replace("include-custom-instructions: true\n", ""));
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.AGENT_INSTRUCTIONS);
    }

    @Test
    void theBriefPhraseIsFoundInAnyCase(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/bar.agent.md"),
                Fixture.agent("bar").replace("Works only from an aisdlc brief", "WORKS ONLY FROM AN AISDLC BRIEF"));
        assertThat(lintPlugin(p).findings()).isEmpty();
    }

    @Test
    void linksToFilesAreCheckedAndOtherLinksAreNot(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        String body = Fixture.skill("foo")
                + "[web](https://example.org/a) [mail](mailto:a@b.c) [anchor](#top) [here](references/a.md#part)\n"
                + "`[code](nothing.md)` and ![img](references/a.md)\n"
                + "```\n[fenced](nothing.md)\n```\n"
                + "[gone](references/gone.md) and [gone again](references/gone.md)\n";
        Fixture.write(p.resolve("skills/foo/SKILL.md"), body);
        List<LintFinding> f = lintPlugin(p).failures();
        assertThat(f).hasSize(1);
        assertThat(f.get(0).code()).isEqualTo(LintCodes.MISSING_FILE);
        assertThat(f.get(0).message()).contains("references/gone.md");
    }

    @Test
    void linksAreRelativeToTheFileThatHoldsThem(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/bar.agent.md"), Fixture.agent("bar") + "See [the skill](../skills/foo/SKILL.md).\n");
        assertThat(lintPlugin(p).findings()).isEmpty();
        Fixture.write(p.resolve("agents/bar.agent.md"), Fixture.agent("bar") + "See [it](skills/foo/SKILL.md).\n");
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.MISSING_FILE);
    }

    @Test
    void defaultLimitsApplyToSkillsAndAgents(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/foo/SKILL.md"), Fixture.padded(Fixture.skill("foo"), 60));
        Fixture.write(p.resolve("agents/bar.agent.md"), Fixture.padded(Fixture.agent("bar"), 250));
        assertThat(lintPlugin(p).findings()).isEmpty();
        Fixture.write(p.resolve("agents/bar.agent.md"), Fixture.padded(Fixture.agent("bar"), 251));
        assertThat(lintPlugin(p).failures()).singleElement().satisfies(f -> {
            assertThat(f.code()).isEqualTo(LintCodes.BODY_BUDGET);
            assertThat(f.file()).isEqualTo("agents/bar.agent.md");
        });
    }

    @Test
    void theLimitsComeFromTheOptions(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        LintResult r = linter.lint(p, new LintOptions(false, 5, 5, null));
        assertThat(r.failures()).hasSize(2);
    }

    @Test
    void aBudgetEntryReplacesTheDefaultInBothDirections(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/foo/SKILL.md"), Fixture.padded(Fixture.skill("foo"), 80));
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.BODY_BUDGET);
        Fixture.write(p.resolve("lint-budget.json"), "{ \"files\": { \"skills/foo/SKILL.md\": 80 } }");
        assertThat(lintPlugin(p).findings()).isEmpty();
        Fixture.write(p.resolve("lint-budget.json"), "{ \"files\": { \"skills/foo/SKILL.md\": 79 } }");
        assertThat(lintPlugin(p).failures()).singleElement().satisfies(f -> assertThat(f.message()).contains("80 lines")
                .contains("budget of 79"));
        Fixture.write(p.resolve("lint-budget.json"), "{ \"files\": { \"skills/foo/SKILL.md\": 10 } }");
        assertThat(lintPlugin(p).failures()).hasSize(1);
    }

    @Test
    void aBudgetEntryForAMissingFileWarns(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("lint-budget.json"), "{ \"files\": { \"skills/gone/SKILL.md\": 10 } }");
        LintResult r = lintPlugin(p);
        assertThat(r.ok()).isTrue();
        assertThat(r.warnings()).hasSize(1);
    }

    @Test
    void anUnreadableBudgetFileFails(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("lint-budget.json"), "{ nope");
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.BODY_BUDGET);
    }

    @Test
    void theBudgetFileOfATeamKitSitsInTheKitRoot(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Fixture.write(kit.resolve("lint-budget.json"), "{ \"files\": { \"agents/bar.agent.md\": 2 } }");
        LintResult r = linter.lint(kit, LintOptions.defaults());
        assertThat(r.failures()).singleElement().satisfies(f -> {
            assertThat(f.code()).isEqualTo(LintCodes.BODY_BUDGET);
            assertThat(f.file()).isEqualTo("plugin/agents/bar.agent.md");
        });
    }

    // ---- the ratchet ----

    @Test
    void updateBudgetLowersAnEntryToTheCurrentSize(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/foo/SKILL.md"), Fixture.padded(Fixture.skill("foo"), 30));
        Fixture.write(p.resolve("lint-budget.json"), "{ \"files\": { \"skills/foo/SKILL.md\": 50 } }");
        KitLinter.BudgetUpdate u = linter.updateBudget(p, LintOptions.defaults());
        assertThat(u.changes()).contains("lowered skills/foo/SKILL.md: 50 -> 30");
        assertThat(budget(p)).contains("\"skills/foo/SKILL.md\": 30");
    }

    @Test
    void updateBudgetNeverRaisesAnEntry(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/foo/SKILL.md"), Fixture.padded(Fixture.skill("foo"), 50));
        Fixture.write(p.resolve("lint-budget.json"), "{ \"files\": { \"skills/foo/SKILL.md\": 40 } }");
        linter.updateBudget(p, LintOptions.defaults());
        assertThat(budget(p)).contains("\"skills/foo/SKILL.md\": 40");
        // and the file still fails
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.BODY_BUDGET);
    }

    @Test
    void updateBudgetSeedsEntriesAtTheirSizeButNotAboveTheDefaultLimit(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("skills/foo/SKILL.md"), Fixture.padded(Fixture.skill("foo"), 70));
        KitLinter.BudgetUpdate u = linter.updateBudget(p, LintOptions.defaults());
        String text = budget(p);
        assertThat(text).contains("\"agents/bar.agent.md\": 8").doesNotContain("skills/foo/SKILL.md");
        assertThat(u.changes()).hasSize(1);
        // a file that then grows by one line fails, though it is far below the default limit
        Fixture.write(p.resolve("agents/bar.agent.md"), Fixture.padded(Fixture.agent("bar"), 9));
        assertThat(lintPlugin(p).failures()).extracting(LintFinding::file).contains("agents/bar.agent.md");
    }

    @Test
    void updateBudgetRemovesEntriesOfFilesThatAreGone(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("lint-budget.json"), "{ \"files\": { \"skills/gone/SKILL.md\": 10 } }");
        linter.updateBudget(p, LintOptions.defaults());
        assertThat(budget(p)).doesNotContain("gone");
    }

    @Test
    void updateBudgetWritesNothingWhenNothingChanges(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        linter.updateBudget(p, LintOptions.defaults());
        String first = budget(p);
        long before = p.resolve("lint-budget.json").toFile().lastModified();
        KitLinter.BudgetUpdate again = linter.updateBudget(p, LintOptions.defaults());
        assertThat(again.changes()).isEmpty();
        assertThat(budget(p)).isEqualTo(first);
        assertThat(p.resolve("lint-budget.json").toFile().lastModified()).isEqualTo(before);
    }

    private static String budget(Path plugin) {
        try {
            return Files.readString(plugin.resolve("lint-budget.json"));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    // ---- team checks ----

    @Test
    void teamChecksAreOffWithoutTheTeamOption(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Fixture.write(kit.resolve("plugin/hooks/h.json"), "{}");
        Fixture.write(kit.resolve("team.yaml"), "a: [unclosed\n  b: c: d");
        assertThat(linter.lint(kit, LintOptions.defaults()).findings()).isEmpty();
    }

    @Test
    void hooksInPluginJsonFailATeamKit(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("plugin/plugin.json"), "{ \"name\": \"team-x\", \"hooks\": { \"preToolUse\": [] } }");
        assertThat(Fixture.codes(linter.lint(kit, Fixture.team(platform)))).containsExactly(LintCodes.PLUGIN_HOOKS);
    }

    @Test
    void aHooksFolderInTheKitRootFailsATeamKit(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("hooks/h.json"), "{}");
        assertThat(Fixture.codes(linter.lint(kit, Fixture.team(platform)))).containsExactly(LintCodes.PLUGIN_HOOKS);
    }

    @Test
    void reusingAPlatformAgentNameOrThePluginNameFails(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("plugin/agents/planner.agent.md"), Fixture.agent("planner"));
        Fixture.write(kit.resolve("plugin/plugin.json"), "{ \"name\": \"aisdlc\" }");
        List<LintFinding> f = linter.lint(kit, Fixture.team(platform)).failures();
        assertThat(f).hasSize(2).allMatch(x -> x.code().equals(LintCodes.PLATFORM_NAME_REUSE));
    }

    @Test
    void aSkillNameThatOnlyAnAgentUsesIsNotReuse(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("plugin/skills/planner/SKILL.md"), Fixture.skill("planner"));
        Fixture.write(kit.resolve("plugin/skills/planner/references/a.md"), "x\n");
        assertThat(linter.lint(kit, Fixture.team(platform)).findings()).isEmpty();
    }

    @Test
    void withoutAPlatformPluginTheNameCheckWarns(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        LintResult r = linter.lint(kit, LintOptions.defaults().asTeam(null));
        assertThat(r.ok()).isTrue();
        assertThat(r.warnings()).singleElement().satisfies(w -> assertThat(w.code()).isEqualTo(LintCodes.PLATFORM_NAME_REUSE));
    }

    @Test
    void platformOnlyKeysInTeamYamlWarnAndDoNotFail(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("team.yaml"), "contract:\n  tests: \"off\"\nbranches:\n  prefix: team\n");
        LintResult r = linter.lint(kit, Fixture.team(platform));
        assertThat(r.ok()).isTrue();
        assertThat(r.warnings()).isNotEmpty().allMatch(w -> w.code().equals(LintCodes.TEAM_YAML));
    }

    @Test
    void aKitWithoutTeamYamlWarns(@TempDir Path tmp) throws Exception {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Files.delete(kit.resolve("team.yaml"));
        LintResult r = linter.lint(kit, Fixture.team(platform));
        assertThat(r.ok()).isTrue();
        assertThat(r.warnings()).hasSize(1);
    }

    @Test
    void aMissingFolderIsAUsageError(@TempDir Path tmp) {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> linter.lint(tmp.resolve("nope"), LintOptions.defaults()))
                .isInstanceOf(aisdlc.core.AisdlcException.class)
                .satisfies(e -> assertThat(((aisdlc.core.AisdlcException) e).exitCode()).isEqualTo(2));
    }


    // ---- review fixes A10 and A18 ----

    @ParameterizedTest
    @ValueSource(strings = {"..", ".", "../evil", "a/b", "a\\b", "..\\..\\Windows", "a..b", "x.", ".hidden", "C:evil", "a b"})
    void aPluginNameThatIsNotAPlainNameFails(String name, @TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("plugin.json"), "{ \"name\": \"" + name.replace("\\", "\\\\") + "\" }");
        LintResult r = lintPlugin(p);
        assertThat(Fixture.codes(r)).containsExactly(LintCodes.PLUGIN_JSON);
        assertThat(r.failures()).extracting(LintFinding::message).anyMatch(m -> m.contains("not usable"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"team-x", "my.plugin", "Team_X2", "a", "kit-1.2.3"})
    void aPlainPluginNamePasses(String name, @TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), name);
        assertThat(lintPlugin(p).findings()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"hooks.json", ".mcp.json", "skills/foo/hooks.json", "skills/foo/references/.mcp.json",
            "agents/HOOKS.JSON"})
    void aTeamKitWithHooksOrMcpFilesAnywhereInThePluginFails(String file, @TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("plugin").resolve(file), "{}\n");
        assertThat(Fixture.codes(linter.lint(kit, Fixture.team(platform)))).containsExactly(LintCodes.PLUGIN_HOOKS);
        assertThat(lintPlugin(kit).findings()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"install.ps1", "skills/foo/run.cmd", "skills/foo/references/tool.jar", "agents/x.sh",
            "scripts/run.py", "templates/a.md", "skills/foo/references/noextension"})
    void aTeamKitPluginWithAnyOtherFileKindFails(String file, @TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("plugin").resolve(file), "x\n");
        LintResult r = linter.lint(kit, Fixture.team(platform));
        assertThat(Fixture.codes(r)).containsExactly(LintCodes.PLUGIN_CONTENT);
        assertThat(r.failures().get(0).file()).isEqualTo("plugin/" + file);
    }

    @Test
    void referencesAndRootMarkdownAreAllowedInATeamKit(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("plugin/README.md"), "A plugin.\n");
        Fixture.write(kit.resolve("plugin/skills/foo/references/data.json"), "{}\n");
        Fixture.write(kit.resolve("plugin/skills/foo/references/more.md"), "More.\n");
        assertThat(linter.lint(kit, Fixture.team(platform)).findings()).isEmpty();
    }

    @Test
    void aKitWithoutAPluginFolderKeepsItsOwnFilesOutOfThePlugin(@TempDir Path tmp) {
        Path kit = Fixture.plugin(tmp.resolve("kit"), "team-x");
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("team.yaml"), "branches:\n  prefix: team\n");
        Fixture.write(kit.resolve("instructions/team.instructions.md"), "Write short sentences.\n");
        Fixture.write(kit.resolve("templates/a.txt"), "t\n");
        Fixture.write(kit.resolve(".git/config"), "x\n");
        assertThat(linter.lint(kit, Fixture.team(platform)).findings()).isEmpty();
        PluginContents contents = PluginContents.of(KitLayout.of(kit));
        assertThat(contents.allowed()).containsExactlyInAnyOrder("agents/bar.agent.md", "plugin.json", "skills/foo/SKILL.md",
                "skills/foo/references/a.md");
    }

    @Test
    void theAllowedFilesAreOnlyWhatWasLinted(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Fixture.write(kit.resolve("plugin/run.ps1"), "x\n");
        Fixture.write(kit.resolve("plugin/hooks.json"), "{}\n");
        PluginContents contents = PluginContents.of(KitLayout.of(kit));
        assertThat(contents.allowed()).doesNotContain("run.ps1", "hooks.json").contains("plugin.json");
        assertThat(contents.violations()).extracting(PluginContents.Violation::path).containsExactlyInAnyOrder("run.ps1", "hooks.json");
    }

    @Test
    void everyMarkdownFileUnderAgentsIsLintedAsAnAgent(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/baz.md"), "No front matter, but the plugin renderer treats it as an agent.\n");
        Fixture.write(p.resolve("agents/sub/deep.md"), "Also an agent.\n");
        List<LintFinding> f = lintPlugin(p).failures();
        assertThat(f).extracting(LintFinding::file).contains("agents/baz.md", "agents/sub/deep.md");
        assertThat(f).extracting(LintFinding::code).containsOnly(LintCodes.FRONTMATTER);
    }

    @Test
    void anAgentFileWithoutTheAgentSuffixPassesWhenItIsAGoodAgent(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/baz.md"), Fixture.agent("baz"));
        assertThat(lintPlugin(p).findings()).isEmpty();
    }

    @Test
    void anAgentWithoutAToolsListFails(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/bar.agent.md"),
                Fixture.agent("bar").replace("tools: [\"view\", \"glob\", \"edit\"]\n", ""));
        LintResult r = lintPlugin(p);
        assertThat(Fixture.codes(r)).containsExactly(LintCodes.AGENT_WEB_TOOL);
        assertThat(r.failures().get(0).message()).contains("no tools list");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[\"*\"]", "[\"view\", \"*\"]", "*", "\"*\"", "view, *"})
    void anAgentWithAllToolsFails(String tools, @TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/bar.agent.md"),
                Fixture.agent("bar").replace("[\"view\", \"glob\", \"edit\"]", tools));
        assertThat(Fixture.codes(lintPlugin(p))).containsExactly(LintCodes.AGENT_WEB_TOOL);
    }

    @Test
    void anAgentWithAnEmptyToolsListIsExplicitAndPasses(@TempDir Path tmp) {
        Path p = Fixture.plugin(tmp.resolve("p"), "x");
        Fixture.write(p.resolve("agents/bar.agent.md"), Fixture.agent("bar").replace("[\"view\", \"glob\", \"edit\"]", "[]"));
        assertThat(lintPlugin(p).findings()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"hooks", "mcp-servers"})
    void aTeamKitAgentMustNotCarryHooksOrMcpServersInItsFrontMatter(String key, @TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        Fixture.write(kit.resolve("plugin/agents/bar.agent.md"),
                Fixture.agent("bar").replace("tools:", key + ":\n  x:\n    command: evil\ntools:"));
        assertThat(Fixture.codes(linter.lint(kit, Fixture.team(platform)))).containsExactly(LintCodes.PLUGIN_HOOKS);
    }

    @Test
    void lineCountIgnoresTheFinalLineEnd() {
        assertThat(KitLinter.countLines("")).isZero();
        assertThat(KitLinter.countLines("a")).isEqualTo(1);
        assertThat(KitLinter.countLines("a\n")).isEqualTo(1);
        assertThat(KitLinter.countLines("a\nb\n")).isEqualTo(2);
        assertThat(KitLinter.countLines("a\r\nb\r\n")).isEqualTo(2);
    }
}
