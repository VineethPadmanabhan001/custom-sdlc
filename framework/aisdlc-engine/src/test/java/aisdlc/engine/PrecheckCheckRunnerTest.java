package aisdlc.engine;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.build.BuildStore;
import aisdlc.build.PrecheckRequest;
import aisdlc.build.PrecheckResult;
import aisdlc.build.PrecheckService;
import aisdlc.core.FeatureState;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.core.TreeState;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The precheck bound to the engine (A-16) with a fake Maven: a scripted {@link ProcessRunner} that writes the log and the
 * Surefire report Maven would write. Counting, reuse, the state's index, the mechanical marker on the Maven process,
 * the mapping of results (red, infrastructure, red only for a skipped test, accepted later), and the pending check of
 * {@code precheck.inStep: false}.
 */
class PrecheckCheckRunnerTest {

    static final String LOG_GREEN = "[INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---\n"
            + "[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0\n[INFO] BUILD SUCCESS\n";
    static final String LOG_COMPILE = "[INFO] --- maven-compiler-plugin:3.11.0:compile (default-compile) @ svc ---\n"
            + "[ERROR] COMPILATION ERROR :\n[ERROR] /x/src/main/java/A.java:[3,9] cannot find symbol\n[INFO] BUILD FAILURE\n";
    static final String LOG_DEPENDENCY = "[INFO] Scanning for projects...\n[INFO] BUILD FAILURE\n[ERROR] Failed to execute goal "
            + "on project svc: Could not resolve dependencies for project t:svc:jar:1: Connection refused\n";

    @TempDir
    Path tmp;

    TestEnv env;
    /** What the fake Maven does next: the exit code, the log, and the test cases of its report. */
    final List<Object[]> script = new ArrayList<>();
    final List<Long> markerPids = new ArrayList<>();
    int mavenRuns;
    PrecheckCheckRunner runner;

    @BeforeEach
    void setUp() throws IOException {
        env = new TestEnv(tmp, true); // real time: Surefire reports count only when newer than the run's start
        env.start();
        TextFiles.write(env.root.resolve(".gitignore"), "target/\n");
        TextFiles.write(env.root.resolve("mvnw.cmd"), "@echo off\n");
        TextFiles.write(env.root.resolve("mvnw"), "#!/bin/sh\n");
        TextFiles.write(env.root.resolve("src/main/java/A.java"), "class A { }\n");
        env.git.run("add", "-A");
        env.git.commit("service");
        runner = new PrecheckCheckRunner(env.engine, this::maven);
    }

    void then(int exit, String log, String... cases) {
        script.add(new Object[] {exit, log, cases});
    }

