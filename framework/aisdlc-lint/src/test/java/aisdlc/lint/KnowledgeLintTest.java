package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The finer points of the knowledge rules (slice 2 spec section 8.4), beyond the one fixture per code. */
class KnowledgeLintTest {

    private final KitLinter linter = new KitLinter();

    private static List<String> codes(LintResult r) {
        return r.findings().stream().map(LintFinding::code).distinct().toList();
    }

    @Test
    void aKnowledgeOnlyRepoGetsNoPluginRulesEvenAsATeamKit(@TempDir Path tmp) {
        Path repo = Fixture.knowledge(tmp.resolve("shared"));
        Fixture.write(repo.resolve("README.md"), "The shared knowledge.\n");
        LintResult r = linter.lint(repo, LintOptions.defaults().asTeam(null));
        assertThat(r.knowledgeOnly()).isTrue();
        assertThat(r.findings()).isEmpty();
    }

    @Test
    void aFolderWithAPluginJsonIsAPluginNotAKnowledgeOnlyRepo(@TempDir Path tmp) {
        Path flat = Fixture.knowledge(Fixture.plugin(tmp.resolve("flat"), "flat-kit"));
        LintResult plain = linter.lint(flat, LintOptions.defaults());
        assertThat(plain.knowledgeOnly()).isFalse();
        assertThat(plain.findings()).isEmpty();
        // a flat team kit's knowledge folder belongs to the kit, not to its plugin
        Fixture.write(flat.resolve("team.yaml"), "branches:\n  prefix: t\n");
        LintResult team = linter.lint(flat, Fixture.team(Fixture.platformPlugin(tmp.resolve("platform"))));
        assertThat(team.findings()).isEmpty();
    }

    @Test
    void aKnowledgeFolderInsideThePluginIsPluginContent(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Fixture.write(kit.resolve("plugin/knowledge/resilience-timeouts/SKILL.md"), Fixture.TIMEOUTS);
        LintResult r = linter.lint(kit, Fixture.team(Fixture.platformPlugin(tmp.resolve("platform"))));
        assertThat(codes(r)).containsExactly(LintCodes.PLUGIN_CONTENT);
    }

