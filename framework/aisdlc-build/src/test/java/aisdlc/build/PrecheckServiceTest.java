package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The precheck service with a scripted Maven: every row of table 9.3, hashing and reuse, report checks, contract calls. */
class PrecheckServiceTest {

    static final String F = Fixtures.FEATURE;

    @TempDir
    static Path shared;

    static Fixtures.SharedRepo sr;
    Path repo;
    Git git;
    Paths paths;
    Fixtures.FakeMaven maven;

    @BeforeAll
    static void createRepo() throws Exception {
        sr = new Fixtures.SharedRepo(shared.resolve("svc"), false);
    }

    @BeforeEach
    void setUp() {
        sr.reset();
        repo = sr.dir;
        git = sr.git;
        paths = new Paths(repo);
        maven = new Fixtures.FakeMaven();
    }

    private PrecheckService service(Object... config) {
        return new PrecheckService(repo, Fixtures.config(repo, config), maven, Clock.system(), false);
    }

    private PrecheckResult run(PrecheckService s) {
        return s.run(PrecheckRequest.of(F)).result();
    }

    private static Consumer<ProcessRunner.Request> report(String cls, String... cases) {
        return r -> {
            try {
                Fixtures.report(sr.dir, "", cls, cases);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        };
    }

    private static Consumer<ProcessRunner.Request> calls(String... lines) {
        return r -> {
            try {
                Fixtures.calls(sr.dir, "", lines);
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        };
    }

    private static Consumer<ProcessRunner.Request> both(Consumer<ProcessRunner.Request> a, Consumer<ProcessRunner.Request> b) {
        return r -> {
            a.accept(r);
            b.accept(r);
        };
    }

    private void edit(String file, String text) throws IOException {
        Fixtures.write(repo.resolve(file), text);
    }

    private void pomWith(String insideProject) throws IOException {
        edit("pom.xml", Fixtures.POM.replace("</project>", insideProject + "</project>"));
    }

    // ---- exit 0 ----

    @Test
    void greenRunWritesTheResultTheLogAndTheTestsAndLeavesNoPointer() throws Exception {
        List<JsonNode> pointer = new ArrayList<>();
        maven.then(0, Fixtures.LOG_GREEN, both(report("p.ATest", "a", "b()"), r -> {
            pointer.add(Json.readTree(paths.currentBuild()));
            assertThat(paths.buildLock()).exists();
        }));
        PrecheckResult r = run(service());

        assertThat(r.id).isEqualTo("PC-0001");
        assertThat(r.green()).isTrue();
        assertThat(r.failure).isNull();
        assertThat(r.feature).isEqualTo(F);
        assertThat(r.branch).isEqualTo("main");
        assertThat(r.head).isEqualTo(sr.base);
        assertThat(r.treeHash).hasSize(40);
        assertThat(r.by).isEqualTo("command");
        assertThat(r.counted).isFalse();
        assertThat(r.maven.command).containsExactly("./mvnw", "-B", "-ntp", "clean", "verify");
        assertThat(r.maven.exitCode).isZero();
        assertThat(r.maven.log).isEqualTo(".aisdlc/local/logs/order-status/PC-0001.log");
        assertThat(Files.readString(repo.resolve(r.maven.log))).isEqualTo(Fixtures.LOG_GREEN);
        assertThat(r.tests.run).isEqualTo(2);
        assertThat(r.tests.passed).containsExactly("p.ATest#a", "p.ATest#b");
        assertThat(r.warnings).isEmpty(); // the Java 25 Unsafe warning is not a failure
        assertThat(paths.precheckFile(F, "PC-0001")).exists();
        assertThat(Json.read(paths.precheckFile(F, "PC-0001"), PrecheckResult.class).treeHash).isEqualTo(r.treeHash);

        assertThat(pointer).hasSize(1);
        assertThat(pointer.get(0).path("id").asText()).isEqualTo("PC-0001");
        assertThat(pointer.get(0).path("kind").asText()).isEqualTo("precheck");
        assertThat(pointer.get(0).path("feature").asText()).isEqualTo(F);
        assertThat(pointer.get(0).path("file").asText()).isEqualTo(r.maven.log);
        assertThat(pointer.get(0).path("pid").asLong()).isEqualTo(4242);
        assertThat(paths.currentBuild()).doesNotExist();
        assertThat(paths.buildLock()).doesNotExist();
    }

    @Test
    void theCommandRunsFromTheRepoRootWithTheWrapperAndJavaHomeFromConfig() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a")).then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        run(service());
        ProcessRunner.Request req = maven.last();
        assertThat(req.workDir()).isEqualTo(repo);
        assertThat(req.command().subList(req.command().size() - 4, req.command().size())).containsExactly("-B", "-ntp", "clean", "verify");
        assertThat(req.command().get(req.command().size() - 5)).endsWith("mvnw");
        assertThat(req.env()).doesNotContainKey("JAVA_HOME");
        assertThat(req.timeout().toMinutes()).isEqualTo(30);
        assertThat(req.logFile()).isEqualTo(paths.buildLog(F, "PC-0001"));

        PrecheckService custom = service("build.javaHome", "C:/jdk25", "precheck.timeoutMinutes", 7,
                "precheck.command", List.of("{mvnw}", "-B", "verify"));
        custom.run(PrecheckRequest.of(F));
        List<String> cmd = maven.last().command();
        assertThat(maven.last().env()).containsEntry("JAVA_HOME", "C:/jdk25");
        assertThat(maven.last().timeout().toMinutes()).isEqualTo(7);
        assertThat(cmd.subList(cmd.size() - 2, cmd.size())).containsExactly("-B", "verify");
    }

    @Test
    void onWindowsTheCommandIsTheAbsoluteWrapperCmd() throws Exception {
        Files.delete(repo.resolve("mvnw"));
        edit("mvnw.cmd", "@echo off\n");
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckResult r = new PrecheckService(repo, Fixtures.config(repo, "build.javaHome", "C:/jdk25"), maven, Clock.system(), true)
                .run(PrecheckRequest.of(F)).result();
        assertThat(r.maven.command).containsExactly("mvnw.cmd", "-B", "-ntp", "clean", "verify");
        assertThat(maven.last().command().get(0)).isEqualTo(repo.resolve("mvnw.cmd").toString());
        assertThat(maven.last().env()).containsEntry("JAVA_HOME", "C:/jdk25");
        assertThat(r.maven.javaHome).isEqualTo("C:/jdk25");
    }

    @Test
    void aGreenBuildWithNoTestsWarns() {
        maven.then(0, Fixtures.LOG_GREEN);
        PrecheckResult r = run(service());
        assertThat(r.green()).isTrue();
        assertThat(r.warnings).anyMatch(w -> w.contains("no test ran"));
    }

    @Test
    void aFailingTestBehindTestFailureIgnoreStillMakesTheRunRed() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a", "b:failure:boom"));
        PrecheckResult r = run(service());
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("test");
        assertThat(r.failure.summary).contains("p.ATest#b");
    }

