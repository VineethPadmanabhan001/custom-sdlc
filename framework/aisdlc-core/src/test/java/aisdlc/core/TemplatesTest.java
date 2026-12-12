package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TemplatesTest {

    @TempDir
    Path tmp;

    Path repo;
    Path home;
    Path team;
    Templates templates;

    @BeforeEach
    void setUp() throws Exception {
        repo = tmp.resolve("repo");
        home = tmp.resolve("home");
        team = tmp.resolve("team");
        Files.createDirectories(repo);
        templates = new Templates(repo, Locations.of(home, team));
    }

    private void put(Path base, String name, String text) throws Exception {
        Path p = base.resolve(name);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    @Test
    void repoWinsOverTeamWinsOverPlatform() throws Exception {
        put(home, "templates/a.md", "platform");
        assertThat(templates.read("a.md")).isEqualTo("platform");
        put(team, "templates/a.md", "team");
        assertThat(templates.read("a.md")).isEqualTo("team");
        put(repo, ".aisdlc/templates/a.md", "repo");
        assertThat(templates.read("a.md")).isEqualTo("repo");
        assertThat(templates.resolve("a.md")).isEqualTo(repo.resolve(".aisdlc/templates/a.md"));
    }

    @Test
    void nestedNamesAndFallThrough() throws Exception {
        put(home, "templates/briefs/grill-round.md", "p");
        put(team, "templates/briefs/clarify.md", "t");
        assertThat(templates.read("briefs/grill-round.md")).isEqualTo("p");
        assertThat(templates.read("briefs/clarify.md")).isEqualTo("t");
        assertThat(templates.exists("briefs/nope.md")).isFalse();
        assertThat(templates.find("briefs/nope.md")).isNull();
    }

    @Test
    void missingTemplateIsAnInternalError() {
        assertThatThrownBy(() -> templates.resolve("none.md"))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(4);
                    assertThat(e.getMessage()).contains("none.md");
                });
    }

    @Test
    void worksWithoutTeamKitOrPlatformHome() throws Exception {
        Templates bare = new Templates(repo, Locations.of(null, null));
        assertThat(bare.exists("a.md")).isFalse();
        put(repo, ".aisdlc/templates/a.md", "r");
        assertThat(bare.read("a.md")).isEqualTo("r");
    }

    @Test
    void renderReplacesPlaceholdersOnly() throws Exception {
        put(home, "templates/t.md", "Feature {{feature}} round {{ round }}\r\n{{unknown}} {not} {{feature}}\n");
        String out = templates.render("t.md", Map.of("feature", "order-status", "round", "2"));
        assertThat(out).isEqualTo("Feature order-status round 2\n{{unknown}} {not} order-status\n");
    }

    @Test
    void renderIsASinglePassAndKeepsSpecialCharacters() {
        String out = Templates.renderText("A={{a}} B={{b}}", Map.of("a", "{{b}} $1 \\ x", "b", "bee"));
        assertThat(out).isEqualTo("A={{b}} $1 \\ x B=bee");
    }

    @Test
    void namesCannotEscape() {
        for (String bad : new String[] {"../x.md", "/etc/x", "a/../../x", "C:/x", "a\\b"}) {
            assertThatThrownBy(() -> templates.find(bad)).as(bad).isInstanceOf(AisdlcException.class);
        }
    }
}
