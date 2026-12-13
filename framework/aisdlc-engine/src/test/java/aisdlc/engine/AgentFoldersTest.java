package aisdlc.engine;

import static aisdlc.engine.Support.assertExit;
import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * {@code aisdlc mkdir} (WP41): folders for an agent during a build. Inside a task attempt only inside the task's
 * {@code Files} (glob prefixes, folder entries, parents of literal files); in a fix attempt anywhere but the protected
 * folders; with no build or fix step open, never. Each refusal, with its exit code.
 */
class AgentFoldersTest {

    @TempDir
    Path tmp;

    /** The eval's P1-T2 Files, plus a literal file in a new folder and a folder entry. */
    static final String PLAN = """
            # Plan: order-status

            ## Approach

            - Option A: one client class.
            - Chosen: A, because it is small.

            ## Phases

            ### P1: The OMS client

            - [ ] P1-T1: OMS client with timeout and the order lookup
              - Files: src/main/java/com/example/orders/oms/**, src/main/resources/application*.yml, src/test/java/**/oms/**, docs/notes/README.md, config/, pom.xml
              - Requirements: FR-01
              - Relies on: none
              - Tests: OmsClientTest

            ## Deviations

            None.

            ## Risks

            - None known.

            ## Deferred and waived

            None.

            ## Revision log

            None.
            """;

    static final String OMS = "src/main/java/com/example/orders/oms";

    TestEnv env;

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    /** A feature at stage 8 with the build step of P1-T1 open. */
    Answer taskAttempt(boolean realClock) throws IOException {
        env = new TestEnv(tmp, realClock);
        env.start();
        TextFiles.write(env.featureDir().resolve("plan.md"), PLAN);
        TextFiles.write(env.featureDir().resolve("clarifications.md"), BuildFakes.CLARIFICATIONS);
        env.git.run("add", "-A", "--", "docs");
        env.git.commit("order-status: documents");
        env.engine.store().update(TestEnv.FEATURE, s -> {
            s.stage = 8;
            s.phase = 1;
        });
        StepEngine steps = new StepEngine(env.engine, StepRegistry.standard(env.engine).withCheckRunner(new BuildFakes.Checks()));
        Answer a = steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(a.agent.work).isEqualTo("P1-T1");
        return a;
    }

    AgentFolders.Result make(String... folders) {
        return new AgentFolders(env.engine).make(null, List.of(folders));
    }

    boolean isDir(String rel) {
        return Files.isDirectory(env.root.resolve(rel));
    }

    // ---- inside the task's Files ----

    @Test
    void aTaskAttemptMakesFoldersAtOrBelowAGlobsPrefixUnderAFolderEntryAndAboveALiteralFile() throws IOException {
        taskAttempt(false);
        AgentFolders.Result r = make(OMS, "src\\main\\java\\com\\example\\orders\\oms\\client", "src/main/resources",
                "src/test/java", "src/test/java/com/example/orders/oms", "docs/notes", "docs", "config/sub",
                "./" + OMS + "/./timeouts/");
        assertThat(r.feature()).isEqualTo(TestEnv.FEATURE);
        assertThat(r.work()).isEqualTo("P1-T1");
        assertThat(r.kind()).isEqualTo("task");
        assertThat(r.folders()).extracting(AgentFolders.Made::folder).containsExactly(OMS, OMS + "/client", "src/main/resources",
                "src/test/java", "src/test/java/com/example/orders/oms", "docs/notes", "docs", "config/sub", OMS + "/timeouts");
        assertThat(r.folders()).extracting(AgentFolders.Made::created)
                .containsExactly(true, true, true, true, true, true, false, true, true);
        for (AgentFolders.Made m : r.folders()) {
            assertThat(isDir(m.folder())).as(m.folder()).isTrue();
        }
        // a second call finds them there
        assertThat(make(OMS).folders()).singleElement().satisfies(m -> assertThat(m.created()).isFalse());
    }

