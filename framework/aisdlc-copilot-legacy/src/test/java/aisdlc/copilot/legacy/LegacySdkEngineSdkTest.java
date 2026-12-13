package aisdlc.copilot.legacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import aisdlc.copilot.ChildEnvironment;
import aisdlc.copilot.EngineConnection;
import aisdlc.copilot.EngineException;
import aisdlc.copilot.EngineStatus;
import com.github.copilot.rpc.CopilotClientOptions;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The real SDK against the installed Copilot CLI, with no prompt (slice 1c, section 16, WP30; section 1: tagged
 * {@code sdk}, run only with {@code -Psdk}, by hand, on the laptop). It starts the CLI, reads its status, sign-in and
 * models, and stops it. No session is opened, so nothing reaches a model and no premium request is used.
 *
 * <ul>
 *   <li>The CLI is {@code -Daisdlc.sdk.cliPath=<path>}, else the {@code AISDLC_SDK_CLI_PATH} variable, else the first
 *       {@code copilot.exe}, then {@code copilot.cmd}, on {@code PATH}. The test fails, naming these, when none is
 *       found.</li>
 *   <li>The CLI child runs in a new temp folder outside the project, and the test checks that it is outside before it
 *       starts anything. The test writes nothing anywhere else.</li>
 *   <li>The child's environment is {@link ChildEnvironment#current()}: {@code COPILOT_AUTO_UPDATE=false} and
 *       {@code COPILOT_TELEMETRY_DISABLED=true} on top of this process's; the SDK adds {@code --no-auto-update} to the
 *       command line itself (section 5.3). Nothing user-wide changes.</li>
 * </ul>
 */
@Tag("sdk")
class LegacySdkEngineSdkTest {

