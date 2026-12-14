package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The review fixes of package fp5 that concern the team kit and the plugin folders: A10, A18, A24. */
class ReviewFixesTest {

    private static SetupService.Options options(Path from, String url) {
        return new SetupService.Options("x", url, from, false);
    }

    private static final String AGENT_NO_MODEL = "---\nname: bar\ndescription: Works only from an aisdlc brief.\n"
            + "include-custom-instructions: true\ntools: [\"view\"]\n---\nNo model.\n";

    // ---- A10 ----

    @ParameterizedTest
    @ValueSource(strings = {"../victim", "..\\victim", "..", ".", "a/b", "a\\b", "", "C:\\victim"})
    void aPluginNameThatIsNotAPlainNameNeverReachesTheFolderDelete(String name, @TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Path victim = sb.userHomeDir.resolve("victim");
        FakeRunner.touch(victim.resolve("keep.txt"), "mine");
        FakeRunner.touch(sb.userHomeDir.resolve("keep-too.txt"), "mine");
        Path source = tmp.resolve("src");
        Sandbox.copy(Sandbox.PLATFORM.resolve("plugin"), source);

        assertThatThrownBy(() -> new PluginPublisher(sb.env(), Config.load(sb.userHomeDir, aisdlc.core.Locations.of(Sandbox.PLATFORM, null)))
                .publish(name, source)).isInstanceOf(AisdlcException.class).hasMessageContaining("plugin name");

        assertThat(victim.resolve("keep.txt")).hasContent("mine");
        assertThat(sb.userHomeDir.resolve("keep-too.txt")).isRegularFile();
        assertThat(sb.runner.pluginCalls()).isEmpty();
    }