    @Test
    void aFolderOutsideTheTasksFilesIsRefusedAndNothingIsMade() throws IOException {
        taskAttempt(false);
        for (String outside : List.of("src/main/java/com/example/orders/api", "src/main", "src/test", "docs/notes/sub",
                "docs/other", "config2", "SRC/main/java/com/example/orders/oms")) {
            assertExit(3, () -> make(outside)).as(outside).hasMessageContaining("is outside the Files of P1-T1")
                    .hasMessageContaining("src/main/java/com/example/orders/oms/**");
        }
        assertExit(3, () -> make(OMS + "/first", "src/main/java/com/example/orders/api"));
        assertThat(isDir(OMS + "/first")).as("every folder is checked before any is made").isFalse();
        assertThat(isDir("src/main/java/com/example/orders/api")).isFalse();
    }

    @Test
    void theGlobRulesFollowTheFixedPrefixTheFolderEntriesAndTheLiteralFiles() {
        List<String> files = List.of("src/main/java/**/oms/**", "src/test/java/com/x/*Test.java", "lib/", "a/b/c.txt", "pom.xml",
                "../escape/**", "./tools/?/run.sh");
        assertThat(AgentFolders.insideFiles("src/main/java", files)).as("at the prefix").isTrue();
        assertThat(AgentFolders.insideFiles("src/main/java/com/example/billing", files)).as("below the prefix").isTrue();
        assertThat(AgentFolders.insideFiles("src/main", files)).as("above the prefix").isFalse();
        assertThat(AgentFolders.insideFiles("src/test/java/com/x", files)).isTrue();
        assertThat(AgentFolders.insideFiles("src/test/java/com/x/deeper", files)).isTrue();
        assertThat(AgentFolders.insideFiles("src/test/java/com", files)).isFalse();
        assertThat(AgentFolders.insideFiles("lib", files)).as("a folder entry").isTrue();
        assertThat(AgentFolders.insideFiles("lib/x/y", files)).isTrue();
        assertThat(AgentFolders.insideFiles("lib2", files)).isFalse();
        assertThat(AgentFolders.insideFiles("a/b", files)).as("a literal file's parent").isTrue();
        assertThat(AgentFolders.insideFiles("a", files)).as("its ancestor").isTrue();
        assertThat(AgentFolders.insideFiles("a/b/c.txt", files)).as("the literal path itself").isFalse();
        assertThat(AgentFolders.insideFiles("a/b/d", files)).isFalse();
        assertThat(AgentFolders.insideFiles("escape", files)).as("an entry with '..' counts for nothing").isFalse();
        assertThat(AgentFolders.insideFiles("tools", files)).isTrue();
        assertThat(AgentFolders.insideFiles("tools/x", files)).isTrue();
        assertThat(AgentFolders.insideFiles("anything", List.of("**/*.java"))).as("an empty prefix allows any folder").isTrue();
        assertThat(AgentFolders.insideFiles("anything", List.of())).isFalse();
    }

    // ---- the refusals ----

    @Test
    void absolutePathsDotDotWildcardsAndOddNamesAreUsageErrors() throws IOException {
        taskAttempt(false);
        for (String bad : List.of("C:/x", "c:\\x", "C:x", "/x", "\\x", "\\\\server\\share\\x", "//server/share/x",
                "src/../x", "../outside", OMS + "/..", OMS + "/../oms2", "src/*", OMS + "/a?", "", "  ", ".", "./",
                "docs/aisdlc./x", OMS + "/sub./x", OMS + "/ x", OMS + "/x /y", OMS + "/a\nb")) {
            assertExit(2, () -> make(bad)).as("[" + bad + "]");
        }
        assertExit(2, () -> make("src/../x")).hasMessageContaining("'..'");
        assertExit(2, () -> make("C:/x")).hasMessageContaining("relative to the repo root");
        assertExit(2, () -> new AgentFolders(env.engine).make(null, List.of())).hasMessageContaining("name at least one folder");
        assertThat(env.outside.resolve("x")).doesNotExist();
    }

