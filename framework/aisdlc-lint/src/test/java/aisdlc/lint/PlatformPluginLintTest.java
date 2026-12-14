package aisdlc.lint;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** WP23: the platform plugin lints clean on every build (spec 15.6, 19). Runs against whatever is in {@code platform/plugin}. */
class PlatformPluginLintTest {

    static final Path PLATFORM = Path.of("..", "platform").toAbsolutePath().normalize();

    @Test
    void thePlatformPluginLintsClean() {
        Path plugin = PLATFORM.resolve("plugin");
        assertThat(plugin).isDirectory();
        aisdlc.core.Config config = aisdlc.core.Config.load(PLATFORM, aisdlc.core.Locations.of(PLATFORM, null));
        LintOptions options = new LintOptions(false, config.getInt("lint.maxLines.skill", 60),
                config.getInt("lint.maxLines.agent", 250), null);
        LintResult r = new KitLinter().lint(plugin, options);
        assertThat(r.failures()).as("lint failures in platform/plugin").isEmpty();
    }

    @Test
    void thePlatformPluginHasItsSkillsAndAgents() {
        Path plugin = PLATFORM.resolve("plugin");
        assertThat(plugin.resolve("plugin.json")).isRegularFile();
        assertThat(plugin.resolve("agents")).isDirectory();
        assertThat(plugin.resolve("skills")).isDirectory();
    }

    @Test
    void thePlatformPluginHoldsOnlyWhatATeamKitPluginMayHold() {
        PluginContents contents = PluginContents.of(KitLayout.of(PLATFORM.resolve("plugin")));
        assertThat(contents.violations()).isEmpty();
        assertThat(contents.allowed()).contains("plugin.json", "skills/start/SKILL.md", "agents/planner.agent.md");
    }
}