    // ---- table 9.3 ----

    @Test
    void noWrapperIsInfrastructureWithTheHintAndMavenIsNotStarted() throws Exception {
        Files.delete(repo.resolve("mvnw"));
        PrecheckResult r = run(service());
        assertThat(maven.runs()).isZero();
        assertThat(r.infrastructure()).isTrue();
        assertThat(r.kind()).isEqualTo("wrapper");
        assertThat(r.failure.summary).contains("the service needs the Maven wrapper (`mvn wrapper:wrapper`)");
        assertThat(paths.precheckFile(F, "PC-0001")).exists();
        assertThat(paths.currentBuild()).doesNotExist();
    }

    @Test
    void aProcessThatCannotStartIsInfrastructureWrapper() {
        ProcessRunner broken = req -> ProcessRunner.Result.notStarted("Cannot run program");
        PrecheckResult r = new PrecheckService(repo, Fixtures.config(repo), broken, Clock.system(), false)
                .run(PrecheckRequest.of(F)).result();
        assertThat(r.infrastructure()).isTrue();
        assertThat(r.kind()).isEqualTo("wrapper");
        assertThat(r.failure.summary).contains("Cannot run program");
    }

    @Test
    void javaHomeProblemIsInfrastructureWrapper() {
        maven.then(1, "Error: JAVA_HOME is not defined correctly.\n");
        PrecheckResult r = run(service());
        assertThat(r.infrastructure()).isTrue();
        assertThat(r.kind()).isEqualTo("wrapper");
    }

    @Test
    void unresolvedDependenciesAreInfrastructureWhenThePomIsUntouched() {
        maven.then(1, Fixtures.LOG_DEPENDENCY);
        PrecheckResult r = run(service());
        assertThat(r.infrastructure()).isTrue();
        assertThat(r.kind()).isEqualTo("dependency");
        assertThat(r.maven.exitCode).isEqualTo(1);
    }

    @Test
    void unresolvedDependenciesAreRedWhenThisAttemptChangedAPom() throws Exception {
        pomWith("<dependencies><dependency><groupId>no</groupId><artifactId>such</artifactId><version>9</version></dependency></dependencies>");
        maven.then(1, Fixtures.LOG_DEPENDENCY);
        PrecheckResult r = run(service());
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("dependency");
    }