    @Test
    void theProtectedFoldersAreRefusedWhateverTheCase() throws IOException {
        taskAttempt(false);
        for (String bad : List.of(".git", ".git/hooks", ".GIT/x", "src/.git/x", ".aisdlc", ".aisdlc/local/x", ".Aisdlc/x",
                "docs/aisdlc", "docs/aisdlc/order-status/x", "DOCS/AISDLC/x", "docs/aisdlc/contract/x")) {
            assertExit(3, () -> make(bad)).as(bad).hasMessageContaining("lies under")
                    .hasMessageContaining("which agents never change");
        }
        assertThat(env.featureDir().resolve("x")).doesNotExist();
    }

    @Test
    void aPathThatExistsAsAFileOrUnderAFileIsRefused() throws IOException {
        taskAttempt(false);
        BuildFakes.write(env, OMS + "/OmsClient.java", "class OmsClient { }\n");
        assertExit(3, () -> make(OMS + "/OmsClient.java")).hasMessageContaining(OMS + "/OmsClient.java` exists as a file");
        assertExit(3, () -> make(OMS + "/OmsClient.java/sub")).hasMessageContaining("exists as a file, so");
        assertThat(make(OMS).folders()).singleElement().satisfies(m -> assertThat(m.created()).isFalse());
    }

    @Test
    void aPathThatLeavesTheRepoThroughALinkIsRefusedAndSoIsALinkIntoTheFeatureFolder() throws Exception {
        taskAttempt(false);
        Files.createDirectories(env.root.resolve(OMS));
        link(env.root.resolve(OMS + "/out"), env.outside);
        assertExit(3, () -> make(OMS + "/out/x")).hasMessageContaining("leaves the repo");
        assertThat(env.outside.resolve("x")).doesNotExist();
        link(env.root.resolve(OMS + "/docs"), env.root.resolve("docs/aisdlc"));
        assertExit(3, () -> make(OMS + "/docs/x")).hasMessageContaining("lies under docs/aisdlc/");
        assertThat(env.root.resolve("docs/aisdlc/x")).doesNotExist();
    }

