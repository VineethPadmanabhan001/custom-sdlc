package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.probe.Fx;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import aisdlc.probe.Status;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Check 17: the validator project is copied into the run folder and run with a faked Maven. */
class ValidatorProbeTest {

    private static final String MVN_V = "Apache Maven 3.9.9\nMaven home: C:\\tools\\maven\nJava version: 25.0.1, vendor: Test\n";

    private static Fx fx(Path tmp) {
        Fx fx = new Fx(tmp);
        fx.writeValidatorProbe();
        return fx;
    }

    private static void maven(Fx fx, String javaOut, int resolveExit, int testExit, String report) {
        fx.runner.onArgs(ProcessRunner.Result.of(0, javaOut), "-v");
        fx.runner.onArgs(ProcessRunner.Result.of(resolveExit, resolveExit == 0 ? "" : "[ERROR] Could not resolve dependencies for project"),
                "dependency:resolve");
        fx.runner.onArgs(r -> {
            if (report != null) {
                TextFiles.write(r.workDir().resolve("target/surefire-reports/TEST-probe.core.OrderContractCoreTest.xml"), report);
            }
            return ProcessRunner.Result.of(testExit, testExit == 0 ? "" : "[ERROR] There are test failures.");
        }, "test");
    }

    private static final String GREEN = "<testsuite name=\"a\" tests=\"4\" errors=\"0\" skipped=\"0\" failures=\"0\"/>";

    @Test
    void theProbeProjectRunsInACopyThroughTheMirror(@TempDir Path tmp) {
        Fx fx = fx(tmp);
        maven(fx, MVN_V, 0, 0, GREEN);
        ProbeContext ctx = fx.ctx();

        Outcome o = new ValidatorProbe().run(ctx);

        assertThat(o.status()).as(o.evidence()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).contains("4 tests passed on JDK 25 with Spring Boot 4.0.7 and validator 2.44.9");
        Path copy = ctx.runDir().resolve("validator-probe");
        assertThat(copy.resolve("pom.xml")).exists();
        assertThat(copy.resolve("src/test/java/probe/core/OrderContractCoreTest.java")).exists();
        // the platform home is not written to
        assertThat(fx.platform.resolve("probes/validator-probe/target")).doesNotExist();
        List<ProcessRunner.Request> mvn = fx.runner.callsWith("-B");
        assertThat(mvn).hasSize(3);
        ProcessRunner.Request test = fx.runner.callsWith("test").get(0);
        assertThat(test.command()).contains("cmd.exe", "/c").contains("-B", "-q", "-ntp", "-Dswagger-request-validator.version=2.44.9");
        assertThat(test.workDir()).isEqualTo(copy);
    }

    @Test
    void theVersionsComeFromCompatibilityYaml(@TempDir Path tmp) throws Exception {
        Fx fx = fx(tmp);
        Path compat = fx.platform.resolve("compatibility.yaml");
        Files.writeString(compat, Files.readString(compat).replace("springBoot: \"4.0.7\"", "springBoot: \"4.0.9\"")
                .replace("validator: \"2.44.9\"", "validator: \"2.45.0\""));
        maven(fx, MVN_V, 0, 0, GREEN);
        ProbeContext ctx = fx.ctx();

        Outcome o = new ValidatorProbe().run(ctx);

        assertThat(o.evidence()).contains("Spring Boot 4.0.9").contains("validator 2.45.0");
        String copied = Files.readString(ctx.runDir().resolve("validator-probe/pom.xml"));
        assertThat(copied).containsPattern("spring-boot-starter-parent</artifactId>\\s*<!--[^>]*-->\\s*<version>4.0.9</version>");
        assertThat(Files.readString(fx.platform.resolve("probes/validator-probe/pom.xml"))).contains("<version>4.0.7</version>");
        assertThat(fx.runner.callsWith("test").get(0).command()).contains("-Dswagger-request-validator.version=2.45.0");
    }

    @Test
    void buildJavaHomeIsPassedToMaven(@TempDir Path tmp) throws Exception {
        Fx fx = fx(tmp);
        Path yaml = fx.platform.resolve("platform.yaml");
        Files.writeString(yaml, Files.readString(yaml).replace("javaHome: \"\"", "javaHome: \"C:/jdk25\""));
        maven(fx, MVN_V, 0, 0, GREEN);

        new ValidatorProbe().run(fx.ctx());

        assertThat(fx.runner.callsWith("-B")).allSatisfy(r -> assertThat(r.env()).containsEntry("JAVA_HOME", "C:/jdk25"));
    }

    @Test
    void mavenOnTheWrongJavaFailsBeforeTheTest(@TempDir Path tmp) {
        Fx fx = fx(tmp);
        maven(fx, MVN_V.replace("Java version: 25.0.1", "Java version: 21.0.4"), 0, 0, GREEN);

        Outcome o = new ValidatorProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("Maven runs on Java 21, the service build needs 25").contains("build.javaHome")
                .contains("The test was not run");
        assertThat(fx.runner.callsWith("test")).isEmpty();
    }

    @Test
    void aVersionTheMirrorLacksIsToldApartFromATestFailure(@TempDir Path tmp) {
        Fx fx = fx(tmp);
        maven(fx, MVN_V, 1, 0, GREEN);

        Outcome o = new ValidatorProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("could not resolve Spring Boot 4.0.7 and validator 2.44.9 through the mirror")
                .contains("Could not resolve dependencies");
        assertThat(fx.runner.callsWith("test")).isEmpty();
    }

    @Test
    void aFailingTestNamesTheFallback(@TempDir Path tmp) {
        Fx fx = fx(tmp);
        maven(fx, MVN_V, 0, 1, null);

        Outcome o = new ValidatorProbe().run(fx.ctx());

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("the probe test failed on JDK 25").contains("validator's core module");
    }

    @Test
    void aFailureInTheReportCountsEvenWhenMavenExitedZero(@TempDir Path tmp) {
        Fx fx = fx(tmp);
        maven(fx, MVN_V, 0, 0, "<testsuite tests=\"4\" errors=\"0\" skipped=\"0\" failures=\"1\"/>");

        assertThat(new ValidatorProbe().run(fx.ctx()).status()).isEqualTo(Status.FAIL);
    }

    @Test
    void withoutMavenOrTheProbeProjectItFailsWithTheReason(@TempDir Path tmp) throws Exception {
        Fx fx = fx(tmp);
        Files.delete(fx.bin.resolve("mvn.cmd"));
        assertThat(new ValidatorProbe().run(fx.ctx()).evidence()).isEqualTo("mvn is not on the PATH");

        Fx bare = new Fx(tmp.resolve("bare"));
        assertThat(new ValidatorProbe().run(bare.ctx()).evidence()).contains("no probes/validator-probe");
    }
}