    @Test
    @Timeout(180)
    void startsTheInstalledCliAndReadsStatusSignInAndModelsWithoutAPrompt() throws IOException {
        Path project = projectRoot();
        Path work = Files.createTempDirectory("aisdlc-legacy-sdk-").toRealPath();
        try {
            assertThat(work.startsWith(project)).as("the CLI's folder " + work + " must be outside the project "
                    + project).isFalse();
            Path cli = cliPath();
            Map<String, String> env = ChildEnvironment.current();
            assertThat(env).containsEntry(ChildEnvironment.AUTO_UPDATE, "false")
                    .containsEntry(ChildEnvironment.TELEMETRY_DISABLED, "true");
            EngineConnection connection = EngineConnection.cli(cli, env);

            CopilotClientOptions options = LegacySdkEngine.toClientOptions(connection, work);
            assertThat(options.getCwd()).isEqualTo(work.toString());
            assertThat(options.getEnvironment()).containsEntry(ChildEnvironment.AUTO_UPDATE, "false")
                    .containsEntry(ChildEnvironment.TELEMETRY_DISABLED, "true");

            LegacySdkEngine engine = new LegacySdkEngine(connection, work);
            try {
                EngineStatus s = engine.start();
                System.out.println("[sdk] CLI " + cli);
                System.out.println("[sdk] engine version " + s.engineVersion() + ", protocol " + s.protocol()
                        + ", signed in " + s.authenticated() + " (" + s.authType() + ")");
                assertThat(s.sdk()).isEqualTo("legacy");
                assertThat(s.engineVersion()).isNotBlank();
                assertThat(s.protocol()).as("1.0.34 accepts protocols 2 to 3 (D-057)").isBetween(2, 3);
                assertThat(s.authenticated()).isTrue();
                assertThat(engine.status()).isEqualTo(s);
                assertThat(engine.start()).as("a second start starts nothing").isEqualTo(s);

                List<String> models = engine.models();
                System.out.println("[sdk] " + models.size() + " models: " + String.join(", ", models));
                assertThat(models).isNotEmpty();
            } catch (EngineException e) {
                fail("the engine did not start (" + e.kind() + "): " + e.getMessage(), e);
            } finally {
                engine.close();
            }
            assertThatThrownBy(engine::status).isInstanceOfSatisfying(EngineException.class,
                    e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.STOPPED));
        } finally {
            deleteQuietly(work);
        }
    }

    /**
     * B-18, on the real CLI with no prompt: a session whose agent comes from a plugin folder opens with that agent, and an
     * agent the folder does not have is {@code AGENT_NOT_FOUND}, with no fallback to the default agent. Before the fix,
     * the CLI refused the first session ("Custom agent ... not found"), because it looks up an agent named in the
     * options before it loads the session's plugin folders.
     */
    @Test
    @Timeout(240)
    void aSessionSelectsAnAgentFromItsPluginFolderWithoutAPrompt() throws IOException {
        Path project = projectRoot();
        Path work = Files.createTempDirectory("aisdlc-legacy-sdk-agent-").toRealPath();
        try {
            assertThat(work.startsWith(project)).as("the CLI's folder must be outside the project").isFalse();
            Path plugin = work.resolve("plugin");
            Files.createDirectories(plugin.resolve("agents"));
            Files.writeString(plugin.resolve("plugin.json"), "{ \"name\": \"aisdlcprobe\", \"version\": \"0.0.1\" }\n");
            Files.writeString(plugin.resolve("agents/probe.agent.md"), "---\nname: probe\ndescription: Live test agent of the"
                    + " aisdlc SDK test. Never pick it.\ntools: [\"view\"]\n---\nYou are a test agent. Do nothing.\n");
            Path repo = Files.createDirectories(work.resolve("repo"));
            LegacySdkEngine engine = new LegacySdkEngine(EngineConnection.cli(cliPath(), ChildEnvironment.current()), work);
            try {
                engine.start();
                aisdlc.copilot.AgentSession s = engine.open(spec(repo, "aisdlcprobe:probe", plugin), (id, event) -> { });
                System.out.println("[sdk] a session with the plugin folder's agent aisdlcprobe:probe opened");
                s.close();
                assertThatThrownBy(() -> engine.open(spec(repo, "aisdlcprobe:missing", plugin), (id, event) -> { }))
                        .isInstanceOfSatisfying(EngineException.class,
                                e -> assertThat(e.kind()).isEqualTo(EngineException.Kind.AGENT_NOT_FOUND));
            } finally {
                engine.close();
            }
        } finally {
            deleteQuietly(work);
        }
    }

    private static aisdlc.copilot.SessionSpec spec(Path repo, String agent, Path plugin) {
        return new aisdlc.copilot.SessionSpec(repo, agent, null, List.of(plugin), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), aisdlc.copilot.SessionSpec.CLIENT_NAME,
                call -> aisdlc.copilot.ToolDecision.deny("live test: no tool"),
                ask -> java.util.concurrent.CompletableFuture.completedFuture(aisdlc.copilot.PermissionReply.reject("live test")));
    }

    /** The folder holding {@code .git} above the module, else the module's grandparent (the repository root). */
    private static Path projectRoot() throws IOException {
        Path module = LegacySdkEngineTest.moduleDir().toRealPath();
        for (Path p = module; p != null; p = p.getParent()) {
            if (Files.exists(p.resolve(".git"))) {
                return p;
            }
        }
        Path parent = module.getParent();
        return parent != null && parent.getParent() != null ? parent.getParent() : module;
    }

    private static Path cliPath() {
        for (String given : new String[] {System.getProperty("aisdlc.sdk.cliPath"), System.getenv("AISDLC_SDK_CLI_PATH")}) {
            if (given != null && !given.isBlank()) {
                Path p = Path.of(given.strip()).toAbsolutePath();
                if (!Files.isRegularFile(p)) {
                    fail("the Copilot CLI given is not a file: " + p);
                }
                return p;
            }
        }
        String path = System.getenv("PATH");
        if (path != null) {
            for (String name : new String[] {"copilot.exe", "copilot.cmd"}) {
                for (String dir : path.split(File.pathSeparator)) {
                    if (dir.isBlank()) {
                        continue;
                    }
                    try {
                        Path p = Path.of(dir.strip().replace("\"", "")).resolve(name);
                        if (Files.isRegularFile(p)) {
                            return p.toAbsolutePath();
                        }
                    } catch (RuntimeException e) {
                        // a PATH entry that is not a path
                    }
                }
            }
        }
        return fail("no Copilot CLI found: give -Daisdlc.sdk.cliPath=<path to copilot.exe or copilot.cmd>, or set "
                + "AISDLC_SDK_CLI_PATH, or put copilot on PATH");
    }

    private static void deleteQuietly(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    // left for the system's temp cleanup
                }
            });
        } catch (IOException e) {
            // left for the system's temp cleanup
        }
    }
}