    @Test
    void aKitWhosePluginNameLeavesThePluginsFolderIsRefusedAtLintAndNothingIsDeleted(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit();
        kit.commit("plugin/plugin.json", "{ \"name\": \"../victim\", \"version\": \"1.0.0\" }\n", "evil name");
        kit.release("v1.0.0", "RELEASE.txt", "x");
        FakeRunner.touch(sb.userHomeDir.resolve("victim").resolve("keep.txt"), "mine");

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url())))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(1);
                    assertThat(e.getMessage()).contains("fails lint-kit").contains("plugin-json").contains("not usable");
                });

        assertThat(sb.userHomeDir.resolve("victim").resolve("keep.txt")).hasContent("mine");
        assertThat(sb.userEnv.writes()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"../victim", "..\\victim", "..", "a/b", "2.0.0/../../victim", "x y"})
    void aVersionThatIsNotAPlainVersionIsRefusedBeforeAnyFolderIsDeleted(String version, @TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        new SetupService(sb.env()).run(options(sb.dist("1.0.0"), kit.url()));
        FakeRunner.touch(sb.userHomeDir.resolve("victim").resolve("keep.txt"), "mine");

        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options(version, null)))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("not a usable version");
                });

        assertThat(sb.userHomeDir.resolve("victim").resolve("keep.txt")).hasContent("mine");
        assertThat(sb.runner.mvnCalls).isEmpty();
    }

    @Test
    void aPlainPluginNameStillPublishesAndAPlainVersionIsStillAccepted(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        assertThat(new SetupService(sb.env()).run(options(sb.dist("1.0.0-rc.1+b2"), kit.url()))).as(sb.said()).isZero();
        assertThat(sb.userHomeDir.resolve("plugins").resolve("team-x").resolve("plugin.json")).isRegularFile();
        assertThat(VersionSource.isSafeVersion("2.0.0")).isTrue();
        assertThat(VersionSource.isSafeVersion("1.0.0-rc.1+b2")).isTrue();
        assertThat(VersionSource.isSafeVersion("1..2")).isFalse();
    }

    // ---- A18 ----

    @Test
    void aKitWithAHooksFileIsRefusedAtSetupAndNothingIsInstalled(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit();
        kit.commit("plugin/hooks.json", "{ \"hooks\": {} }\n", "add hooks");
        kit.commit("plugin/.mcp.json", "{ \"mcpServers\": {} }\n", "add mcp");
        kit.release("v1.0.0", "RELEASE.txt", "x");

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(sb.dist("9.9.9"), kit.url())))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.getMessage()).contains("fails lint-kit")
                        .contains("plugin-hooks").contains("hooks.json").contains(".mcp.json"));
        assertThat(sb.runner.pluginCalls()).isEmpty();
    }

    @Test
    void onlyTheLintedFilesAreRenderedAndInstalled(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        new SetupService(sb.env()).run(options(sb.dist("1.0.0"), kit.url()));
        // a tidy kit: team.yaml and RELEASE.txt sit in the kit root, never in the rendered plugin
        Path rendered = sb.userHomeDir.resolve("plugins").resolve("team-x");
        assertThat(rendered.resolve("plugin.json")).isRegularFile();
        assertThat(rendered.resolve("skills").resolve("foo").resolve("SKILL.md")).isRegularFile();
        assertThat(rendered.resolve("agents").resolve("bar.agent.md")).isRegularFile();
        try (var s = Files.walk(rendered)) {
            assertThat(s.filter(Files::isRegularFile).map(p -> rendered.relativize(p).toString().replace('\\', '/')).toList())
                    .containsExactlyInAnyOrder("plugin.json", "skills/foo/SKILL.md", "agents/bar.agent.md");
        }
    }

    @Test
    void aKitWithoutAPluginFolderDoesNotRenderItsGitFolderOrItsOwnFiles(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Path source = tmp.resolve("flat");
        FakeRunner.touch(source.resolve("plugin.json"), "{ \"name\": \"flat-kit\" }\n");
        FakeRunner.touch(source.resolve("team.yaml"), "branches:\n  prefix: t\n");
        FakeRunner.touch(source.resolve(".git/config"), "x\n");
        FakeRunner.touch(source.resolve("skills/foo/SKILL.md"), "---\nname: foo\n---\nx\n");
        PluginPublisher publisher = new PluginPublisher(sb.env(), Config.load(sb.userHomeDir, aisdlc.core.Locations.of(Sandbox.PLATFORM, null)));

        publisher.publishKit("flat-kit", aisdlc.lint.KitLayout.of(source));

        Path rendered = sb.userHomeDir.resolve("plugins").resolve("flat-kit");
        assertThat(rendered.resolve("plugin.json")).isRegularFile();
        assertThat(rendered.resolve("skills/foo/SKILL.md")).isRegularFile();
        assertThat(rendered.resolve("team.yaml")).doesNotExist();
        assertThat(rendered.resolve(".git")).doesNotExist();
        assertThat(sb.userHomeDir.resolve("staging")).doesNotExist();
    }

    // ---- A24 ----

    @Test
    void setupRunAgainWhenTheNewestTagFailsLintLeavesTheKitOnItsOldTag(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        Path dist = sb.dist("9.9.9");
        new SetupService(sb.env()).run(options(dist, kit.url()));
        Path teamDir = sb.profile.resolve(".aisdlc").resolve("teams").resolve("x");
        assertThat(teamDir.resolve("RELEASE.txt")).hasContent("v1.0.0");
        kit.commit("plugin/agents/bar.agent.md", AGENT_NO_MODEL, "break");
        kit.release("v1.1.0", "RELEASE.txt", "v1.1.0");

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(dist, kit.url())))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.getMessage()).contains("v1.1.0").contains("fails lint-kit"));

        assertThat(teamDir.resolve("RELEASE.txt")).hasContent("v1.0.0");
        assertThat(teamDir.resolve("plugin/agents/bar.agent.md")).content().contains("model: claude-sonnet-5.5");
        assertThat(new aisdlc.core.Git(teamDir).headCommit()).isEqualTo(headOfTag(teamDir, "v1.0.0"));
    }

    @Test
    void aKitWithoutAPluginNameAtItsNewestTagAlsoGoesBackToTheOldTag(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        Path dist = sb.dist("9.9.9");
        new SetupService(sb.env()).run(options(dist, kit.url()));
        Path teamDir = sb.profile.resolve(".aisdlc").resolve("teams").resolve("x");
        // the next tag has no tag-able release text of its own: the kit's plugin.json loses its name
        kit.commit("plugin/plugin.json", "{ \"version\": \"1.1.0\" }\n", "no name");
        kit.release("v1.1.0", "RELEASE.txt", "v1.1.0");

        assertThatThrownBy(() -> new SetupService(sb.env()).run(options(dist, kit.url()))).isInstanceOf(AisdlcException.class);

        assertThat(teamDir.resolve("RELEASE.txt")).hasContent("v1.0.0");
    }

    private static String headOfTag(Path dir, String tag) {
        return new aisdlc.core.Git(dir).run("rev-list", "-n", "1", tag).out().strip();
    }

    // ---- M4 ----

    @Test
    void theCommandStartsTheVersionedJarNotTheStableCopyThatUpdateReplaces(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        new SetupService(sb.env()).run(options(sb.dist("1.0.0"), kit.url()));

        String cmd = Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.cmd"));

        assertThat(cmd).contains("set \"AISDLC_HOME=" + sb.userHomeDir.resolve("1.0.0") + "\"")
                .contains("java -jar \"%AISDLC_HOME%\\bin\\aisdlc.jar\" %* & call exit /b %%errorlevel%%")
                .doesNotContain("%~dp0aisdlc.jar");
        // that jar is the one setup unpacked into the version's own folder, which update never overwrites for a new version
        assertThat(sb.userHomeDir.resolve("1.0.0").resolve("bin").resolve("aisdlc.jar")).hasContent("tool-jar-1.0.0");
    }

    @Test
    void aJarOutsideThePlatformHomeIsNamedByItsPath() {
        Path home = Path.of("C:\\ProgramData\\aisdlc\\1.0.0");

        assertThat(CmdFiles.aisdlcCmd(home, null, Path.of("D:\\dev\\100%\\aisdlc.jar")))
                .contains("java -jar \"D:\\dev\\100%%\\aisdlc.jar\" %*");
        assertThat(CmdFiles.aisdlcCmd(home, null, home.resolve("bin").resolve("aisdlc.jar")))
                .contains("java -jar \"%AISDLC_HOME%\\bin\\aisdlc.jar\" %*");
    }

    @Test
    void updateSwitchesTheJarsBeforeItMigratesStateAndWritesInstallJsonAtOnce(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        new SetupService(sb.env()).run(options(sb.dist("1.0.0"), kit.url()));
        // a state file to migrate: the jars and command files are switched before it is touched
        Path repo = tmp.resolve("repo");
        FakeRunner.touch(repo.resolve(".aisdlc/local/order-status.json"), "{ \"schema\": 1, \"feature\": \"order-status\", \"mode\": \"full\", \"stage\": 3, \"revision\": 4,"
                + " \"createdAt\": \"2026-12-01T09:00:00Z\", \"updatedAt\": \"2026-12-02T10:00:00Z\" }\n");
        aisdlc.core.Json.write(sb.userHomeDir.resolve("repos.json"),
                java.util.Map.of("repos", List.of(java.util.Map.of("path", repo.toString()))));

        new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        String said = sb.said();
        assertThat(said.indexOf("command files rewritten for 2.0.0")).isPositive().isLessThan(said.indexOf("state migrated"));
        assertThat(aisdlc.core.Json.readTree(sb.userHomeDir.resolve("install.json")).get("version").asText()).isEqualTo("2.0.0");
    }

    @Test
    void anUpdateOfTheVersionThatRunsKeepsItsJarAndRefusesADifferentOne(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Path dist = sb.dist("3.0.0");
        // the jar of 3.0.0 is already unpacked, and it is the jar this code "runs from"
        VersionSource first = VersionSource.unpack(dist, sb.userHome(), "from");
        Path running = first.jar();

        // the same jar again: the folder is refreshed, the jar in use is left alone
        FakeRunner.touch(first.platformHome().resolve("stale.txt"), "old");
        VersionSource again = VersionSource.unpack(dist, sb.userHome(), "from", true, running);
        assertThat(again.jar()).isEqualTo(running).hasContent("tool-jar-3.0.0");
        assertThat(first.platformHome().resolve("stale.txt")).doesNotExist();
        assertThat(first.platformHome().resolve("platform.yaml")).isRegularFile();

        // a different jar of the same version cannot replace the one in use
        Files.writeString(dist.resolve("aisdlc-3.0.0.jar"), "a different build");
        assertThatThrownBy(() -> VersionSource.unpack(dist, sb.userHome(), "from", true, running))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.getMessage()).contains("running").contains("new version number"));
        assertThat(running).hasContent("tool-jar-3.0.0");
    }

    // ---- m15 ----

    @Test
    void anUpdateFromAFolderWithoutTheUiJarIsRefusedAndNothingChanges(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        new SetupService(sb.env()).run(options(sb.dist("1.0.0"), kit.url()));
        Path dist = sb.dist("2.0.0");
        Files.delete(dist.resolve("aisdlc-ui-2.0.0.jar"));

        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options(null, dist)))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.getMessage()).contains("aisdlc-ui-2.0.0.jar"));

        assertThat(sb.userHome().uiJar()).hasContent("ui-jar-1.0.0");
        assertThat(sb.userHome().stableJar()).hasContent("tool-jar-1.0.0");
        assertThat(sb.userHomeDir.resolve("2.0.0")).doesNotExist();
    }

    @Test
    void setupFromAFolderWithoutTheUiJarStillWarnsAndGoesOn(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = sb.kit("v1.0.0");
        Path dist = sb.dist("1.0.0");
        Files.delete(dist.resolve("aisdlc-ui-1.0.0.jar"));

        new SetupService(sb.env()).run(options(dist, kit.url()));

        assertThat(sb.said()).contains("has no aisdlc-ui-<version>.jar");
    }
}
