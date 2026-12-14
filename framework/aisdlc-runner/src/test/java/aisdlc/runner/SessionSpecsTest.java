package aisdlc.runner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.copilot.PermissionGate;
import aisdlc.copilot.PermissionReply;
import aisdlc.copilot.SessionSpec;
import aisdlc.copilot.ToolDecision;
import aisdlc.copilot.ToolGate;
import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.InstallInfo;
import aisdlc.core.UserHome;
import aisdlc.engine.Answer;
import aisdlc.engine.TestEnv;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every session option of 5.4 from an {@code agent} answer: the qualified agent, the tier model, the plugin folders of a
 * fixture {@code install.json}, the repo's folders only when they exist, the excluded web tools, the disabled MCP
 * servers, the client name, and the two gates. Also {@link RunnerSettings} from configuration.
 */
class SessionSpecsTest {

    @TempDir
    Path tmp;

    TestEnv env;
    UserHome home;
    Path platformPlugin;
    Path teamPlugin;
    final ToolGate tools = call -> ToolDecision.noDecision();
    final PermissionGate perms = ask -> CompletableFuture.completedFuture(PermissionReply.reject("no"));

    @BeforeEach
    void setUp() throws Exception {
        env = new TestEnv(tmp);
        home = UserHome.of(tmp.resolve("user-home"));
        platformPlugin = Files.createDirectories(tmp.resolve("user-home/plugins/aisdlc"));
        teamPlugin = Files.createDirectories(tmp.resolve("user-home/plugins/team"));
        InstallInfo info = new InstallInfo();
        info.version = "1.0.0";
        info.jar = tmp.resolve("user-home/bin/aisdlc.jar").toString();
        for (String[] p : new String[][] {{"aisdlc", platformPlugin.toString()}, {"team", teamPlugin.toString()},
            {"gone", tmp.resolve("user-home/plugins/gone").toString()}}) {
            InstallInfo.Plugin plugin = new InstallInfo.Plugin();
            plugin.name = p[0];
            plugin.folder = p[1];
            plugin.mode = InstallInfo.MODE_INSTALLED;
            info.putPlugin(plugin);
        }
        info.write(home.installJson());
    }

    static Answer agent(String name, String model) {
        Answer a = new Answer();
        a.kind = Answer.AGENT;
        a.id = "S-1";
        a.stage = 4;
        a.agent = new Answer.Agent();
        a.agent.name = name;
        a.agent.model = model;
        a.agent.brief = ".aisdlc/local/briefs/B-1.md";
        return a;
    }

    @Test
    void theOptionsOfAnAgentStepsSession() throws Exception {
        Files.createDirectories(env.root.resolve(".github/skills"));
        Files.createDirectories(env.root.resolve(".github/hooks"));
        RunnerSettings settings = RunnerSettings.of(0, List.of("github-mcp-server", "githubiq"), 2000, 500,
                SessionSpecs.pluginFolders(home));
        SessionSpec spec = new SessionSpecs(env.engine, settings).forAgent(agent("aisdlc:griller", "claude-sonnet-5.5"),
                tools, perms);

        assertThat(spec.workingDirectory()).isEqualTo(env.root);
        assertThat(spec.agent()).isEqualTo("aisdlc:griller");
        assertThat(spec.model()).isEqualTo("claude-sonnet-5.5");
        assertThat(spec.pluginDirs()).containsExactly(platformPlugin.toAbsolutePath().normalize(),
                teamPlugin.toAbsolutePath().normalize());
        assertThat(spec.skillDirs()).containsExactly(env.root.resolve(".github/skills"));
        assertThat(spec.hookDirs()).containsExactly(env.root.resolve(".github/hooks"));
        assertThat(spec.agentDirs()).isEmpty();
        assertThat(spec.instructionDirs()).isEmpty();
        assertThat(spec.excludedTools()).containsAll(env.engine.config().getStringList("guards.webTools"))
                .contains("web_fetch", "web_search");
        assertThat(spec.disabledMcpServers()).containsExactly("github-mcp-server", "githubiq");
        assertThat(spec.clientName()).isEqualTo("aisdlc-ui");
        assertThat(spec.toolGate()).isSameAs(tools);
        assertThat(spec.permissionGate()).isSameAs(perms);
    }

    @Test
    void theRepoFoldersComeOnlyWhenTheyExist() throws Exception {
        SessionSpecs specs = new SessionSpecs(env.engine, RunnerSettings.defaults());
        SessionSpec none = specs.forAgent(agent("aisdlc:planner", null), tools, perms);
        assertThat(none.skillDirs()).isEmpty();
        assertThat(none.agentDirs()).isEmpty();
        assertThat(none.instructionDirs()).isEmpty();
        assertThat(none.hookDirs()).isEmpty();
        assertThat(none.pluginDirs()).isEmpty();
        assertThat(none.model()).isNull();

        for (String d : List.of("skills", "agents", "instructions", "hooks")) {
            Files.createDirectories(env.root.resolve(".github").resolve(d));
        }
        SessionSpec all = specs.forAgent(agent("aisdlc:planner", "m"), tools, perms);
        assertThat(all.skillDirs()).containsExactly(env.root.resolve(".github/skills"));
        assertThat(all.agentDirs()).containsExactly(env.root.resolve(".github/agents"));
        assertThat(all.instructionDirs()).containsExactly(env.root.resolve(".github/instructions"));
        assertThat(all.hookDirs()).containsExactly(env.root.resolve(".github/hooks"));
    }

