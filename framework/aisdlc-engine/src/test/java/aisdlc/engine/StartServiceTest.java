package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StartServiceTest {

    @TempDir
    Path tmp;

    TestEnv env;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp);
    }

    @Test
    void startCreatesFolderPlanBranchStateExcludesAndGuards() throws IOException {
        StartService.Result r = new StartService(env.engine).start(TestEnv.FEATURE, "full");
        assertThat(r.branch()).isEqualTo("aisdlc/order-status/plan");
        assertThat(r.featureDir()).isEqualTo("docs/aisdlc/order-status/");
        assertThat(r.guardForm()).isEqualTo("java");
        assertThat(env.git.currentBranch()).isEqualTo("aisdlc/order-status/plan");
        assertThat(env.featureDir()).isDirectory();

        FeatureState s = env.state();
        assertThat(s.mode).isEqualTo("full");
        assertThat(s.stage).isZero();
        assertThat(s.branches).containsEntry("plan", "aisdlc/order-status/plan");
        assertThat(s.history).anyMatch(h -> h.event.equals("start"));
        assertThat(s.revision).isEqualTo(1);

        String exclude = TextFiles.read(env.root.resolve(".git/info/exclude"));
        assertThat(exclude).contains(".aisdlc/local/").contains(".github/copilot/settings.local.json");
        assertThat(env.root.resolve(".gitignore")).doesNotExist();
        assertThat(env.git.statusPorcelain()).as("the tree stays clean").isEmpty();

        JsonNode hook = Json.readTree(env.root.resolve(".github/copilot/settings.local.json")).path("hooks").path("preToolUse").get(0);
        assertThat(hook.path("aisdlc").asBoolean()).isTrue();
        assertThat(hook.path("exec").asText()).isEqualTo("java");
        assertThat(hook.path("args").toString()).contains("guard").contains(env.jar.toString().replace("\\", "\\\\"));
        JsonNode guard = env.guardJson();
        assertThat(guard.path("run").isNull()).isTrue();
        assertThat(guard.path("configurable").path("webTools").toString()).contains("web_fetch");
    }

    @Test
    void theBranchPrefixComesFromConfiguration() {
        env.config("branches:\n  prefix: team\n");
        assertThat(new StartService(env.engine).start(TestEnv.FEATURE, "understand").branch()).isEqualTo("team/order-status/plan");
        assertThat(env.state().mode).isEqualTo("understand");
    }

    @Test
    void theGuardFormComesFromPlatformYamlNotFromTheRepo() throws IOException {
        // guards.form is platform-only: a value in the repo's config is ignored
        env.config("guards:\n  form: powershell\n");
        assertThat(new StartService(env.engine).start(TestEnv.FEATURE, null).guardForm()).isEqualTo("java");
    }

    @Test
    void aSecondStartOfTheSameFeatureIsRefused() {
        env.start();
        assertExit(3, env::start).hasMessageContaining("already started");
    }

    @Test
    void anExistingBranchWithoutStateIsRefused() {
        env.git.createAndCheckout("aisdlc/order-status/plan", null);
        env.git.checkout("main");
        assertExit(3, env::start).hasMessageContaining("branch");
    }

    @Test
    void badNamesAndModesAreUsageErrors() {
        assertExit(2, () -> new StartService(env.engine).start("Bad Name", "full"));
        assertExit(2, () -> new StartService(env.engine).start("guard", "full"));
        assertExit(2, () -> new StartService(env.engine).start(TestEnv.FEATURE, "quick"));
        assertThat(env.engine.store().list()).isEmpty();
    }

    @Test
    void notAGitRepoIsAUsageError() throws IOException {
        Path plain = tmp.resolve("plain");
        Files.createDirectories(plain);
        Engine e = new Engine(plain, env.engine.locations(), env.clock, env.jar);
        assertExit(2, () -> new StartService(e).start(TestEnv.FEATURE, "full")).hasMessageContaining("git");
    }

    @Test
    void anUnusableGuardFormStopsBeforeAnythingIsCreated() {
        Engine noJar = new Engine(env.root, env.engine.locations(), env.clock, null);
        assertExit(2, () -> new StartService(noJar).start(TestEnv.FEATURE, "full"));
        assertThat(env.engine.store().exists(TestEnv.FEATURE)).isFalse();
        assertThat(env.git.branchExists("aisdlc/order-status/plan")).isFalse();
    }

    @Test
    void aSecondFeatureKeepsAnOpenRunInGuardJson() throws IOException {
        env.readyForGrill();
        env.steps.step(TestEnv.FEATURE, "cli", false);
        env.git.checkout("main");
        new StartService(env.engine).start("other-feature", "full");
        assertThat(env.guardJson().path("run").path("id").asText()).startsWith("R-");
    }
}