    @Test
    void thePomBaseIsTheWorksStartCommit() throws Exception {
        pomWith("<description>changed in an earlier commit</description>");
        Fixtures.commitAll(git, "pom change");
        maven.then(1, Fixtures.LOG_DEPENDENCY).then(1, Fixtures.LOG_DEPENDENCY);
        // against HEAD the pom is unchanged: infrastructure
        assertThat(run(service()).infrastructure()).isTrue();
        // against the commit the work started on, this attempt changed it: red
        PrecheckResult r = service().run(PrecheckRequest.of(F).startCommit(sr.base).force(true)).result();
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("dependency");
    }

    @Test
    void jvmCrashIsInfrastructure() {
        maven.then(1, "[INFO] --- surefire:3.5.4:test ---\n[ERROR] The forked VM terminated without properly saying goodbye. VM crash\n");
        PrecheckResult r = run(service());
        assertThat(r.infrastructure()).isTrue();
        assertThat(r.kind()).isEqualTo("jvm");
    }

    @Test
    void compilationErrorIsRedCompileWithAnExcerpt() {
        maven.then(1, Fixtures.LOG_COMPILE);
        PrecheckResult r = run(service());
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("compile");
        assertThat(r.failure.summary).contains("cannot find symbol");
        assertThat(r.failure.excerpt).contains("[ERROR] /x/src/main/java/A.java:[3,9] cannot find symbol").doesNotContain("Help 1");
    }

    @Test
    void failingTestsAreRedTestWithTheirMessages() {
        maven.then(1, Fixtures.LOG_TEST, report("p.ATest", "a", "b:failure:expected 1 but was 2", "c:error:NPE"));
        PrecheckResult r = run(service());
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("test");
        assertThat(r.tests.run).isEqualTo(3);
        assertThat(r.tests.failed).isEqualTo(1);
        assertThat(r.tests.errors).isEqualTo(1);
        assertThat(r.tests.failedTests).extracting(t -> t.id).containsExactly("p.ATest#b", "p.ATest#c");
        assertThat(r.tests.failedTests.get(0).message).isEqualTo("expected 1 but was 2");
        assertThat(r.failure.excerpt).contains("p.ATest#b: expected 1 but was 2");
    }

    @Test
    void timeoutBeforeCompilingIsInfrastructureAndAfterIsRed() {
        maven.thenTimeout("[INFO] Scanning for projects...\n[INFO] --- clean:3.2.0:clean ---\n")
                .thenTimeout("[INFO] --- compiler:3.14.0:compile ---\n[INFO] --- surefire:3.5.4:test ---\n");
        PrecheckResult before = run(service("precheck.timeoutMinutes", 1));
        assertThat(before.infrastructure()).isTrue();
        assertThat(before.kind()).isEqualTo("timeout");
        assertThat(maven.last().timeout().toMinutes()).isEqualTo(1);
        PrecheckResult after = service("precheck.timeoutMinutes", 1).run(PrecheckRequest.of(F).force(true)).result();
        assertThat(after.red()).isTrue();
        assertThat(after.kind()).isEqualTo("timeout");
    }

    @Test
    void otherFailuresAreRedOnlyAfterCompilingStarted() {
        maven.then(1, "[INFO] --- clean:3.2.0:clean ---\n[ERROR] Failed to execute goal clean: cannot delete\n")
                .then(1, "[INFO] --- compiler:3.14.0:compile ---\n[INFO] --- jar:3.4.2:jar ---\n[ERROR] Failed to execute goal jar: odd\n");
        PrecheckResult before = run(service());
        assertThat(before.infrastructure()).isTrue();
        assertThat(before.kind()).isEqualTo("unknown");
        PrecheckResult after = service().run(PrecheckRequest.of(F).force(true)).result();
        assertThat(after.red()).isTrue();
        assertThat(after.kind()).isEqualTo("unknown");
    }

    // ---- tree hash, reuse, counting ----

    @Test
    void anUnchangedTreeReusesTheEarlierResultUntilForced() throws Exception {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a")).then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckService s = service();
        PrecheckService.Outcome first = s.run(PrecheckRequest.of(F).by("step").forAttempt("P1-T1", 1, "S-1"));
        assertThat(first.reused()).isFalse();
        assertThat(first.countedNow()).isTrue();
        // ticking a box in plan.md changes nothing the tests read: the feature folder is out of the hash
        edit("docs/aisdlc/" + F + "/plan.md", "- [x] P1-T1: done\n");
        PrecheckService.Outcome again = s.run(PrecheckRequest.of(F).by("step").forAttempt("P1-T1", 2, "S-2"));
        assertThat(again.reused()).isTrue();
        assertThat(again.countedNow()).isFalse();
        assertThat(again.result().id).isEqualTo("PC-0001");
        assertThat(again.result().attempt).isEqualTo(1);
        assertThat(maven.runs()).isEqualTo(1);

        PrecheckResult forced = s.run(PrecheckRequest.of(F).force(true)).result();
        assertThat(maven.runs()).isEqualTo(2);
        assertThat(forced.id).isEqualTo("PC-0002");
        assertThat(forced.forced).isTrue();
        assertThat(forced.treeHash).isEqualTo(first.result().treeHash);
        // the forced result is now the one for that hash
        assertThat(s.run(PrecheckRequest.of(F)).result().id).isEqualTo("PC-0002");
        assertThat(maven.runs()).isEqualTo(2);
        assertThat(s.findOnTree(F, forced.treeHash)).get().extracting(x -> x.id).isEqualTo("PC-0002");
    }