    @Test
    void theAgentIsAlwaysQualified() {
        assertThat(SessionSpecs.qualified("aisdlc:griller")).isEqualTo("aisdlc:griller");
        assertThat(SessionSpecs.qualified("team:checker")).isEqualTo("team:checker");
        assertThat(SessionSpecs.qualified("griller")).isEqualTo("aisdlc:griller");
        SessionSpec spec = new SessionSpecs(env.engine, RunnerSettings.defaults()).forAgent(agent("builder", "m"), tools,
                perms);
        assertThat(spec.agent()).isEqualTo("aisdlc:builder");
        assertThatThrownBy(() -> new SessionSpecs(env.engine, RunnerSettings.defaults()).forAgent(new Answer(), tools,
                perms)).isInstanceOf(AisdlcException.class);
    }

    @Test
    void thePluginFoldersOfInstallJsonThatExistInItsOrder() {
        assertThat(SessionSpecs.pluginFolders(home)).containsExactly(platformPlugin.toAbsolutePath().normalize(),
                teamPlugin.toAbsolutePath().normalize());
        assertThat(SessionSpecs.pluginFolders(UserHome.of(tmp.resolve("nobody")))).isEmpty();
        assertThat(SessionSpecs.pluginFolders((UserHome) null)).isEmpty();
    }

    /** Review fix M8 (the O-59 fallback): {@code ui.runtime.pluginFolders: none} passes no plugin folder at all. */
    @Test
    void pluginFoldersNoneRelyOnTheInstalledPlugin() {
        assertThat(SessionSpecs.pluginFolders(home, SessionSpecs.PLUGIN_FOLDERS_NONE)).isEmpty();
        assertThat(SessionSpecs.pluginFolders(home, " None ")).isEmpty();
        assertThat(SessionSpecs.pluginFolders(home, SessionSpecs.PLUGIN_FOLDERS_INSTALL)).hasSize(2);
        assertThat(SessionSpecs.pluginFolders(home, null)).as("the default is install").hasSize(2);
        assertThat(SessionSpecs.pluginFolders(InstallInfo.read(home), "none")).isEmpty();

        Config none = Config.of(java.util.Map.of("ui", java.util.Map.of("runtime",
                java.util.Map.of("pluginFolders", "none"))), java.util.Map.of(), java.util.Map.of());
        RunnerSettings s = RunnerSettings.of(none, home);
        assertThat(s.pluginDirs()).isEmpty();
        SessionSpec spec = new SessionSpecs(env.engine, s).forAgent(agent("griller", "m"), tools, perms);
        assertThat(spec.pluginDirs()).isEmpty();
        assertThat(spec.agent()).isEqualTo("aisdlc:griller");
    }

    @Test
    void runnerSettingsFromTheUiKeysAndInstallJson() {
        Config c = Config.of(java.util.Map.of("ui", java.util.Map.of("agentStep", java.util.Map.of("timeoutMinutes", 30),
                "disabledMcpServers", List.of("x"), "activity", java.util.Map.of("items", 50, "outputLines", 7))),
                java.util.Map.of(), java.util.Map.of());
        RunnerSettings s = RunnerSettings.of(c, home);
        assertThat(s.agentStepTimeout()).isEqualTo(Duration.ofMinutes(30));
        assertThat(s.disabledMcpServers()).containsExactly("x");
        assertThat(s.activityItems()).isEqualTo(50);
        assertThat(s.activityOutputLines()).isEqualTo(7);
        assertThat(s.pluginDirs()).hasSize(2);

        RunnerSettings d = RunnerSettings.defaults();
        assertThat(d.agentStepTimeout()).isNull();
        assertThat(d.agentStepTimeout(env.engine.config())).isEqualTo(Duration.ofMinutes(240)); // steps.leaseMinutes
        assertThat(d.disabledMcpServers()).containsExactly("github-mcp-server", "githubiq");
        assertThat(d.activityItems()).isEqualTo(2000);
        assertThat(d.activityOutputLines()).isEqualTo(500);
        assertThat(RunnerSettings.of(0, null, 1, 1, null).agentStepTimeout()).isNull();
        assertThat(RunnerSettings.of(Config.of(java.util.Map.of(), java.util.Map.of(), java.util.Map.of()), null)
                .disabledMcpServers()).containsExactly("github-mcp-server", "githubiq");
    }
}
