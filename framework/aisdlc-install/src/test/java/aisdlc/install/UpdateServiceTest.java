package aisdlc.install;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.StateStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP24: update, with a fake Copilot process list, a fake CLI runner and a fake user environment. */
class UpdateServiceTest {

    /** A machine that has been through setup of version 1.0.0 with a kit at v1.0.0. */
    private static Sandbox.Kit installed(Sandbox sb) {
        Sandbox.Kit kit = sb.kit("v1.0.0");
        int exit = new SetupService(sb.env()).run(new SetupService.Options("x", kit.url(), sb.dist("1.0.0"), false));
        assertThat(exit).as(sb.said()).isEqualTo(0);
        sb.runner.copilotCalls.clear();
        sb.userEnv.writes();
        return kit;
    }

    private static void register(Sandbox sb, Path repo) {
        Json.write(sb.userHomeDir.resolve("repos.json"),
                java.util.Map.of("repos", List.of(java.util.Map.of("path", repo.toString(), "addedAt", "2026-12-01T00:00:00Z"))));
    }

    @Test
    void updateIsRefusedWhileACopilotProcessRuns(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        sb.processes = () -> List.of(new ProcessLister.Proc(4242, "copilot.exe"), new ProcessLister.Proc(777, "copilot.exe"));

        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0"))))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(3);
                    assertThat(e.getMessage()).contains("4242").contains("777").contains("close every Copilot session");
                });

        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.jar"))).isEqualTo("tool-jar-1.0.0");
        assertThat(sb.runner.pluginCalls()).isEmpty();
        assertThat(sb.userHomeDir.resolve("2.0.0")).doesNotExist();
    }

    @Test
    void updateIsRefusedWhileARepoHasAnOpenRun(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        Path repo = tmp.resolve("repo");
        StateStore store = new StateStore(repo, sb.clock);
        FeatureState s = FeatureState.create("order-status", FeatureState.MODE_FULL, sb.clock);
        s.run = new FeatureState.Run();
        s.run.id = "R-1";
        s.run.startedAt = "2026-12-13T09:00:00Z";
        s.run.leaseUntil = "2026-12-13T13:00:00Z";
        store.create(s);
        register(sb, repo);

        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0"))))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(3);
                    assertThat(e.getMessage()).contains("order-status").contains(repo.toString())
                            .contains("aisdlc step --abandon --feature order-status");
                });
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.jar"))).isEqualTo("tool-jar-1.0.0");
    }

    @Test
    void anExpiredRunDoesNotBlockTheUpdate(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        Path repo = tmp.resolve("repo");
        StateStore store = new StateStore(repo, sb.clock);
        FeatureState s = FeatureState.create("order-status", FeatureState.MODE_FULL, sb.clock);
        s.run = new FeatureState.Run();
        s.run.id = "R-1";
        s.run.startedAt = "2026-12-12T09:00:00Z";
        s.run.leaseUntil = "2026-12-12T13:00:00Z";
        store.create(s);
        register(sb, repo);

        int exit = new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        assertThat(exit).as(sb.said()).isEqualTo(0);
    }

    @Test
    void updateMigratesASchema1StateFileOfARegisteredRepo(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        Path repo = tmp.resolve("repo");
        Path file = repo.resolve(".aisdlc").resolve("local").resolve("order-status.json");
        FakeRunner.touch(file, "{ \"schema\": 1, \"feature\": \"order-status\", \"mode\": \"full\", \"stage\": 3, \"revision\": 4,"
                + " \"createdAt\": \"2026-12-01T09:00:00Z\", \"updatedAt\": \"2026-12-02T10:00:00Z\" }\n");
        register(sb, repo);
        // a second repo that is gone, and a state file already on schema 2
        Json.write(sb.userHomeDir.resolve("repos.json"), java.util.Map.of("repos", List.of(
                java.util.Map.of("path", repo.toString()), java.util.Map.of("path", tmp.resolve("gone").toString()))));

        int exit = new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        JsonNode migrated = Json.readTree(file);
        assertThat(migrated.get("schema").asInt()).isEqualTo(aisdlc.core.FeatureState.SCHEMA); // 3 since slice 2 (O-114)
        assertThat(migrated.get("stage").asInt()).isEqualTo(3);
        assertThat(migrated.has("phases")).isTrue();
        assertThat(file.resolveSibling("order-status.json.schema1.bak")).isRegularFile();
        assertThat(sb.said()).contains("state migrated").contains("order-status").contains("gone");
    }

    @Test
    void updateSwitchesTheCommandAndInstallsThePluginsAgain(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);

        int exit = new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        Path bin = sb.userHomeDir.resolve("bin");
        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(Files.readString(bin.resolve("aisdlc.jar"))).isEqualTo("tool-jar-2.0.0");
        assertThat(Files.readString(bin.resolve("aisdlc-ui.jar"))).isEqualTo("ui-jar-2.0.0");
        assertThat(Files.readString(bin.resolve("aisdlc.cmd"))).contains("AISDLC_HOME=" + sb.userHomeDir.resolve("2.0.0") + "\"")
                .contains("AISDLC_TEAM_DIR=" + sb.profile.resolve(".aisdlc").resolve("teams").resolve("x"));
        assertThat(sb.userHomeDir.resolve("1.0.0")).isDirectory();
        // the plugins: uninstalled, rendered again, installed (install copies the folder)
        assertThat(sb.runner.pluginCalls()).containsExactly(
                "uninstall aisdlc", "install " + sb.userHomeDir.resolve("plugins").resolve("aisdlc"),
                "uninstall team-x", "install " + sb.userHomeDir.resolve("plugins").resolve("team-x"));
        assertThat(sb.runner.copilotCalls).allSatisfy(c -> assertThat(c.get(1)).isEqualTo("--no-auto-update"));
        JsonNode j = Json.readTree(sb.userHomeDir.resolve("install.json"));
        assertThat(j.get("version").asText()).isEqualTo("2.0.0");
        assertThat(j.get("platformHome").asText()).isEqualTo(sb.userHomeDir.resolve("2.0.0").toString());
        // the user environment is not touched by an update
        assertThat(sb.userEnv.writes()).containsExactly("Path", "COPILOT_AUTO_UPDATE");
    }

    @Test
    void updateMovesTheKitToItsLatestReleaseTag(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = installed(sb);
        kit.release("v1.1.0", "RELEASE.txt", "v1.1.0");

        int exit = new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        Path teamDir = sb.profile.resolve(".aisdlc").resolve("teams").resolve("x");
        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(teamDir.resolve("RELEASE.txt")).hasContent("v1.1.0");
        JsonNode j = Json.readTree(sb.userHomeDir.resolve("install.json"));
        assertThat(j.at("/team/tag").asText()).isEqualTo("v1.1.0");
        assertThat(j.at("/team/commit").asText()).isEqualTo(kit.work.headCommit());
        assertThat(sb.said()).contains("team kit moved from v1.0.0 to v1.1.0");
    }

    @Test
    void aKitThatFailsLintStaysOnItsOldTagWithAWarning(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        Sandbox.Kit kit = installed(sb);
        kit.commit("plugin/agents/bar.agent.md", "---\nname: bar\ndescription: Works only from an aisdlc brief.\n"
                + "include-custom-instructions: true\n---\nNo model.\n", "break");
        kit.work.run("tag", "-a", "v1.3.0", "-m", "v1.3.0");

        int exit = new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0")));

        Path teamDir = sb.profile.resolve(".aisdlc").resolve("teams").resolve("x");
        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.said()).contains("WARN").contains("v1.3.0 fails lint-kit").contains("stays on v1.0.0");
        assertThat(teamDir.resolve("RELEASE.txt")).hasContent("v1.0.0");
        assertThat(Json.readTree(sb.userHomeDir.resolve("install.json")).at("/team/tag").asText()).isEqualTo("v1.0.0");
        // the working kit plugin is installed again
        assertThat(sb.runner.installed).contains("team-x");
    }

    @Test
    void aVersionComesFromTheFeedThroughMavenDependencyCopy(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        Path dist = sb.dist("2.0.0");
        FakeRunner.touch(sb.binDirOnPath.resolve("mvn.exe"), "");
        sb.runner.mvn = r -> {
            String artifact = null;
            Path out = null;
            for (String a : r.command()) {
                if (a.startsWith("-Dartifact=")) {
                    artifact = a.substring("-Dartifact=".length());
                }
                if (a.startsWith("-DoutputDirectory=")) {
                    out = Path.of(a.substring("-DoutputDirectory=".length()));
                }
            }
            String[] g = artifact.split(":");
            String file = g[1] + "-" + g[2] + "." + (g[3].equals("zip") ? "zip" : "jar");
            try {
                Files.createDirectories(out);
                Files.copy(dist.resolve(file), out.resolve(file));
            } catch (IOException e) {
                return aisdlc.core.ProcessRunner.Result.of(1, "Could not find " + file);
            }
            return aisdlc.core.ProcessRunner.Result.success("");
        };

        int exit = new UpdateService(sb.env()).run(new UpdateService.Options("2.0.0", null));

        assertThat(exit).as(sb.said()).isEqualTo(0);
        assertThat(sb.runner.mvnCalls).hasSize(3);
        assertThat(sb.runner.mvnCalls.stream().map(c -> c.stream().filter(a -> a.startsWith("-Dartifact=")).findFirst().get()).toList())
                .containsExactly("-Dartifact=aisdlc:aisdlc-platform:2.0.0:zip", "-Dartifact=aisdlc:aisdlc:2.0.0:jar",
                        "-Dartifact=aisdlc:aisdlc-ui:2.0.0:jar");
        assertThat(sb.runner.mvnCalls.get(0)).contains("-B", "-q", "dependency:copy");
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.jar"))).isEqualTo("tool-jar-2.0.0");
        assertThat(Json.readTree(sb.userHomeDir.resolve("install.json")).get("source").asText()).isEqualTo("maven");
        assertThat(sb.userHomeDir.resolve("downloads").resolve("2.0.0")).doesNotExist();
    }

    @Test
    void aFeedFailureStopsTheUpdateBeforeAnythingChanges(@TempDir Path tmp) throws IOException {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        FakeRunner.touch(sb.binDirOnPath.resolve("mvn.exe"), "");
        sb.runner.mvn = r -> aisdlc.core.ProcessRunner.Result.of(1, "[ERROR] Could not resolve aisdlc-platform:2.0.0");

        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options("2.0.0", null)))
                .isInstanceOf(AisdlcException.class).hasMessageContaining("Maven could not fetch");
        assertThat(Files.readString(sb.userHomeDir.resolve("bin").resolve("aisdlc.jar"))).isEqualTo("tool-jar-1.0.0");
    }

    @Test
    void updateNeedsAnInstallationAndAVersionSource(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0"))))
                .isInstanceOfSatisfying(AisdlcException.class, e -> {
                    assertThat(e.exitCode()).isEqualTo(2);
                    assertThat(e.getMessage()).contains("aisdlc setup");
                });
        installed(sb);
        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options(null, null)))
                .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.getMessage()).contains("--version").contains("--from"));
    }

    @Test
    void anOpenRunWithAFutureLeaseOnAStepIsAlsoOpen(@TempDir Path tmp) {
        Sandbox sb = new Sandbox(tmp);
        installed(sb);
        Path repo = tmp.resolve("repo");
        StateStore store = new StateStore(repo, Clock.fixed(Sandbox.NOW));
        FeatureState s = FeatureState.create("f2", FeatureState.MODE_FULL, sb.clock);
        s.openStep = new FeatureState.OpenStep();
        s.openStep.id = "S-1";
        s.openStep.kind = "agent";
        s.openStep.issuedAt = "2026-12-13T09:55:00Z";
        s.openStep.leaseUntil = sb.clock.now().plus(Duration.ofHours(1)).toString();
        store.create(s);
        register(sb, repo);

        assertThatThrownBy(() -> new UpdateService(sb.env()).run(new UpdateService.Options(null, sb.dist("2.0.0"))))
                .hasMessageContaining("f2");
    }
}