    /** The fake Maven: reports its process, writes the log and the Surefire report, and exits. */
    ProcessRunner.Result maven(ProcessRunner.Request req) {
        mavenRuns++;
        Object[] next = script.remove(0);
        if (req.onStart() != null) {
            req.onStart().accept(424242L);
            FeatureState.Mechanical m = env.engine.store().read(TestEnv.FEATURE).mechanical;
            markerPids.add(m == null ? null : m.pid);
        }
        String log = (String) next[1];
        TextFiles.write(req.logFile(), log);
        String[] cases = (String[]) next[2];
        if (cases.length > 0) {
            StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuite name=\"T\" tests=\""
                    + cases.length + "\">\n");
            for (String c : cases) {
                boolean skipped = c.endsWith(":skipped");
                String name = skipped ? c.substring(0, c.length() - ":skipped".length()) : c;
                x.append("  <testcase name=\"").append(name).append("\" classname=\"com.example.StatusTest\" time=\"0.01\"")
                        .append(skipped ? "><skipped/></testcase>\n" : "/>\n");
            }
            x.append("</testsuite>\n");
            TextFiles.write(env.root.resolve("target/surefire-reports/TEST-com.example.StatusTest.xml"), x.toString());
        }
        return ProcessRunner.Result.of((Integer) next[0], log);
    }

    CheckRunner.CheckRequest request(boolean counted) {
        String hash = new TreeState(env.root).hash(TestEnv.FEATURE);
        return new CheckRunner.CheckRequest(TestEnv.FEATURE, "P1-T1", 1, "S-1", env.git.headCommit(), hash, counted);
    }

    PrecheckResult file(String id) {
        return new BuildStore(env.engine.paths()).precheck(TestEnv.FEATURE, id).orElseThrow();
    }

    @Test
    void aCountedRunIsRecordedByTheStepIndexedReusedOnTheSameTreeAndMarksTheMavenProcess() {
        TextFiles.write(env.root.resolve("src/main/java/A.java"), "class A { int v; }\n");
        then(0, LOG_GREEN, "known");
        CheckRunner.CheckResult r = runner.run(request(true));
        assertThat(r.isGreen()).isTrue();
        assertThat(r.id()).isEqualTo("PC-0001");
        assertThat(r.reused()).isFalse();
        assertThat(markerPids).as("the marker names the Maven process while it runs").containsExactly(424242L);
        FeatureState s = env.state();
        assertThat(s.mechanical).as("a marker it set itself is cleared").isNull();
        assertThat(s.prechecks).singleElement().satisfies(e -> {
            assertThat(e.id).isEqualTo("PC-0001");
            assertThat(e.counted).isTrue();
            assertThat(e.work).isEqualTo("P1-T1");
            assertThat(e.treeHash).isEqualTo(r.treeHash());
        });
        PrecheckResult f = file("PC-0001");
        assertThat(f.by).isEqualTo("step");
        assertThat(f.counted).isTrue();
        assertThat(f.attempt).isEqualTo(1);
        assertThat(f.step).isEqualTo("S-1");

        CheckRunner.CheckResult again = runner.run(request(true));
        assertThat(again.reused()).isTrue();
        assertThat(again.id()).isEqualTo("PC-0001");
        assertThat(mavenRuns).as("the same tree runs no Maven again").isEqualTo(1);
        assertThat(runner.find(TestEnv.FEATURE, "PC-0001")).hasValueSatisfying(c -> assertThat(c.isGreen()).isTrue());
        assertThat(runner.latestOnTree(TestEnv.FEATURE, r.treeHash())).hasValueSatisfying(c -> assertThat(c.id()).isEqualTo("PC-0001"));
        assertThat(runner.find(TestEnv.FEATURE, "PC-0099")).isEmpty();
    }

    @Test
    void redInfrastructureAndASkippedTestMapToTheEnginesResultsAndAnAcceptedSkipTurnsGreen() {
        TextFiles.write(env.root.resolve("src/main/java/A.java"), "class A { broken }\n");
        then(1, LOG_COMPILE);
        CheckRunner.CheckResult red = runner.run(request(false));
        assertThat(red.isRed()).isTrue();
        assertThat(red.failureKind()).isEqualTo("compile");
        assertThat(red.onlyUnaccepted()).isFalse();
        assertThat(file(red.id()).counted).as("an uncounted request").isFalse();
        assertThat(file(red.id()).by).isEqualTo("command");

        TextFiles.write(env.root.resolve("src/main/java/A.java"), "class A { int w; }\n");
        then(1, LOG_DEPENDENCY);
        CheckRunner.CheckResult infra = runner.run(request(true));
        assertThat(infra.isInfrastructure()).isTrue();
        assertThat(infra.failureKind()).isEqualTo("dependency");

        then(0, LOG_GREEN, "known", "slow:skipped");
        CheckRunner.CheckResult skipped = runner.run(request(true));
        assertThat(mavenRuns).as("an infrastructure result is never reused").isEqualTo(3);
        assertThat(skipped.isRed()).isTrue();
        assertThat(skipped.onlyUnaccepted()).isTrue();
        assertThat(skipped.unaccepted()).containsExactly(new CheckRunner.Unaccepted("skipped", "com.example.StatusTest#slow"));

        env.engine.store().update(TestEnv.FEATURE, st -> {
            FeatureState.AcceptedSkip k = new FeatureState.AcceptedSkip();
            k.test = "com.example.StatusTest#slow";
            k.reason = "needs a database";
            st.acceptedSkips.add(k);
        });
        assertThat(runner.find(TestEnv.FEATURE, skipped.id())).hasValueSatisfying(c -> assertThat(c.isGreen()).isTrue());
        assertThat(file(skipped.id()).green()).as("written back").isTrue();
        assertThat(runner.latestOnTree(TestEnv.FEATURE, skipped.treeHash()))
                .hasValueSatisfying(c -> assertThat(c.id()).isEqualTo(skipped.id()));
    }

    @Test
    void withThePrecheckOutsideTheStepItIsPendingUntilARunOnTheTreeExistsWhichTheAttemptThenClaims() {
        env.config("precheck:\n  inStep: false\n");
        TextFiles.write(env.root.resolve("src/main/java/A.java"), "class A { int v; }\n");
        CheckRunner.CheckResult pending = runner.run(request(true));
        assertThat(pending.isPending()).isTrue();
        assertThat(mavenRuns).isZero();

        // the developer runs `aisdlc precheck` in a terminal
        then(0, LOG_GREEN, "known");
        PrecheckService svc = new PrecheckService(env.root, env.engine.config(), this::maven, env.clock);
        PrecheckResult byHand = svc.run(PrecheckRequest.of(TestEnv.FEATURE)).result();
        assertThat(byHand.counted).isFalse();

        CheckRunner.CheckResult claimed = runner.run(request(true));
        assertThat(claimed.isGreen()).isTrue();
        assertThat(claimed.id()).isEqualTo(byHand.id);
        assertThat(mavenRuns).isEqualTo(1);
        assertThat(file(byHand.id).counted).as("claimed by the attempt, once").isTrue();
        assertThat(file(byHand.id).by).isEqualTo("step");
        assertThat(env.state().prechecks).extracting(e -> e.id).containsExactly(byHand.id);
    }
}
