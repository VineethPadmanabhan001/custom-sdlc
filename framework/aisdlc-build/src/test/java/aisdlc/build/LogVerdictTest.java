package aisdlc.build;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** Table 9.3 of the spec, row by row, on fixture logs. */
class LogVerdictTest {

    private static LogVerdict classify(String log) {
        return LogVerdict.classify(LogScan.scanText(log), false, 30, false, List.of(), false);
    }

    @Test
    void javaHomeInvalidIsInfrastructureWrapper() {
        LogVerdict v = classify("Error: JAVA_HOME is not defined correctly.\n  We cannot execute C:\\nowhere\\bin\\java.exe\n");
        assertThat(v.result()).isEqualTo("infrastructure");
        assertThat(v.kind()).isEqualTo("wrapper");
        assertThat(classify("'java' is not recognized as an internal or external command").kind()).isEqualTo("wrapper");
        assertThat(classify("./mvnw: line 12: java: command not found").kind()).isEqualTo("wrapper");
    }

    @Test
    void dependencyProblemsAreInfrastructure() {
        for (String line : List.of(
                "[ERROR] Failed to execute goal on project svc: Could not resolve dependencies for project t:svc:jar:1",
                "[ERROR] Failed to execute goal on project svc: Could not transfer artifact org.x:y:pom:1 from/to central",
                "[FATAL] Non-resolvable parent POM for t:svc:1: Could not transfer artifact org.x:p:pom:1",
                "[ERROR] Plugin org.apache.maven.plugins:maven-surefire-plugin:3.5.4 or one of its dependencies could not be resolved",
                "[ERROR] Failed to read artifact descriptor: mirror.invalid: Unknown host mirror.invalid",
                "[ERROR] Failed to execute goal on project svc: The following artifacts could not be resolved: org.x:y:jar:1: "
                        + "Connect to mirror:8081 failed: Connection refused")) {
            LogVerdict v = classify("[INFO] --- clean:3.2.0:clean ---\n" + line + "\n");
            assertThat(v.result()).as(line).isEqualTo("infrastructure");
            assertThat(v.kind()).as(line).isEqualTo("dependency");
        }
    }

    @Test
    void dependencyProblemIsRedWhenThePomChanged() {
        LogVerdict v = LogVerdict.classify(LogScan.scanText(Fixtures.LOG_DEPENDENCY), false, 30, true, List.of(), false);
        assertThat(v.result()).isEqualTo("red");
        assertThat(v.kind()).isEqualTo("dependency");
        assertThat(v.summary()).contains("pom.xml");
    }

    @Test
    void aDependencyWordInAWarningOrTestOutputIsNotAnInfrastructureFailure() {
        String log = Fixtures.LOG_COMPILE + "[WARNING] Could not transfer metadata org.x:y/maven-metadata.xml: Connection refused\n"
                + "java.net.ConnectException: Connection refused\n";
        assertThat(classify(log).kind()).isEqualTo("compile");
    }

    /** Review finding A8: a test that fails with a network message is the test's failure, not the mirror's. */
    private static final String LOG_TEST_CONNECTION_REFUSED = String.join("\n",
            "[INFO] --- compiler:3.14.0:compile (default-compile) @ order-status ---",
            "[INFO] --- surefire:3.5.2:test (default-test) @ order-status ---",
            "[ERROR] Tests run: 3, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 1.2 s <<< FAILURE! -- in c.e.CarrierClientTest",
            "org.springframework.web.client.ResourceAccessException: I/O error on GET request: Connection refused",
            "[ERROR] Errors: ",
            "[ERROR]   CarrierClientTest.shipmentStatus:41 » ResourceAccess I/O error on GET request for "
                    + "\"http://localhost:8089/shipments/1\": Connection refused",
            "[ERROR] Tests run: 12, Failures: 0, Errors: 1, Skipped: 0",
            "[INFO] BUILD FAILURE",
            "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:3.5.2:test (default-test) on project "
                    + "order-status: There are test failures.");

