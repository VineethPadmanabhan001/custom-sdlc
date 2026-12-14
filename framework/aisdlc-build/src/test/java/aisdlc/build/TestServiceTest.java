package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TestServiceTest {

    static final String F = Fixtures.FEATURE;

    @TempDir
    static Path shared;

    static Fixtures.SharedRepo sr;
    Path repo;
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
        paths = new Paths(repo);
        maven = new Fixtures.FakeMaven();
    }

    private TestService service(Object... config) {
        return new TestService(repo, Fixtures.config(repo, config), maven, Clock.system(), false);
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

    @Test
    void theSelectorGoesIntoTheDtestArgumentAndTheRunIsRecorded() {
        maven.then(0, "[INFO] Tests run: 2\n[INFO] BUILD SUCCESS\n", report("p.OrderTest", "a", "b"));
        TestRunResult r = service().run(TestRequest.of(F).selector("OrderTest#a").context("P1-T2", "S-1"));
        List<String> cmd = maven.last().command();
        assertThat(cmd).contains("-Dtest=OrderTest#a", "-Dsurefire.failIfNoSpecifiedTests=false", "test");
        assertThat(r.id).isEqualTo("T-0001");
        assertThat(r.green()).isTrue();
        assertThat(r.selector).isEqualTo("OrderTest#a");
        assertThat(r.work).isEqualTo("P1-T2");
        assertThat(r.step).isEqualTo("S-1");
        assertThat(r.branch).isEqualTo("main");
        assertThat(r.treeHash).hasSize(40);
        assertThat(r.tests).extracting(t -> t.id + "=" + t.status).containsExactly("p.OrderTest#a=passed", "p.OrderTest#b=passed");
        assertThat(r.log).isEqualTo(".aisdlc/local/logs/order-status/T-0001.log");
        assertThat(maven.last().timeout().toMinutes()).isEqualTo(15);
        assertThat(Json.read(paths.testRunFile(F, "T-0001"), TestRunResult.class).selector).isEqualTo("OrderTest#a");
        assertThat(paths.currentBuild()).doesNotExist();
        assertThat(paths.buildLock()).doesNotExist();
    }

    @Test
    void withNoSelectorTheDtestArgumentIsLeftOut() {
        maven.then(0, "[INFO] BUILD SUCCESS\n", report("p.OrderTest", "a"));
        TestRunResult r = service().run(TestRequest.of(F));
        assertThat(maven.last().command()).noneMatch(a -> a.startsWith("-Dtest"));
        assertThat(maven.last().command()).contains("-Dsurefire.failIfNoSpecifiedTests=false");
        assertThat(r.selector).isNull();
        assertThat(r.warning).isNull();
    }

    @Test
    void aSelectorThatRanNoTestIsRedNotGreen() {
        // Review finding A22: a proving test that no longer runs must not resolve a finding
        maven.then(0, "[INFO] BUILD SUCCESS\n");
        TestRunResult r = service().run(TestRequest.of(F).selector("NoSuchTest"));
        assertThat(r.green()).isFalse();
        assertThat(r.red()).isTrue();
        assertThat(r.failure.kind).isEqualTo("no-tests");
        assertThat(r.failure.summary).contains("no test ran").contains("NoSuchTest");
        // a selector whose only test is skipped ran no test either
        maven.then(0, "[INFO] BUILD SUCCESS\n", report("p.OrderTest", "a:skipped"));
        TestRunResult skipped = service().run(TestRequest.of(F).selector("OrderTest#a"));
        assertThat(skipped.green()).isFalse();
        assertThat(skipped.failure.kind).isEqualTo("no-tests");
    }

    @Test
    void withNoSelectorANoTestRunStaysGreen() {
        // all unit tests of a service that has none yet: nothing was chosen, so nothing is missing
        maven.then(0, "[INFO] BUILD SUCCESS\n");
        assertThat(service().run(TestRequest.of(F)).green()).isTrue();
    }

    @Test
    void aTestCommandThatIsNotTheWrapperIsRefusedAndNothingRuns() {
        // Review finding A3
        for (List<String> cmd : List.of(List.of("powershell", "-c", "exit 0"), List.of("{mvnw}", "test", "-Dtest={selector}", "&&", "calc"))) {
            assertThatThrownBy(() -> service("test.command", cmd).run(TestRequest.of(F).selector("OrderTest"))).as(cmd.toString())
                    .isInstanceOfSatisfying(AisdlcException.class, e -> {
                        assertThat(e.exitCode()).isEqualTo(2);
                        assertThat(e.getMessage()).contains("test.command").contains("{mvnw}");
                    });
        }
        assertThat(maven.runs()).isZero();
    }

    @Test
    void failingTestsAreRedWithMessages() {
        maven.then(1, Fixtures.LOG_TEST, report("p.OrderTest", "a", "b:failure:expected 200 but was 404"));
        TestRunResult r = service().run(TestRequest.of(F));
        assertThat(r.red()).isTrue();
        assertThat(r.failure.kind).isEqualTo("test");
        assertThat(r.tests).extracting(t -> t.id + "=" + t.status).containsExactly("p.OrderTest#a=passed", "p.OrderTest#b=failed");
        assertThat(r.tests.get(1).message).isEqualTo("expected 200 but was 404");
    }

    @Test
    void infrastructureFailuresAreToldApartHere() throws Exception {
        maven.then(1, Fixtures.LOG_DEPENDENCY);
        TestRunResult r = service().run(TestRequest.of(F));
        assertThat(r.infrastructure()).isTrue();
        assertThat(r.failure.kind).isEqualTo("dependency");
        maven.then(1, Fixtures.LOG_COMPILE);
        assertThat(service().run(TestRequest.of(F)).failure.kind).isEqualTo("compile");
        maven.thenTimeout("[INFO] --- compiler:3.14.0:compile ---\n");
        TestRunResult t = service("test.timeoutMinutes", 2).run(TestRequest.of(F));
        assertThat(t.red()).isTrue();
        assertThat(t.failure.kind).isEqualTo("timeout");
        assertThat(maven.last().timeout().toMinutes()).isEqualTo(2);
        assertThat(t.id).isEqualTo("T-0003");
    }

    @Test
    void noWrapperIsInfrastructure() throws Exception {
        java.nio.file.Files.delete(repo.resolve("mvnw"));
        TestRunResult r = service().run(TestRequest.of(F));
        assertThat(r.infrastructure()).isTrue();
        assertThat(r.failure.summary).contains("mvn wrapper:wrapper");
        assertThat(maven.runs()).isZero();
    }

    @Test
    void expectFailOnAGreenRunWarnsThatTheTestProbablyTestsNothing() {
        maven.then(0, "[INFO] BUILD SUCCESS\n", report("p.OrderTest", "a"));
        TestRunResult r = service().run(TestRequest.of(F).selector("OrderTest").expectFail(true));
        assertThat(r.green()).isTrue();
        assertThat(r.expectFail).isTrue();
        assertThat(r.warning).contains("probably does not test the change");
    }

    @Test
    void aSelectorWithShellCharactersIsRefusedAndNothingRuns() {
        for (String bad : List.of("A & calc", "A|B", "A>out", "\"A\"", "A%PATH%", "A^B", "A;B", "A B")) {
            assertThatThrownBy(() -> service().run(TestRequest.of(F).selector(bad))).as(bad)
                    .isInstanceOfSatisfying(AisdlcException.class, e -> assertThat(e.exitCode()).isEqualTo(2));
        }
        assertThat(maven.runs()).isZero();
        assertThat(MavenBuild.requireSelector("a.B*Test#m*,C")).isEqualTo("a.B*Test#m*,C");
        assertThat(MavenBuild.requireSelector("  ")).isNull();
    }

    @Test
    void aTestRunIsRefusedWhileAnotherBuildHoldsTheLock() {
        try (BuildLock held = BuildLock.acquire(paths.buildLock())) {
            assertThatThrownBy(() -> service().run(TestRequest.of(F))).isInstanceOfSatisfying(AisdlcException.class,
                    e -> assertThat(e.exitCode()).isEqualTo(3));
        }
    }

    @Test
    void idsCountUpAndOldReportsAreNotRead() throws Exception {
        Fixtures.report(repo, "", "p.OldTest", "stale");
        java.nio.file.Files.setLastModifiedTime(repo.resolve("target/surefire-reports/TEST-p.OldTest.xml"),
                java.nio.file.attribute.FileTime.from(java.time.Instant.parse("2020-01-01T00:00:00Z")));
        maven.then(0, "ok\n", report("p.NewTest", "fresh")).then(0, "ok\n", report("p.NewTest", "fresh"));
        TestRunResult first = service().run(TestRequest.of(F));
        assertThat(first.tests).extracting(t -> t.id).containsExactly("p.NewTest#fresh");
        assertThat(service().run(TestRequest.of(F)).id).isEqualTo("T-0002");
    }
}
