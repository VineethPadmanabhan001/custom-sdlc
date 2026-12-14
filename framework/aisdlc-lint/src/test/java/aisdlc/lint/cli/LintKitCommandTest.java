package aisdlc.lint.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

class LintKitCommandTest {

    private record Run(int exit, String out) { }

    private static Run run(Locations loc, String... args) {
        StringWriter out = new StringWriter();
        CommandLine cmd = new CommandLine(new LintKitCommand(loc));
        cmd.setOut(new PrintWriter(out));
        cmd.setErr(new PrintWriter(new StringWriter()));
        cmd.setExecutionExceptionHandler((e, c, r) -> e instanceof AisdlcException a ? a.exitCode() : 4);
        int exit = cmd.execute(args);
        return new Run(exit, out.toString().replace("\r\n", "\n"));
    }

    private static void write(Path file, String text) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, text);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static final String SKILL = "---\nname: foo\ndescription: Does foo.\ndisable-model-invocation: true\n---\nBody\n";
    private static final String AGENT = "---\nname: bar\ndescription: Works only from an aisdlc brief.\nmodel: m\n"
            + "include-custom-instructions: true\ntools: [\"view\"]\n---\nBody\n";

    private static Path plugin(Path dir) {
        write(dir.resolve("plugin.json"), "{ \"name\": \"p\" }");
        write(dir.resolve("skills/foo/SKILL.md"), SKILL);
        write(dir.resolve("agents/bar.agent.md"), AGENT);
        return dir;
    }

    @Test
    void aCleanFolderExitsZeroAndSaysOk(@TempDir Path tmp) {
        Run r = run(Locations.of(null, null), plugin(tmp.resolve("p")).toString());
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("OK - 0 failure(s), 0 warning(s)");
    }

    @Test
    void aFailureExitsOneAndPrintsItsCode(@TempDir Path tmp) {
        Path p = plugin(tmp.resolve("p"));
        write(p.resolve("agents/bar.agent.md"), AGENT.replace("include-custom-instructions: true\n", ""));
        Run r = run(Locations.of(null, null), p.toString());
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.out()).contains("FAIL agent-instructions  agents/bar.agent.md:").contains("FAILED");
    }

    @Test
    void jsonListsFailuresAndWarnings(@TempDir Path tmp) {
        Path p = plugin(tmp.resolve("p"));
        write(p.resolve("skills/foo/SKILL.md"), SKILL.replace("disable-model-invocation: true\n", ""));
        Run r = run(Locations.of(null, null), p.toString(), "--json");
        assertThat(r.exit()).isEqualTo(1);
        JsonNode j = Json.parse(r.out());
        assertThat(j.get("ok").asBoolean()).isFalse();
        assertThat(j.get("team").asBoolean()).isFalse();
        assertThat(j.get("failures")).hasSize(1);
        assertThat(j.get("failures").get(0).get("code").asText()).isEqualTo("skill-model-invocable");
        assertThat(j.get("failures").get(0).get("file").asText()).isEqualTo("skills/foo/SKILL.md");
        assertThat(j.get("warnings")).isEmpty();
    }

    @Test
    void withNoFolderItLintsTheTeamKitAsATeamKit(@TempDir Path tmp) {
        Path platformHome = tmp.resolve("home");
        plugin(platformHome.resolve("plugin"));
        Path kit = tmp.resolve("kit");
        write(kit.resolve("team.yaml"), "branches:\n  prefix: t\n");
        plugin(kit.resolve("plugin"));   // reuses the platform's names
        Run r = run(Locations.of(platformHome, kit), "--json");
        JsonNode j = Json.parse(r.out());
        assertThat(r.exit()).isEqualTo(1);
        assertThat(j.get("team").asBoolean()).isTrue();
        assertThat(j.get("dir").asText()).endsWith("/kit");
        assertThat(j.get("failures").findValuesAsText("code")).containsOnly("platform-name-reuse");
    }

    @Test
    void withNoFolderAndNoKitItLintsThePlatformPlugin(@TempDir Path tmp) {
        Path platformHome = tmp.resolve("home");
        plugin(platformHome.resolve("plugin"));
        Run r = run(Locations.of(platformHome, null), "--json");
        assertThat(r.exit()).isZero();
        JsonNode j = Json.parse(r.out());
        assertThat(j.get("dir").asText()).endsWith("/home/plugin");
        assertThat(j.get("team").asBoolean()).isFalse();
    }

    @Test
    void withNothingToLintItIsAUsageError() {
        assertThat(run(Locations.of(null, null)).exit()).isEqualTo(2);
    }

    @Test
    void aMissingFolderIsAUsageError(@TempDir Path tmp) {
        assertThat(run(Locations.of(null, null), tmp.resolve("nope").toString()).exit()).isEqualTo(2);
    }

    @Test
    void theTeamOptionTurnsOnTheTeamChecks(@TempDir Path tmp) {
        Path kit = tmp.resolve("kit");
        write(kit.resolve("team.yaml"), "branches:\n  prefix: t\n");
        plugin(kit.resolve("plugin"));
        write(kit.resolve("plugin/hooks/h.json"), "{}");
        assertThat(run(Locations.of(null, null), kit.toString()).exit()).isZero();
        Run r = run(Locations.of(null, null), kit.toString(), "--team");
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.out()).contains("plugin-hooks");
    }

    @Test
    void limitsComeFromPlatformYaml(@TempDir Path tmp) {
        Path home = tmp.resolve("home");
        write(home.resolve("platform.yaml"), "lint:\n  maxLines: { skill: 3, agent: 250 }\n");
        Path p = plugin(tmp.resolve("p"));
        Run r = run(Locations.of(home, null), p.toString());
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.out()).contains("body-budget  skills/foo/SKILL.md").contains("limit of 3");
    }

    @Test
    void updateBudgetPrintsItsChangesAndWritesTheFile(@TempDir Path tmp) {
        Path p = plugin(tmp.resolve("p"));
        write(p.resolve("lint-budget.json"), "{ \"files\": { \"skills/foo/SKILL.md\": 50 } }");
        Run r = run(Locations.of(null, null), p.toString(), "--update-budget");
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("budget: lowered skills/foo/SKILL.md: 50 -> 6");
        JsonNode budget = Json.readTree(p.resolve("lint-budget.json"));
        assertThat(budget.get("files").get("skills/foo/SKILL.md").asInt()).isEqualTo(6);
    }

    // ---- slice 2: knowledge sources and --strict (section 8.4) ----

    private static final String SKILL_MD = """
            ---
            name: resilience-timeouts
            description: Set timeouts on calls to other systems.
            metadata:
              aisdlc-id: resilience.timeouts
              aisdlc-kind: practice
              aisdlc-requires: "security.token-service"
            ---
            ## Use when
            The service calls another system.

            ## Questions
            - How long may one call take?

            ## Must
            M1. Set a timeout on every client.

            ## How
            Set it in the client configuration.

            ## Check
            M1: Each client sets a timeout.
            """;

    @Test
    void aKnowledgeOnlyRepoSaysSoAndWarnsWithoutFailing(@TempDir Path tmp) {
        Path repo = tmp.resolve("shared");
        write(repo.resolve("knowledge/resilience-timeouts/SKILL.md"), SKILL_MD);
        Run r = run(Locations.of(null, null), repo.toString());
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("WARN knowledge-requires  knowledge/resilience-timeouts/SKILL.md: requires"
                + " 'security.token-service'").contains("(knowledge source): OK - 0 failure(s), 1 warning(s)");
    }

    @Test
    void strictFailsOnAWarning(@TempDir Path tmp) {
        Path repo = tmp.resolve("shared");
        write(repo.resolve("knowledge/resilience-timeouts/SKILL.md"), SKILL_MD);
        Run r = run(Locations.of(null, null), repo.toString(), "--strict");
        assertThat(r.exit()).isEqualTo(1);
        assertThat(r.out()).contains("FAIL knowledge-requires").contains("(knowledge source) (strict): FAILED");
        JsonNode j = Json.parse(run(Locations.of(null, null), repo.toString(), "--strict", "--json").out());
        assertThat(j.get("knowledgeOnly").asBoolean()).isTrue();
        assertThat(j.get("strict").asBoolean()).isTrue();
        assertThat(j.get("ok").asBoolean()).isFalse();
        assertThat(j.get("failures").findValuesAsText("code")).containsExactly("knowledge-requires");
    }

    @Test
    void aRequiresOnTheTeamKitsSkillResolves(@TempDir Path tmp) {
        Path repo = tmp.resolve("shared");
        write(repo.resolve("knowledge/resilience-timeouts/SKILL.md"), SKILL_MD);
        Path kit = tmp.resolve("kit");
        write(kit.resolve("knowledge/security-token-service/SKILL.md"), SKILL_MD
                .replace("resilience-timeouts", "security-token-service")
                .replace("aisdlc-id: resilience.timeouts", "aisdlc-id: security.token-service")
                .replace("  aisdlc-requires: \"security.token-service\"\n", ""));
        Run r = run(Locations.of(null, kit), repo.toString(), "--strict");
        assertThat(r.exit()).as(r.out()).isZero();
        assertThat(r.out()).contains("OK - 0 failure(s), 0 warning(s)");
        // the team kit linted by itself does not count its own skills twice
        Run own = run(Locations.of(null, kit), kit.toString(), "--json");
        assertThat(Json.parse(own.out()).get("warnings")).isEmpty();
    }

    @Test
    void aSafetyProblemFailsWithoutStrict(@TempDir Path tmp) {
        Path repo = tmp.resolve("shared");
        write(repo.resolve("knowledge/resilience-timeouts/SKILL.md"), SKILL_MD.replace("  aisdlc-requires: \"security.token-service\"\n", ""));
        write(repo.resolve("knowledge/resilience-timeouts/setup.ps1"), "x");
        Run r = run(Locations.of(null, null), repo.toString(), "--json");
        assertThat(r.exit()).isEqualTo(1);
        JsonNode j = Json.parse(r.out());
        assertThat(j.get("strict").asBoolean()).isFalse();
        assertThat(j.get("failures").findValuesAsText("code")).containsExactly("knowledge-script");
    }
}