    @Test
    void aFailingTestWhoseMessageNamesANetworkErrorIsRedTest() {
        List<String> failing = List.of("c.e.CarrierClientTest#shipmentStatus");
        for (String log : List.of(LOG_TEST_CONNECTION_REFUSED,
                LOG_TEST_CONNECTION_REFUSED.replace("Connection refused", "java.net.UnknownHostException: carrier.internal"))) {
            LogVerdict v = LogVerdict.classify(LogScan.scanText(log), false, 30, false, failing, false);
            assertThat(v.result()).isEqualTo("red");
            assertThat(v.kind()).isEqualTo("test");
        }
        // the network words alone, outside Maven's own resolution lines, are not a dependency problem
        assertThat(LogScan.scanText(LOG_TEST_CONNECTION_REFUSED).dependencyProblem).isFalse();
    }

    @Test
    void aCompilerErrorComesBeforeADependencyLine() {
        String log = Fixtures.LOG_COMPILE + "[ERROR] Failed to execute goal on project other: Could not resolve dependencies for "
                + "project t:other:jar:1: Could not transfer artifact org.x:y:pom:1\n";
        LogVerdict v = classify(log);
        assertThat(v.result()).isEqualTo("red");
        assertThat(v.kind()).isEqualTo("compile");
    }

    @Test
    void anHsErrLineWhileATestFailsIsTheTestsFailure() {
        String log = String.join("\n",
                "[INFO] --- compiler:3.14.0:compile (default-compile) @ order-status ---",
                "2026-12-14 WARN  c.e.Health - last crash file hs_err_pid1234.log found",
                "[ERROR] Tests run: 12, Failures: 1, Errors: 0, Skipped: 0",
                "[ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:3.5.2:test (default-test) on project "
                        + "order-status: There are test failures.");
        LogVerdict v = LogVerdict.classify(LogScan.scanText(log), false, 30, false, List.of("com.example.A#b"), false);
        assertThat(v.result()).isEqualTo("red");
        assertThat(v.kind()).isEqualTo("test");
    }

    @Test
    void aPomThisAttemptBrokeIsRedNotInfrastructure() {
        String log = String.join("\n",
                "[INFO] Scanning for projects...",
                "[ERROR] [ERROR] Some problems were encountered while processing the POMs:",
                "[FATAL] Non-parseable POM D:\\svc\\pom.xml: expected start tag name and not < @ line 61, column 8",
                "[ERROR] The build could not read 1 project -> [Help 1]");
        LogVerdict changed = LogVerdict.classify(LogScan.scanText(log), false, 30, true, List.of(), false);
        assertThat(changed.result()).isEqualTo("red");
        assertThat(changed.kind()).isEqualTo("unknown");
        assertThat(changed.summary()).contains("pom.xml");
        // the same log with the pom untouched stays infrastructure
        assertThat(LogVerdict.classify(LogScan.scanText(log), false, 30, false, List.of(), false).result()).isEqualTo("infrastructure");
        // a JVM crash or an early timeout after this attempt changed a pom.xml is the attempt's too
        String crash = "[INFO] --- surefire ---\n[ERROR] The forked VM terminated without properly saying goodbye. VM crash\n";
        assertThat(LogVerdict.classify(LogScan.scanText(crash), false, 30, true, List.of(), false).result()).isEqualTo("red");
        assertThat(LogVerdict.classify(LogScan.scanText("[INFO] Scanning for projects...\n"), true, 30, true, List.of(), false)
                .result()).isEqualTo("red");
    }

    @Test
    void jvmCrashesAreInfrastructure() {
        assertThat(classify("[INFO] --- surefire ---\n# An error report file has been saved to hs_err_pid4711.log\n").kind()).isEqualTo("jvm");
        assertThat(classify("[ERROR] The forked VM terminated without properly saying goodbye. VM crash or System.exit called?\n").kind())
                .isEqualTo("jvm");
        LogVerdict oom = classify("Exception in thread \"main\" java.lang.OutOfMemoryError: Java heap space\n");
        assertThat(oom.result()).isEqualTo("infrastructure");
        assertThat(oom.kind()).isEqualTo("jvm");
    }

