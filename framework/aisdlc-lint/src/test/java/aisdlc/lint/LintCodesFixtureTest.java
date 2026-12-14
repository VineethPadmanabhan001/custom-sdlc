package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** One fixture kit per lint code (spec 15.6, WP23). Each fixture breaks exactly the rule its code names. */
class LintCodesFixtureTest {

    /** A change to a clean team kit (kit root; the plugin folder is {@code plugin/}). */
    private static final Map<String, Consumer<Path>> BREAKS = new LinkedHashMap<>();

    static {
        BREAKS.put(LintCodes.PLUGIN_JSON, kit -> delete(kit.resolve("plugin/plugin.json")));
        BREAKS.put(LintCodes.FRONTMATTER, kit -> Fixture.write(kit.resolve("plugin/skills/foo/SKILL.md"), "No front matter here.\n"));
        BREAKS.put(LintCodes.NAME_MISMATCH, kit -> Fixture.write(kit.resolve("plugin/agents/bar.agent.md"),
                Fixture.agent("other")));
        BREAKS.put(LintCodes.DUPLICATE_NAME, kit -> {
            Fixture.write(kit.resolve("plugin/agents/baz.agent.md"), Fixture.agent("bar"));
        });
        BREAKS.put(LintCodes.AGENT_MODEL, kit -> Fixture.write(kit.resolve("plugin/agents/bar.agent.md"),
                Fixture.agent("bar").replace("model: claude-sonnet-5.5\n", "")));
        BREAKS.put(LintCodes.AGENT_INSTRUCTIONS, kit -> Fixture.write(kit.resolve("plugin/agents/bar.agent.md"),
                Fixture.agent("bar").replace("include-custom-instructions: true", "include-custom-instructions: false")));
        BREAKS.put(LintCodes.AGENT_WEB_TOOL, kit -> Fixture.write(kit.resolve("plugin/agents/bar.agent.md"),
                Fixture.agent("bar").replace("\"edit\"", "\"web_fetch\"")));
        BREAKS.put(LintCodes.AGENT_NOT_BRIEF_LIMITED, kit -> Fixture.write(kit.resolve("plugin/agents/bar.agent.md"),
                Fixture.agent("bar").replace("Works only from an aisdlc brief, for tests.", "Helps with tests.")));
        BREAKS.put(LintCodes.SKILL_MODEL_INVOCABLE, kit -> Fixture.write(kit.resolve("plugin/skills/foo/SKILL.md"),
                Fixture.skill("foo").replace("disable-model-invocation: true\n", "")));
        BREAKS.put(LintCodes.MISSING_FILE, kit -> delete(kit.resolve("plugin/skills/foo/references/a.md")));
        BREAKS.put(LintCodes.BODY_BUDGET, kit -> Fixture.write(kit.resolve("plugin/skills/foo/SKILL.md"),
                Fixture.padded(Fixture.skill("foo"), 61)));
        BREAKS.put(LintCodes.PLUGIN_HOOKS, kit -> Fixture.write(kit.resolve("plugin/hooks/hooks.json"), "{}\n"));
        BREAKS.put(LintCodes.PLUGIN_CONTENT, kit -> Fixture.write(kit.resolve("plugin/skills/foo/run.ps1"), "x\n"));
        BREAKS.put(LintCodes.PLATFORM_NAME_REUSE, kit -> {
            Fixture.write(kit.resolve("plugin/skills/plan/SKILL.md"), Fixture.skill("plan"));
            Fixture.write(kit.resolve("plugin/skills/plan/references/a.md"), "x\n");
        });
        BREAKS.put(LintCodes.TEAM_YAML, kit -> Fixture.write(kit.resolve("team.yaml"), "branches: [unclosed\n  prefix: x: y\n"));
        BREAKS.put(LintCodes.WRITING, kit -> Fixture.write(kit.resolve("instructions/team.instructions.md"),
                "Write every reply in the form that the reviewers of the team have agreed with the architects over the last few months of work.\n"));
    }

    static Stream<String> codes() {
        return LintCodes.ALL.stream();
    }

    private static void delete(Path file) {
        try {
            Files.delete(file);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void everyCodeInTheSpecHasAFixture() {
        assertThat(BREAKS.keySet()).containsExactlyInAnyOrderElementsOf(LintCodes.ALL);
        assertThat(LintCodes.ALL).hasSize(16);
    }

    @Test
    void theCleanTeamKitPasses(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        LintResult r = new KitLinter().lint(kit, Fixture.team(platform));
        assertThat(r.findings()).isEmpty();
        assertThat(r.ok()).isTrue();
    }

    @Test
    void anInstructionFileOverItsLinesWarnsAndNeverFails(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        StringBuilder sb = new StringBuilder("# Team rules\n\n");
        for (int i = 1; sb.toString().split("\n", -1).length <= LintCodes.INSTRUCTION_LINES + 1; i++) {
            sb.append("Keep each method short.\n\n");
        }
        Fixture.write(kit.resolve("instructions/team.instructions.md"), sb.toString());
        LintResult r = new KitLinter().lint(kit, Fixture.team(platform));
        assertThat(r.ok()).as("failures: %s", r.failures()).isTrue();
        assertThat(r.warnings()).extracting(LintFinding::code).containsExactly(LintCodes.INSTRUCTIONS_BUDGET);
        assertThat(r.warnings().get(0).message()).contains("microskill");
        assertThat(LintCodes.ALL).doesNotContain(LintCodes.INSTRUCTIONS_BUDGET);
        // the platform's own files are far under the cap (DD-31 rule 6: the two are 75 lines together)
        Path real = Path.of("..", "platform").toAbsolutePath().normalize();
        LintResult own = new KitLinter().lint(real, LintOptions.defaults());
        assertThat(own.warnings()).extracting(LintFinding::code).doesNotContain(LintCodes.INSTRUCTIONS_BUDGET);
    }

    @ParameterizedTest
    @MethodSource("codes")
    void eachBrokenKitFailsWithItsCode(String code, @TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Path platform = Fixture.platformPlugin(tmp.resolve("platform"));
        BREAKS.get(code).accept(kit);
        LintResult r = new KitLinter().lint(kit, Fixture.team(platform));
        assertThat(r.hasFailure(code)).as("failures: %s", r.failures()).isTrue();
        assertThat(r.ok()).isFalse();
        // the fixture breaks one rule, so no other code fails
        // a second agent file with a used name also has the wrong name for its file
        List<String> expected = code.equals(LintCodes.DUPLICATE_NAME) ? List.of(LintCodes.NAME_MISMATCH, code) : List.of(code);
        assertThat(Fixture.codes(r)).as("codes of %s", code).containsExactlyInAnyOrderElementsOf(expected);
    }
}
