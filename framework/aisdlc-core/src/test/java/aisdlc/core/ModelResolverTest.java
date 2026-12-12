package aisdlc.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModelResolverTest {

    private static Config config(Map<String, Object> platform, Map<String, Object> team) {
        return Config.of(platform, team, Map.of());
    }

    private static Map<String, Object> models(String strong) {
        return Map.of("models", Map.of(
                "tiers", Map.of("strong", strong, "standard", "claude-sonnet-5.5"),
                "agents", Map.of("griller", "strong", "builder", "standard")));
    }

    @Test
    void mapsAgentThroughItsTier() {
        ModelResolver r = new ModelResolver(config(models("claude-opus-5.5"), Map.of()));
        assertThat(r.configured("aisdlc:griller")).contains("claude-opus-5.5");
        assertThat(r.configured("griller")).contains("claude-opus-5.5");
        assertThat(r.resolve("aisdlc:builder", "x")).isEqualTo("claude-sonnet-5.5");
    }

    @Test
    void unmappedAgentKeepsItsFileModel() {
        ModelResolver r = new ModelResolver(config(models("claude-opus-5.5"), Map.of()));
        assertThat(r.configured("team-x:helper")).isEmpty();
        assertThat(r.resolve("team-x:helper", "claude-haiku-5.5")).isEqualTo("claude-haiku-5.5");
    }

    @Test
    void teamCannotChangeModels() {
        Config c = config(models("claude-sonnet-5.5"), models("claude-opus-5.5"));
        assertThat(new ModelResolver(c).configured("griller")).contains("claude-sonnet-5.5");
        assertThat(c.warnings()).anySatisfy(w -> assertThat(w).contains("models"));
    }

    @Test
    void tierWithoutModelIsAnError() {
        ModelResolver r = new ModelResolver(Map.of(), Map.of("griller", "strong"));
        assertThatThrownBy(() -> r.configured("griller")).isInstanceOf(AisdlcException.class);
    }

    @Test
    void rendererWritesOnlyTheModelLine(@TempDir Path tmp) throws Exception {
        Path src = tmp.resolve("src");
        Files.createDirectories(src.resolve("agents"));
        Files.createDirectories(src.resolve("skills/grill"));
        String agent = "---\nname: griller\ndescription: test\nmodel: claude-sonnet-5.5\n"
                + "include-custom-instructions: true\n---\nBody with model: words that stay.\n";
        Files.writeString(src.resolve("agents/griller.agent.md"), agent, StandardCharsets.UTF_8);
        Files.writeString(src.resolve("plugin.json"), "{\"name\":\"aisdlc\"}", StandardCharsets.UTF_8);
        Files.writeString(src.resolve("skills/grill/SKILL.md"), "---\nname: grill\n---\nx\n", StandardCharsets.UTF_8);

        ModelResolver r = new ModelResolver(config(models("claude-opus-5.5"), Map.of()));
        List<PluginRenderer.Change> changes = new PluginRenderer(r).render(src, tmp.resolve("out"));

        assertThat(changes).containsExactly(new PluginRenderer.Change("griller", "claude-sonnet-5.5", "claude-opus-5.5"));
        String out = Files.readString(tmp.resolve("out/agents/griller.agent.md"), StandardCharsets.UTF_8);
        assertThat(out).contains("model: claude-opus-5.5\n").contains("Body with model: words that stay.");
        assertThat(tmp.resolve("out/plugin.json")).exists();
        assertThat(tmp.resolve("out/skills/grill/SKILL.md")).exists();
    }

    @Test
    void rendererRefusesNonEmptyTarget(@TempDir Path tmp) throws Exception {
        Path src = Files.createDirectories(tmp.resolve("src"));
        Path out = Files.createDirectories(tmp.resolve("out"));
        Files.writeString(out.resolve("x"), "x", StandardCharsets.UTF_8);
        ModelResolver r = new ModelResolver(config(models("claude-opus-5.5"), Map.of()));
        assertThatThrownBy(() -> new PluginRenderer(r).render(src, out)).isInstanceOf(AisdlcException.class);
    }
}