    @Test
    void anOutOfMemoryErrorInsideAFailingTestIsTheTestsFailure() {
        LogVerdict v = LogVerdict.classify(LogScan.scanText("[ERROR] Tests run: 1, Failures: 0, Errors: 1\njava.lang.OutOfMemoryError\n"),
                false, 30, false, List.of("a.B#c"), false);
        assertThat(v.result()).isEqualTo("red");
        assertThat(v.kind()).isEqualTo("test");
    }

    @Test
    void compilationErrorIsRedCompile() {
        LogVerdict v = classify(Fixtures.LOG_COMPILE);
        assertThat(v.result()).isEqualTo("red");
        assertThat(v.kind()).isEqualTo("compile");
        assertThat(v.summary()).contains("A.java").contains("cannot find symbol");
        // a failed compiler goal without the banner is the same row
        assertThat(classify("[INFO] --- compiler:3.14.0:testCompile ---\n[ERROR] Failed to execute goal "
                + "org.apache.maven.plugins:maven-compiler-plugin:3.14.0:testCompile (default-testCompile) on project svc\n").kind())
                .isEqualTo("compile");
    }

    @Test
    void testFailuresAreRedTestOrContract() {
        LogVerdict v = LogVerdict.classify(LogScan.scanText(Fixtures.LOG_TEST), false, 30, false, List.of("a.B#c"), false);
        assertThat(v.result()).isEqualTo("red");
        assertThat(v.kind()).isEqualTo("test");
        assertThat(v.summary()).contains("a.B#c");
        LogVerdict c = LogVerdict.classify(LogScan.scanText(Fixtures.LOG_TEST), false, 30, false, List.of("a.B#c"), true);
        assertThat(c.kind()).isEqualTo("contract");
        // with no report found, the log lines alone still say test
        assertThat(classify(Fixtures.LOG_TEST).kind()).isEqualTo("test");
    }

    @Test
    void timeoutBeforeAnyCompilerLineIsInfrastructure() {
        LogVerdict v = LogVerdict.classify(LogScan.scanText("[INFO] Scanning for projects...\n[INFO] --- clean:3.2.0:clean ---\n"),
                true, 30, false, List.of(), false);
        assertThat(v.result()).isEqualTo("infrastructure");
        assertThat(v.kind()).isEqualTo("timeout");
    }

    @Test
    void timeoutAfterTheCompilerLineIsRed() {
        LogVerdict v = LogVerdict.classify(LogScan.scanText("[INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---\n"
                + "[INFO] --- surefire:3.5.4:test ---\n"), true, 30, false, List.of(), false);
        assertThat(v.result()).isEqualTo("red");
        assertThat(v.kind()).isEqualTo("timeout");
        assertThat(v.summary()).contains("30 minutes");
    }

    @Test
    void otherFailuresDependOnWhetherCompilingStarted() {
        LogVerdict before = classify("[INFO] --- clean:3.2.0:clean ---\n[ERROR] Failed to execute goal clean: cannot delete target\n");
        assertThat(before.result()).isEqualTo("infrastructure");
        assertThat(before.kind()).isEqualTo("unknown");
        LogVerdict after = classify("[INFO] --- maven-compiler-plugin:3.11.0:compile (default-compile) @ svc ---\n"
                + "[INFO] --- jar:3.4.2:jar ---\n[ERROR] Failed to execute goal jar: something odd\n");
        assertThat(after.result()).isEqualTo("red");
        assertThat(after.kind()).isEqualTo("unknown");
    }

    @Test
    void scanKeepsErrorLinesWithoutMavensHelpAndCapsThem() {
        StringBuilder b = new StringBuilder("[INFO] --- compiler:3.14.0:compile ---\n");
        for (int i = 0; i < 120; i++) {
            b.append("[ERROR] problem ").append(i).append('\n');
        }
        b.append("[ERROR] -> [Help 1]\n[ERROR] To see the full stack trace of the errors, re-run Maven with the -e switch.\n");
        LogScan scan = LogScan.scanText(b.toString());
        assertThat(scan.errorLines).hasSize(LogScan.MAX_ERROR_LINES);
        assertThat(scan.excerpt().split("\n")).hasSize(80);
        assertThat(scan.excerpt()).doesNotContain("Help 1");
    }
}