    @Test
    void aChangedFileAnUntrackedFileOrADifferentCommandMeansANewRun() throws Exception {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a")).then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"))
                .then(0, Fixtures.LOG_GREEN, report("p.ATest", "a")).then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckService s = service();
        String h1 = run(s).treeHash;
        edit("src/main/java/A.java", "class A { int x; }\n");
        String h2 = run(s).treeHash;
        edit("src/main/java/New.java", "class New {}\n");
        String h3 = run(s).treeHash;
        assertThat(List.of(h1, h2, h3)).doesNotHaveDuplicates();
        assertThat(maven.runs()).isEqualTo(3);
        // the same tree under another command is not the same check
        PrecheckService other = service("precheck.command", List.of("{mvnw}", "-B", "verify"));
        assertThat(other.run(PrecheckRequest.of(F)).reused()).isFalse();
        assertThat(maven.runs()).isEqualTo(4);
        // ignored files are not part of the hash
        edit("target/classes/x.class", "junk");
        assertThat(s.treeHash(F)).isEqualTo(h3);
    }

    @Test
    void onlyAStepOrPendingCheckRunCountsAndAHandRunIsClaimedOnce() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckService s = service();
        PrecheckResult byHand = s.run(PrecheckRequest.of(F)).result();
        assertThat(byHand.counted).isFalse();
        assertThat(byHand.by).isEqualTo("command");

        // the loop then asks for the same tree: the earlier result counts for the attempt, once
        PrecheckService.Outcome claimed = s.run(PrecheckRequest.of(F).by("step").forAttempt("P1-T2", 2, "S-9"));
        assertThat(claimed.reused()).isTrue();
        assertThat(claimed.countedNow()).isTrue();
        assertThat(claimed.result().counted).isTrue();
        assertThat(claimed.result().by).isEqualTo("step");
        assertThat(claimed.result().work).isEqualTo("P1-T2");
        assertThat(claimed.result().attempt).isEqualTo(2);
        assertThat(claimed.result().step).isEqualTo("S-9");
        assertThat(s.store().precheck(F, "PC-0001")).get().extracting(x -> x.counted).isEqualTo(true);

        PrecheckService.Outcome third = s.run(PrecheckRequest.of(F).by("step").forAttempt("P1-T2", 3, "S-10"));
        assertThat(third.reused()).isTrue();
        assertThat(third.countedNow()).isFalse();
        assertThat(third.result().attempt).isEqualTo(2);
        assertThat(maven.runs()).isEqualTo(1);
    }

    @Test
    void aPendingCheckRunCountsLikeAStepRun() {
        maven.then(1, Fixtures.LOG_COMPILE);
        PrecheckResult r = service().run(PrecheckRequest.of(F).by("pending-check").forAttempt("P1-T1", 1, "S-1")).result();
        assertThat(r.counted).isTrue();
        assertThat(r.by).isEqualTo("pending-check");
    }

    @Test
    void infrastructureResultsAreNotReusedBecauseTheyCanBeRetried() {
        maven.then(1, Fixtures.LOG_DEPENDENCY).then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckService s = service();
        assertThat(run(s).infrastructure()).isTrue();
        PrecheckService.Outcome second = s.run(PrecheckRequest.of(F));
        assertThat(second.reused()).isFalse();
        assertThat(second.result().green()).isTrue();
        assertThat(maven.runs()).isEqualTo(2);
    }

    @Test
    void theIndexEntryGoesIntoTheStateOnceAndIsReplacedOnReuse() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckResult r = run(service());
        FeatureState state = FeatureState.create(F, "full", Clock.system());
        PrecheckService.index(state, r);
        r.counted = true;
        PrecheckService.index(state, r);
        assertThat(state.prechecks).hasSize(1);
        FeatureState.PrecheckEntry e = state.prechecks.get(0);
        assertThat(e.id).isEqualTo("PC-0001");
        assertThat(e.treeHash).isEqualTo(r.treeHash);
        assertThat(e.result).isEqualTo("green");
        assertThat(e.counted).isTrue();
    }

    // ---- skipped, missing, test configuration (9.4) ----

    @Test
    void skippedTestsTurnAGreenRunRedUntilAccepted() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a", "b:skipped"));
        PrecheckService s = service();
        PrecheckResult r = run(s);
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("skipped");
        assertThat(r.redOnlyForAcceptance()).isTrue();
        assertThat(r.tests.skippedTests).containsExactly("p.ATest#b");
        assertThat(r.failure.items).containsExactly("p.ATest#b");

        // accepted by the developer: the same tree now counts as green, and Maven does not run again
        FeatureState.AcceptedSkip ok = new FeatureState.AcceptedSkip();
        ok.test = "p.ATest#b";
        ok.reason = "needs a database";
        PrecheckService.Outcome after = s.run(PrecheckRequest.of(F).acceptedSkips(List.of(ok)));
        assertThat(after.reused()).isTrue();
        assertThat(after.result().green()).isTrue();
        assertThat(after.result().failure).isNull();
        assertThat(s.store().precheck(F, "PC-0001")).get().extracting(PrecheckResult::green).isEqualTo(true);
        assertThat(maven.runs()).isEqualTo(1);
    }

    @Test
    void applyAcceptancesTurnsAStoredResultGreenAndOnlyWhenEverythingIsAccepted() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a", "b:skipped", "c:skipped"));
        PrecheckService s = service();
        run(s);
        FeatureState.AcceptedSkip b = new FeatureState.AcceptedSkip();
        b.test = "p.ATest#b";
        FeatureState.AcceptedSkip c = new FeatureState.AcceptedSkip();
        c.test = "p.ATest#c";
        PrecheckResult partly = s.applyAcceptances(F, "PC-0001", List.of(b));
        assertThat(partly.red()).isTrue();
        assertThat(partly.failure.items).containsExactly("p.ATest#c");
        PrecheckResult all = s.applyAcceptances(F, "PC-0001", List.of(b, c));
        assertThat(all.green()).isTrue();
        assertThatThrownBy(() -> s.applyAcceptances(F, "PC-0099", List.of())).isInstanceOf(AisdlcException.class);
    }

    @Test
    void aTestThatPassedInTheLastGreenRunAndIsGoneIsMissing() throws Exception {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a", "b"));
        assertThat(run(service()).green()).isTrue();
        edit("src/main/java/A.java", "class A { int x; }\n");
        Fixtures.commitAll(git, "work");
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckResult r = run(service());
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("missing");
        assertThat(r.tests.missingTests).containsExactly("p.ATest#b");
        assertThat(r.failure.items).containsExactly("p.ATest#b");
    }

    @Test
    void aGreenRunOnAnotherBranchIsNotTheBaselineForMissingTests() throws Exception {
        git.exec("checkout", "-q", "-b", "side");
        edit("src/main/java/Side.java", "class Side {}\n");
        Fixtures.commitAll(git, "side work");
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a", "b"));
        assertThat(run(service()).green()).isTrue();
        git.exec("checkout", "-q", "main");
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckResult r = run(service());
        assertThat(r.tests.missingTests).isEmpty();
        assertThat(r.green()).isTrue();
    }

    @Test
    void testsSwitchedOffOutsideThePomAreRedAndNeverBecomeTheBaseline() throws Exception {
        // Review finding A4 (the reviewer's probe): .mvn/maven.config with -DskipTests, Maven exits 0, no report at all.
        maven.then(0, Fixtures.LOG_GREEN, report("p.OrderStatusTest", "known", "unknown", "shipped"));
        assertThat(run(service()).green()).isTrue();
        Fixtures.commitAll(git, "P1-T2: task");
        String start = git.headCommit();

        edit("src/main/java/A.java", "class A { int broken; }\n");
        edit(".mvn/maven.config", "-DskipTests\n");
        maven.then(0, Fixtures.LOG_GREEN, r -> {
            try {
                // what `clean` does: the earlier run's report is gone
                Files.delete(repo.resolve("target/surefire-reports/TEST-p.OrderStatusTest.xml"));
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
        PrecheckResult skipped = service().run(PrecheckRequest.of(F).by("step").forAttempt("P1-review", 1, "S-1").startCommit(start))
                .result();
        assertThat(skipped.red()).isTrue();
        assertThat(skipped.tests.missingTests).containsExactly("p.OrderStatusTest#known", "p.OrderStatusTest#unknown",
                "p.OrderStatusTest#shipped");
        assertThat(skipped.pom.testConfigChanges).singleElement().asString().startsWith(".mvn/maven.config#added:");
        assertThat(skipped.redOnlyForAcceptance()).isTrue();

        // the next run still compares with the green run of three tests: the empty run did not become the baseline
        Files.delete(repo.resolve(".mvn/maven.config"));
        edit("src/main/java/A.java", "class A { int broken2; }\n");
        maven.then(0, Fixtures.LOG_GREEN, report("p.OrderStatusTest", "known"));
        PrecheckResult next = service().run(PrecheckRequest.of(F).by("step").forAttempt("P1-review", 2, "S-2").startCommit(start))
                .result();
        assertThat(next.kind()).isEqualTo("missing");
        assertThat(next.tests.missingTests).containsExactly("p.OrderStatusTest#unknown", "p.OrderStatusTest#shipped");
    }

    @Test
    void aChangedBuildSettingIsRedUntilTheDeveloperAcceptsIt() throws Exception {
        edit(".mvn/wrapper/maven-wrapper.properties", "distributionUrl=https://downloads.example.invalid/apache-maven-3.9.9-bin.zip\n");
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckService s = service();
        PrecheckResult r = run(s);
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("pom-tests");
        String key = r.failure.items.get(0);
        assertThat(key).startsWith(".mvn/wrapper/maven-wrapper.properties#added:");
        FeatureState.AcceptedSkip ok = new FeatureState.AcceptedSkip();
        ok.test = key;
        assertThat(s.applyAcceptances(F, r.id, List.of(ok)).green()).isTrue();
    }

    @Test
    void aBuildWithNoReportAndNoEarlierGreenRunIsStillGreenWithAWarning() {
        // the first check of a service with no tests yet: nothing is missing, so nothing to accept
        maven.then(0, Fixtures.LOG_GREEN);
        PrecheckResult r = run(service());
        assertThat(r.green()).isTrue();
        assertThat(r.tests.missingTests).isEmpty();
        assertThat(r.warnings).anyMatch(w -> w.contains("no test ran"));
    }

    @Test
    void anAddedRepositoryIsRedAndMavenIsNotStarted() throws Exception {
        pomWith("<repositories><repository><id>evil</id><url>https://x.invalid/m</url></repository></repositories>");
        PrecheckResult r = run(service());
        assertThat(maven.runs()).isZero();
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("pom-repository");
        assertThat(r.pom.addedRepositories).containsExactly("pom.xml: repository evil https://x.invalid/m");
        assertThat(r.redOnlyForAcceptance()).isFalse();
    }

    @Test
    void testConfigurationChangesAreRedUntilAccepted() throws Exception {
        pomWith("<properties><skipITs>true</skipITs></properties>");
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckService s = service();
        PrecheckResult r = run(s);
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("pom-tests");
        assertThat(r.pom.testConfigChanges).containsExactly("pom.xml#property:skipITs=true");
        FeatureState.AcceptedSkip ok = new FeatureState.AcceptedSkip();
        ok.test = "pom.xml#property:skipITs=true";
        assertThat(s.applyAcceptances(F, r.id, List.of(ok)).green()).isTrue();
    }

    // ---- contract (9.4) ----

    @Test
    void contractCoverageUsesPathTemplatesBasePathsAnd4XX() throws Exception {
        Fixtures.effectiveContract(repo);
        edit("target/aisdlc/contract-calls.jsonl", "stale\n");
        maven.then(0, Fixtures.LOG_GREEN, both(r -> assertThat(repo.resolve("target/aisdlc")).doesNotExist(),
                both(report("p.ContractTest", "known", "unknown"),
                        calls(Fixtures.call("GET", "/api/v1/orders/A-1001/status", 200, true, "p.ContractTest#known"),
                                Fixtures.call("POST", "/api/v1/orders", 201, true, "p.ContractTest#create"),
                                Fixtures.call("GET", "/api/v1/orders/A-9/status", 409, true, "p.ContractTest#unknown")))));
        PrecheckResult r = service().run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(r.green()).isTrue();
        assertThat(r.contract.mode).isEqualTo("on");
        assertThat(r.contract.file).isEqualTo("docs/aisdlc/contract/orders-api.effective.yaml");
        assertThat(r.contract.calls).isEqualTo(3);
        assertThat(r.contract.uncoveredOperations).containsExactly("GET /v1/orders/search");
        assertThat(r.contract.uncoveredResponses).containsExactly("GET /v1/orders/{orderId}/status 404");
        assertThat(r.contract.violations).isEmpty();
    }

    @Test
    void reportModeListsViolationsAndChangesNothing() throws Exception {
        Fixtures.effectiveContract(repo);
        maven.then(0, Fixtures.LOG_GREEN, both(report("p.ContractTest", "known"),
                calls(Fixtures.call("GET", "/api/v1/orders/A-1001/status", 200, false, "p.ContractTest#known"))));
        PrecheckResult r = service("contract.tests", "report").run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(r.green()).isTrue();
        assertThat(r.contract.mode).isEqualTo("report");
        assertThat(r.contract.violations).hasSize(1);
        assertThat(r.contract.violations.get(0).operation).isEqualTo("GET /v1/orders/{orderId}/status");
        assertThat(r.contract.violations.get(0).test).isEqualTo("p.ContractTest#known");
        assertThat(r.warnings).anyMatch(w -> w.contains("1 contract violations recorded in report mode"));
    }

    @Test
    void inOnModeAFailingTestWithAnInvalidCallIsKindContract() throws Exception {
        Fixtures.effectiveContract(repo);
        maven.then(1, Fixtures.LOG_TEST, both(report("p.ContractTest", "known:failure:Response does not match", "other"),
                calls(Fixtures.call("GET", "/api/v1/orders/A-1001/status", 200, false, "p.ContractTest#known"))));
        PrecheckResult r = service().run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("contract");
        assertThat(r.contract.violations).hasSize(1);
    }

    @Test
    void aFailingTestWithoutAnInvalidCallIsKindTestEvenWhenAnotherTestBrokeTheContract() throws Exception {
        Fixtures.effectiveContract(repo);
        maven.then(1, Fixtures.LOG_TEST, both(report("p.ContractTest", "known:failure:x", "plain:failure:y"),
                calls(Fixtures.call("GET", "/api/v1/orders/A-1001/status", 200, false, "p.ContractTest#known"))));
        assertThat(service().run(PrecheckRequest.of(F).contract("orders-api", null)).result().kind()).isEqualTo("test");
    }

    @Test
    void aViolationRecordedInOnModeWhileTheBuildPassedIsStillRed() throws Exception {
        Fixtures.effectiveContract(repo);
        maven.then(0, Fixtures.LOG_GREEN, both(report("p.ContractTest", "known"),
                calls(Fixtures.call("GET", "/api/v1/orders/A-1001/status", 200, false, "p.ContractTest#known"))));
        PrecheckResult r = service().run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("contract");
    }

    @Test
    void modeMismatchWithTheServicesPropertiesWarns() throws Exception {
        Fixtures.effectiveContract(repo);
        edit("src/test/resources/aisdlc-contract.properties", "contract.mode=on\n");
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckResult r = service("contract.tests", "report").run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(r.warnings).anyMatch(w -> w.contains("contract.mode=on") && w.contains("contract.tests is report"));
    }

    @Test
    void aChangedEffectiveContractWarns() throws Exception {
        // generated again since the state recorded it (another feature's patches, say): the file is the jar's own
        Fixtures.effectiveContract(repo);
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckResult r = service().run(PrecheckRequest.of(F).contract("orders-api", "0000")).result();
        assertThat(r.green()).isTrue();
        assertThat(r.warnings).anyMatch(w -> w.contains("effective contract changed"));
    }

    @Test
    void aHandEditedEffectiveContractIsRedAndMavenIsNotStarted() throws Exception {
        // Review finding A19: the tests would validate against a contract nobody agreed
        Fixtures.effectiveContract(repo);
        Path eff = repo.resolve("docs/aisdlc/contract/orders-api.effective.yaml");
        Files.writeString(eff, Files.readString(eff) + "x-relaxed: true\n");
        PrecheckResult r = service().run(PrecheckRequest.of(F).by("step").forAttempt("P1-T1", 1, "S-1")
                .contract("orders-api", aisdlc.core.Ids.sha256(eff))).result();
        assertThat(maven.runs()).isZero();
        assertThat(r.red()).isTrue();
        assertThat(r.counted).isTrue();
        assertThat(r.kind()).isEqualTo("effective-contract");
        assertThat(r.failure.summary).contains("edited by hand");
        assertThat(r.redOnlyForAcceptance()).isFalse();
    }

    @Test
    void aDeviationsFileThatNoLongerMatchesTheEffectiveContractIsRed() throws Exception {
        Fixtures.effectiveContract(repo);
        edit("docs/aisdlc/contract/deviations.yaml", """
                schema: 1
                contract: orders-api
                deviations:
                  order-status/D-009:
                    feature: order-status
                    status: active
                    locations: [/paths/~1v1~1orders~1search/get/responses]
                    ops:
                      - { op: add, path: "/paths/~1v1~1orders~1search/get/responses/500", value: { description: added } }
                """);
        PrecheckResult r = service().run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(maven.runs()).isZero();
        assertThat(r.red()).isTrue();
        assertThat(r.kind()).isEqualTo("effective-contract");
        assertThat(r.failure.summary).contains("deviations.yaml");
    }

    @Test
    void anEffectiveContractCheckedOutWithCrLfIsStillTheGeneratedOne() throws Exception {
        Fixtures.effectiveContract(repo);
        for (String f : List.of("orders-api.effective.yaml", "orders-api.yaml")) {
            Path p = repo.resolve("docs/aisdlc/contract/" + f);
            Files.writeString(p, Files.readString(p).replace("\n", "\r\n"));
        }
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckResult r = service().run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(r.green()).isTrue();
        assertThat(maven.runs()).isEqualTo(1);
    }

    @Test
    void withContractTestsOffNothingContractRelatedHappens() throws Exception {
        Fixtures.effectiveContract(repo);
        edit("target/aisdlc/contract-calls.jsonl", Fixtures.call("GET", "/x", 200, false, "t") + "\n");
        maven.then(0, Fixtures.LOG_GREEN, both(report("p.ATest", "a"), r -> assertThat(repo.resolve("target/aisdlc")).exists()));
        PrecheckResult r = service("contract.tests", "off").run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(r.green()).isTrue();
        assertThat(r.contract.mode).isEqualTo("off");
        assertThat(r.contract.file).isNull();
        assertThat(r.contract.calls).isZero();
        assertThat(r.contract.violations).isEmpty();
    }

    @Test
    void aMissingEffectiveContractWarnsInsteadOfFailing() {
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckResult r = service().run(PrecheckRequest.of(F).contract("orders-api", null)).result();
        assertThat(r.green()).isTrue();
        assertThat(r.warnings).anyMatch(w -> w.contains("does not exist"));
    }

    // ---- lock, observer, bad input ----

    @Test
    void aSecondRunIsRefusedWhileTheBuildLockIsHeld() {
        try (BuildLock held = BuildLock.acquire(paths.buildLock())) {
            assertThatThrownBy(() -> run(service())).isInstanceOfSatisfying(AisdlcException.class,
                    e -> assertThat(e.exitCode()).isEqualTo(3));
            assertThat(maven.runs()).isZero();
        }
    }

    @Test
    void theObserverHearsAboutARunButNotAboutAReusedResult() {
        List<String> seen = new ArrayList<>();
        RunObserver obs = new RunObserver() {
            @Override
            public void started(String kind, String id, long pid) {
                seen.add("start " + kind + " " + id + " " + pid);
            }

            @Override
            public void finished(String kind, String id) {
                seen.add("end " + kind + " " + id);
            }
        };
        maven.then(0, Fixtures.LOG_GREEN, report("p.ATest", "a"));
        PrecheckService s = service();
        s.run(PrecheckRequest.of(F).observer(obs));
        s.run(PrecheckRequest.of(F).observer(obs));
        assertThat(seen).containsExactly("start precheck PC-0001 4242", "end precheck PC-0001");
    }

    @Test
    void theLockAndThePointerAreReleasedWhenTheRunnerThrows() {
        ProcessRunner boom = req -> {
            throw new IllegalStateException("boom");
        };
        PrecheckService s = new PrecheckService(repo, Fixtures.config(repo), boom, Clock.system(), false);
        assertThatThrownBy(() -> s.run(PrecheckRequest.of(F))).isInstanceOf(IllegalStateException.class);
        assertThat(paths.buildLock()).doesNotExist();
        assertThat(paths.currentBuild()).doesNotExist();
    }

    @Test
    void aPrecheckCommandThatIsNotTheWrapperIsRefusedAndNothingRuns() {
        // Review finding A3: the command comes from config an agent could edit; anything but the wrapper is refused
        for (List<String> cmd : List.of(List.of("cmd", "/c", "echo not maven"), List.of("mvn", "verify"), List.of("./mvnw", "verify"),
                List.of("{mvnw}", "-B", "verify", "&", "calc"), List.of("{mvnw}", "-Dx=a|b"), List.of("{mvnw}", "-Dx=%PATH%"),
                List.of("{mvnw}", "verify\r\ncalc"))) {
            assertThatThrownBy(() -> service("precheck.command", cmd).run(PrecheckRequest.of(F))).as(cmd.toString())
                    .isInstanceOfSatisfying(AisdlcException.class, e -> {
                        assertThat(e.exitCode()).isEqualTo(2);
                        assertThat(e.getMessage()).contains("precheck.command").contains("{mvnw}");
                    });
        }
        assertThat(maven.runs()).isZero();
        assertThat(paths.precheckFile(F, "PC-0001")).doesNotExist();
    }

    @Test
    void badFeatureAndModeAreUsageErrors() {
        assertThatThrownBy(() -> service().run(PrecheckRequest.of("Bad Name"))).isInstanceOf(AisdlcException.class);
        assertThatThrownBy(() -> service("contract.tests", "maybe").run(PrecheckRequest.of(F))).isInstanceOf(AisdlcException.class);
    }
}