    @Test
    void hooksAndMcpServersInAnyFormAreScripts(@TempDir Path tmp) {
        Path repo = Fixture.knowledge(tmp.resolve("shared"));
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/hooks.json"), "{}\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/.mcp.json"), "{}\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/hooks/readme.md"), "Hooks.\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/servers.json"), "{ \"mcpServers\": { \"x\": {} } }\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/servers.yaml"), "mcp-servers:\n  x: {}\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/data.json"), "{ \"servers\": 1 }\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/broken.yaml"), "a: [unclosed\n");
        Fixture.write(repo.resolve("knowledge/integration-carrier-gateway/tool.jar"), "x");
        LintResult r = linter.lint(repo, LintOptions.defaults());
        assertThat(r.failures()).extracting(LintFinding::file).containsExactly(
                "knowledge/integration-carrier-gateway/tool.jar",
                "knowledge/resilience-timeouts/.mcp.json",
                "knowledge/resilience-timeouts/hooks",
                "knowledge/resilience-timeouts/hooks.json",
                "knowledge/resilience-timeouts/servers.json",
                "knowledge/resilience-timeouts/servers.yaml");
        assertThat(codes(r)).containsExactly(LintCodes.KNOWLEDGE_SCRIPT);
    }

    @Test
    void gitFilesAndPlainFilesAtTheRootAreAllowed(@TempDir Path tmp) {
        Path repo = Fixture.knowledge(tmp.resolve("shared"));
        Fixture.write(repo.resolve("knowledge/.gitkeep"), "");
        Fixture.write(repo.resolve("knowledge/README.md"), "Skills.\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/limits.csv"), "client,ms\nx,500\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/notes.txt"), "Notes.\n");
        Fixture.write(repo.resolve("knowledge/resilience-timeouts/sample.yml"), "timeout: 5s\n");
        assertThat(linter.lint(repo, LintOptions.defaults()).findings()).isEmpty();

        Fixture.write(repo.resolve("knowledge/Makefile"), "all:\n");
        assertThat(linter.lint(repo, LintOptions.defaults()).failures()).extracting(LintFinding::code, LintFinding::file)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(LintCodes.KNOWLEDGE_FILE_TYPE, "knowledge/Makefile"));
    }

    @Test
    void aFolderWithoutSkillMdWarns(@TempDir Path tmp) {
        Path repo = Fixture.knowledge(tmp.resolve("shared"));
        Fixture.write(repo.resolve("knowledge/shared-examples/example.md"), "An example.\n");
        LintResult r = linter.lint(repo, LintOptions.defaults());
        assertThat(r.ok()).isTrue();
        assertThat(r.warnings()).extracting(LintFinding::code, LintFinding::file).containsExactly(
                org.assertj.core.groups.Tuple.tuple(LintCodes.KNOWLEDGE_SECTION, "knowledge/shared-examples/"));
    }

    @Test
    void aRequiresOnAnotherSourcesSkillResolvesWhenThatSourceIsKnown(@TempDir Path tmp) {
        Path repo = Fixture.knowledge(tmp.resolve("team"));
        Fixture.edit(repo.resolve("knowledge/integration-carrier-gateway/SKILL.md"), "aisdlc-requires: \"resilience.timeouts\"",
                "aisdlc-requires: \"resilience.timeouts, security.token-service\"");
        LintResult alone = linter.lint(repo, LintOptions.defaults());
        assertThat(alone.warnings()).singleElement().satisfies(w -> {
            assertThat(w.code()).isEqualTo(LintCodes.KNOWLEDGE_REQUIRES);
            assertThat(w.message()).isEqualTo("requires 'security.token-service', which is not in this source");
        });
        LintResult known = linter.lint(repo, LintOptions.defaults().withKnownSkillIds(Set.of("security.token-service")));
        assertThat(known.findings()).isEmpty();
    }

    @Test
    void strictMakesTheKitsOwnWarningsFailuresToo(@TempDir Path tmp) {
        Path kit = Fixture.teamKit(tmp.resolve("kit"));
        Fixture.write(kit.resolve("team.yaml"), "branches:\n  prefix: team\nnetwork:\n  route: direct\n");
        LintOptions options = Fixture.team(Fixture.platformPlugin(tmp.resolve("platform")));
        LintResult r = linter.lint(kit, options);
        assertThat(r.ok()).isTrue();
        assertThat(r.warnings()).extracting(LintFinding::code).containsExactly(LintCodes.TEAM_YAML);
        LintResult strict = linter.lint(kit, options.withStrict(true));
        assertThat(strict.ok()).isFalse();
        assertThat(strict.failures()).extracting(LintFinding::code).containsExactly(LintCodes.TEAM_YAML);
        assertThat(options.withStrict(true).asTeam(null).strict()).isTrue();
    }

    @Test
    void aTeamKitWithASafetyProblemInItsKnowledgeFailsAsSetupWould(@TempDir Path tmp) {
        Path kit = Fixture.knowledge(Fixture.teamKit(tmp.resolve("kit")));
        Fixture.write(kit.resolve("knowledge/resilience-timeouts/run.sh"), "echo\n");
        LintResult r = linter.lint(kit, Fixture.team(Fixture.platformPlugin(tmp.resolve("platform"))));
        assertThat(r.ok()).isFalse();
        assertThat(r.withCodes(LintCodes.KNOWLEDGE_SAFETY)).extracting(LintFinding::file)
                .containsExactly("knowledge/resilience-timeouts/run.sh");
        assertThat(r.withCodes(LintCodes.KNOWLEDGE_STRUCTURE)).isEmpty();
    }

    @Test
    void theFourArgumentOptionsStayNotStrictWithNoOtherSource() {
        LintOptions o = new LintOptions(true, 60, 250, null);
        assertThat(o.strict()).isFalse();
        assertThat(o.knownSkillIds()).isEmpty();
        assertThat(new LintOptions(false, 1, 2, null, 80.0, true, null).knownSkillIds()).isEmpty();
    }
}