    /** A symbolic link, or on Windows without the right to make one, a junction (which needs no right). */
    static void link(Path link, Path target) throws Exception {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException e) {
            Process p = new ProcessBuilder("cmd.exe", "/c", "mklink", "/J", link.toString(), target.toString())
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertThat(p.waitFor()).as("mklink /J: " + out).isZero();
        }
    }

    // ---- when ----

    @Test
    void withNoBuildOrFixStepOpenItRefuses() throws IOException {
        env = new TestEnv(tmp);
        assertExit(3, () -> make("src/x")).as("no feature at all").hasMessageContaining("no build or fix step is open");
        DocsFixture.toStage6(env);
        assertExit(3, () -> make("src/x")).hasMessageContaining("no build or fix step is open")
                .hasMessageContaining("for agents during a build");
        assertExit(3, () -> new AgentFolders(env.engine).make(TestEnv.FEATURE, List.of("src/x")))
                .hasMessageContaining("no build or fix step is open in feature order-status");
        assertExit(2, () -> new AgentFolders(env.engine).make("Not A Feature!", List.of("src/x")));

        // a planner step is not a build step
        Answer planner = env.steps.step(TestEnv.FEATURE, "cli", false);
        assertThat(planner.kind).isEqualTo("agent");
        assertThat(planner.agent.role).isEqualTo("planner");
        assertExit(3, () -> make("src/x")).hasMessageContaining("no build or fix step is open");
        assertThat(isDir("src/x")).isFalse();
    }

    @Test
    void aBuildStepWhoseLeaseRanOutIsNoLongerOpen() throws IOException {
        taskAttempt(false);
        assertThat(make(OMS).folders()).hasSize(1);
        env.minutes(24 * 60);
        assertExit(3, () -> make(OMS + "/later")).hasMessageContaining("no build or fix step is open");
    }

    @Test
    void aFixAttemptMakesAnyFolderButTheProtectedOnes() throws IOException {
        ReviewFixture fx = new ReviewFixture(tmp);
        env = fx.env;
        Answer r1 = fx.step();
        fx.proven("blocking", "Unknown order gives 500", "OrderStatusContractTest#unknownOrder");
        Answer fix = fx.after(r1);
        assertThat(fix.agent.work).isEqualTo("P1-review");
        AgentFolders.Result r = make("src/main/java/com/example/anywhere", "tools/scripts");
        assertThat(r.work()).isEqualTo("P1-review");
        assertThat(r.kind()).isEqualTo("review-fix");
        assertThat(isDir("src/main/java/com/example/anywhere")).isTrue();
        assertThat(isDir("tools/scripts")).isTrue();
        assertExit(3, () -> make("docs/aisdlc/order-status/fix")).hasMessageContaining("lies under docs/aisdlc/");
        assertExit(3, () -> make(".git/x")).hasMessageContaining("lies under .git/");
        assertExit(3, () -> make(".aisdlc/x")).hasMessageContaining("lies under .aisdlc/");
        assertExit(2, () -> make("../x"));
    }

    // ---- the command ----

    @Command(name = "aisdlc", subcommands = {aisdlc.engine.cli.MkdirCommand.class})
    static class Root {
    }

    String lastOut;
    String lastErr;

    int cmd(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(env.root.toString());
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine cl = new CommandLine(new Root());
        cl.setOut(new PrintWriter(out));
        cl.setErr(new PrintWriter(err));
        cl.setExecutionExceptionHandler((ex, c, r) -> {
            err.write(ex.getMessage());
            return ex instanceof aisdlc.core.AisdlcException a ? a.exitCode() : 4;
        });
        int code = cl.execute(all.toArray(new String[0]));
        // without the colour codes picocli adds when it thinks it writes to a terminal
        lastOut = out.toString().replaceAll("\u001B\\[[0-9;]*m", "");
        lastErr = err.toString().replaceAll("\u001B\\[[0-9;]*m", "");
        return code;
    }

    @Test
    void theCommandMakesTheFoldersPrintsThemAndRefusesWithNoStepOpen() throws IOException {
        taskAttempt(true); // the command uses the system clock, so the lease must be a real one
        System.setProperty("AISDLC_HOME", env.platformHome.toString());
        assertThat(cmd("mkdir", OMS, "src/test/java/com/example/orders/oms")).as(lastErr).isZero();
        assertThat(lastOut).isEqualTo("Created " + OMS + "\nCreated src/test/java/com/example/orders/oms\n");
        assertThat(cmd("mkdir", "--json", OMS)).as(lastErr).isZero();
        JsonNode j = Json.parse(lastOut);
        assertThat(j.path("feature").asText()).isEqualTo(TestEnv.FEATURE);
        assertThat(j.path("work").asText()).isEqualTo("P1-T1");
        assertThat(j.path("folders").get(0).path("folder").asText()).isEqualTo(OMS);
        assertThat(j.path("folders").get(0).path("created").asBoolean()).isFalse();
        assertThat(cmd("mkdir", "src/main/java/com/example/orders/api")).isEqualTo(3);
        assertThat(lastErr).contains("outside the Files of P1-T1");
        assertThat(cmd("mkdir", "C:/x")).isEqualTo(2);
        assertThat(cmd("mkdir")).as("a folder is required").isEqualTo(2);
        assertThat(cmd("mkdir", "--help")).isZero();
        assertThat(lastOut).startsWith("Usage: aisdlc mkdir").contains("<folder>").contains("--feature");

        env.steps.abandon(TestEnv.FEATURE, false);
        assertThat(cmd("mkdir", OMS + "/later")).isEqualTo(3);
        assertThat(lastErr).contains("no build or fix step is open");
    }
}
