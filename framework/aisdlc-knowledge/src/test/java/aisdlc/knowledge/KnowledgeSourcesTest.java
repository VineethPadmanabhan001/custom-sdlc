package aisdlc.knowledge;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.UserHome;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KnowledgeSourcesTest {

    private static Config teamConfig(Map<String, Object> knowledge) {
        return Config.of(Map.of(), Map.of("knowledge", knowledge), Map.of());
    }

    private static Map<String, Object> source(String name) {
        return Map.of("name", name, "url", "https://dev.azure.com/org/project/_git/" + name);
    }

    @Test
    void sourcesComeInTheirListedOrderThenTheTeamKitWithTheirCommits(@TempDir Path tmp) {
        // a shared source: a repo with a bare remote, cloned into the user home as setup would
        Path work = tmp.resolve("shared-work");
        Fx.skill(work.resolve("knowledge"), "security.token-service");
        Path bare = Fx.bare(work, tmp.resolve("remotes/shared.git"));
        UserHome home = UserHome.of(tmp.resolve("home"));
        Fx.cloneInto(bare, home.knowledgeSourceDir("shared"));
        String sharedCommit = new Git(work).headCommit();

        // the team kit: a plain folder, then a git repo
        Path team = tmp.resolve("team-kit");
        Fx.skill(team.resolve("knowledge"), "integration.carrier-gateway");

        Config config = teamConfig(Map.of("sources", List.of(source("shared"), source("missing"))));
        KnowledgeSources.Located located = KnowledgeSources.locate(config, home, team);
        assertThat(located.sources()).extracting(KnowledgeSource::name).containsExactly("shared", "team");
        assertThat(located.sources()).extracting(KnowledgeSource::order).containsExactly(0, 1);
        KnowledgeSource shared = located.sources().get(0);
        assertThat(shared.folder()).isEqualTo(home.knowledgeSourceDir("shared").resolve("knowledge"));
        assertThat(shared.commit()).isEqualTo(sharedCommit).hasSize(40);
        assertThat(located.sources().get(1).commit()).isNull();
        assertThat(located.warnings()).singleElement().satisfies(w -> assertThat(w)
                .startsWith("knowledge source 'missing' skipped: no clone"));

        Git teamGit = Git.init(team);
        teamGit.run("add", "-A");
        String teamCommit = teamGit.commit("kit");
        assertThat(KnowledgeSources.locate(config, home, team).sources().get(1).commit()).isEqualTo(teamCommit);

        Catalogue c = Catalogue.load(config, home, team);
        assertThat(c.skills()).extracting(Catalogue.Entry::id, Catalogue.Entry::source).containsExactly(
                org.assertj.core.groups.Tuple.tuple("security.token-service", "shared"),
                org.assertj.core.groups.Tuple.tuple("integration.carrier-gateway", "team"));
        assertThat(c.sources()).extracting(Catalogue.Source::commit).containsExactly(sharedCommit, teamCommit);
        assertThat(c.warnings()).anyMatch(w -> w.contains("'missing' skipped"));

        // once written, load reads the file
        c.write(home.catalogueFile());
        Catalogue fromFile = Catalogue.load(config, home, null);
        assertThat(fromFile.skills()).isEqualTo(c.skills());
    }

    @Test
    void badEntriesAreSkippedWithAWarning(@TempDir Path tmp) {
        UserHome home = UserHome.of(tmp.resolve("home"));
        Fx.skill(home.knowledgeSourceDir("shared").resolve("knowledge"), "security.token-service");
        Config config = teamConfig(Map.of("sources", List.of(source("shared"), source("team"), source("Bad Name"),
                Map.of("url", "x"), "just-text", source("shared"))));
        KnowledgeSources.Located located = KnowledgeSources.locate(config, home, null);
        assertThat(located.sources()).extracting(KnowledgeSource::name).containsExactly("shared");
        assertThat(located.warnings()).hasSize(5);
        assertThat(located.warnings()).anyMatch(w -> w.contains("'team' is the team kit's"))
                .anyMatch(w -> w.contains("'Bad Name' skipped: the name must be"))
                .anyMatch(w -> w.contains("entry 4 has no name"))
                .anyMatch(w -> w.contains("entry 5 is not a { name, url } map"))
                .anyMatch(w -> w.contains("'shared' is listed twice"));
    }

    @Test
    void aTeamKitWithoutAKnowledgeFolderAddsNothingAndNoWarning(@TempDir Path tmp) {
        Path team = tmp.resolve("team-kit");
        Fx.write(team.resolve("team.yaml"), "branches:\n  prefix: t\n");
        KnowledgeSources.Located located = KnowledgeSources.locate(teamConfig(Map.of()), null, team);
        assertThat(located.sources()).isEmpty();
        assertThat(located.warnings()).isEmpty();
        assertThat(Catalogue.load(teamConfig(Map.of()), null, team).skills()).isEmpty();
    }

    @Test
    void withoutAUserHomeAConfiguredSourceIsSkipped(@TempDir Path tmp) {
        KnowledgeSources.Located located = KnowledgeSources.locate(teamConfig(Map.of("sources", List.of(source("shared")))),
                null, null);
        assertThat(located.sources()).isEmpty();
        assertThat(located.warnings()).singleElement().satisfies(w -> assertThat(w).contains("no user home"));
    }

    @Test
    void theReplaceMapComesFromTheConfiguration() {
        Config config = teamConfig(Map.of("replace", Map.of("errors.exception-handling", "errors.exception-handling-team-x")));
        assertThat(Catalogue.replaceOf(config)).containsExactly(Map.entry("errors.exception-handling",
                "errors.exception-handling-team-x"));
    }
}
