package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.probe.FakeRunner;
import aisdlc.probe.Fx;
import aisdlc.probe.Outcome;
import aisdlc.probe.Probe;
import aisdlc.probe.Status;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Check 19 (WP61; slice 2 spec 9.5): an internal POM through the mirror, a sources jar, javap; {@code deps.api} picked
 * from them. A fake Maven answers; the internal group carries the fixture's company name, so a coordinate in the
 * evidence would show.
 */
class DepsProbeTest {

    static final String GROUP = "com." + Fx.COMPANY;
    static final String LEAK = "Could not find artifact in mirror (https://" + Fx.MIRROR_HOST + "/repository/" + Fx.USER + ")";

    @TempDir
    Path tmp;

    Fx fx;
    Path jdk;
    String tree;

    @BeforeEach
    void setUp() throws IOException {
        fx = new Fx(tmp);
        Files.createDirectories(fx.work.resolve(".git"));
        TextFiles.write(fx.work.resolve(".aisdlc").resolve("config.yaml"), "deps:\n  internalGroups: [\"" + GROUP + ".\"]\n");
        servicePom(GROUP, "7");
        jdk = tmp.resolve("jdk-25");
        TextFiles.write(jdk.resolve("bin").resolve("javap.exe"), "");
        tree = String.join("\n", "com.svc:orders:jar:1.0",
                "+- " + GROUP + ".lib:alpha:jar:2.1.0:compile",
                "|  \\- " + GROUP + ".lib:beta:jar:1.4.0:compile",
                "+- org.slf4j:slf4j-api:jar:2.0.9:compile",
                "+- " + GROUP + ".lib:gamma:jar:3.0.0:test",
                "+- " + GROUP + ".lib:delta:jar:tests:1.0:test",
                "\\- " + GROUP + ".lib:epsilon:jar:5.0:runtime") + "\n";
        FakeRunner r = fx.runner;
        r.on(c -> c.contains("-v") && !c.contains("-version"), ProcessRunner.Result.of(0, "Apache Maven 3.9.9\nJava version: 25.0.1,"
                + " vendor: Oracle Corporation, runtime: " + jdk + "\n"));
        r.on(c -> c.contains("dependency:tree"), req -> {
            String out = req.command().stream().filter(a -> a.startsWith("-DoutputFile=")).findFirst().orElseThrow().substring(13);
            try {
                Files.writeString(Path.of(out), tree);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return ProcessRunner.Result.of(0, "");
        });
        r.on(c -> c.contains("dependency:get"), ProcessRunner.Result.of(0, ""));
        r.on(c -> c.contains("-version"), ProcessRunner.Result.of(0, "javap 25.0.1"));
    }

    private void servicePom(String parentGroup, String parentVersion) {
        TextFiles.write(fx.work.resolve("pom.xml"), "<project><parent><groupId>" + parentGroup + "</groupId><artifactId>"
                + Fx.COMPANY + "-parent</artifactId><version>" + parentVersion + "</version></parent><groupId>com.svc</groupId>"
                + "<artifactId>orders</artifactId><version>1.0</version><properties><p.v>7</p.v></properties></project>");
    }

    private void sources(boolean available) {
        fx.runner.on(c -> c.contains("dependency:get") && c.stream().anyMatch(a -> a.endsWith(":jar:sources")),
                available ? ProcessRunner.Result.of(0, "") : ProcessRunner.Result.of(1, "[ERROR] " + LEAK));
    }

    private void poms(boolean available) {
        fx.runner.on(c -> c.contains("dependency:get") && c.stream().anyMatch(a -> a.endsWith(":pom")),
                available ? ProcessRunner.Result.of(0, "") : ProcessRunner.Result.of(1, "[ERROR] " + LEAK));
    }

    private Outcome run() {
        return new DepsProbe().run(fx.ctx());
    }

    private List<String> artifacts(String suffix) {
        return fx.runner.callsWith("dependency:get").stream()
                .map(c -> c.command().stream().filter(a -> a.startsWith("-Dartifact=")).findFirst().orElseThrow().substring(11))
                .filter(a -> a.endsWith(suffix)).toList();
    }

    private static void noNames(Outcome o) {
        assertThat(o.evidence()).doesNotContainIgnoringCase(Fx.COMPANY).doesNotContainIgnoringCase(Fx.MIRROR_HOST)
                .doesNotContainIgnoringCase(Fx.USER).doesNotContainIgnoringCase(Fx.HOST).doesNotContain("http")
                .doesNotContain("alpha").doesNotContain("beta");
    }

    @Test
    void theMirrorServingPomsAndSourcesPicksSources() {
        sources(true);

        Outcome o = run();

        assertThat(o.status()).as(o.evidence()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(java.util.Map.entry("deps.api", "sources"));
        assertThat(o.evidence()).isEqualTo("the mirror serves the service's parent POM and a sources jar of an internal library;"
                + " javap is in the JDK Maven runs on (Java 25.0.1). The map reads sources.");
        assertThat(artifacts(":pom")).containsExactly(GROUP + ":" + Fx.COMPANY + "-parent:7:pom");
        assertThat(artifacts(":jar:sources")).containsExactly(GROUP + ".lib:alpha:2.1.0:jar:sources");
        assertThat(fx.runner.callsWith("dependency:get")).allSatisfy(c -> assertThat(c.command()).contains("-Dtransitive=false"));
        // Maven runs in the service's repo; the tree's file goes to the run folder only
        assertThat(fx.runner.callsWith("dependency:tree")).allSatisfy(c -> assertThat(c.workDir()).isEqualTo(fx.work.toAbsolutePath()));
        assertThat(Fx.files(fx.work)).containsExactlyInAnyOrder(".aisdlc/config.yaml", "pom.xml");
        noNames(o);
    }

    @Test
    void noSourcesJarButJavapPicksSignaturesAfterTryingThreeLibraries() {
        sources(false);

        Outcome o = run();

        assertThat(o.status()).as(o.evidence()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(java.util.Map.entry("deps.api", "signatures"));
        assertThat(o.evidence()).isEqualTo("the mirror serves the service's parent POM but no sources jar for the 3 internal libraries"
                + " tried; javap is in the JDK Maven runs on (Java 25.0.1). The map lists the signatures of the binary jars.");
        // libraries only: the test-jar with a classifier is not one; nothing outside the group
        assertThat(artifacts(":jar:sources")).containsExactly(GROUP + ".lib:alpha:2.1.0:jar:sources", GROUP + ".lib:beta:1.4.0:jar:sources",
                GROUP + ".lib:gamma:3.0.0:jar:sources");
        assertThat(fx.runner.callsWith("-version")).hasSize(1);
        noNames(o);
    }

    @Test
    void sourcesWithoutJavapStillPickSourcesAndSayWhatIsLost() {
        sources(true);
        jdk = tmp.resolve("jre-17"); // no javap there
        fx.runner.on(c -> c.contains("-v") && !c.contains("-version"), ProcessRunner.Result.of(0,
                "Java version: 17.0.2, vendor: X, runtime: " + jdk + "\n"));

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsEntry("deps.api", "sources");
        assertThat(o.evidence()).contains("the JDK Maven runs on (Java 17.0.2) has no javap (a library without sources will list no API)");
        assertThat(fx.runner.callsWith("-version")).isEmpty();
    }

    @Test
    void neitherPathRecordsNothingAndFails() {
        sources(false);
        fx.runner.on(c -> c.contains("-version"), ProcessRunner.Result.of(1, "Error: could not open " + Fx.USER));

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("no sources jar for the 3 internal libraries tried, and the javap of the JDK Maven runs on"
                + " (Java 25.0.1) did not run: neither path of the map works").contains("Set build.javaHome to a JDK");
        noNames(o);
    }

    @Test
    void aMirrorThatDoesNotServeTheInternalPomRecordsNothingAndFails() {
        poms(false);
        sources(true);

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).startsWith("the mirror did not serve the service's parent POM through Maven (exit 1);"
                + " the dependency tree has 5 internal artifacts; javap is in the JDK Maven runs on (Java 25.0.1).");
        assertThat(artifacts(":jar:sources")).isEmpty();
        noNames(o);
    }

    @Test
    void withAnExternalParentTheFirstInternalArtifactOfTheTreeIsAskedFor() {
        servicePom("org.springframework.boot", "4.0.7");
        sources(true);

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.evidence()).startsWith("the mirror serves the POM of the first internal artifact of the tree");
        assertThat(artifacts(":pom")).containsExactly(GROUP + ".lib:alpha:2.1.0:pom");
    }

    @Test
    void noInternalLibraryInTheTreeLeavesTheSettingAsItIs() {
        tree = "com.svc:orders:jar:1.0\n\\- org.slf4j:slf4j-api:jar:2.0.9:compile\n";

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("no sources jar was tried").contains("deps.api is left as it is (auto tries the sources,"
                + " then the signatures)");
    }

    @Test
    void neitherAnInternalParentNorAnInternalArtifactFailsAndPointsAtThePrefixes() {
        servicePom("org.springframework.boot", "4.0.7");
        tree = "com.svc:orders:jar:1.0\n\\- org.slf4j:slf4j-api:jar:2.0.9:compile\n";

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).contains("no internal POM to ask for").contains("Check the prefixes in deps.internalGroups");
        assertThat(fx.runner.callsWith("dependency:get")).isEmpty();
    }

    @Test
    void aTreeThatDoesNotResolveFailsWithoutCopyingMavensText() {
        fx.runner.on(c -> c.contains("dependency:tree"), ProcessRunner.Result.of(1, "[ERROR] " + LEAK));

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).isEqualTo("the mirror serves the service's parent POM, but Maven could not resolve the service's"
                + " dependency tree (exit 1), so no library was tried for sources; javap is in the JDK Maven runs on (Java 25.0.1)."
                + " deps.api is left as it is; the map cannot be built until the tree resolves.");
        noNames(o);
    }

    @Test
    void mavenThatDoesNotRunFailsAtOnce() {
        fx.runner.on(c -> c.contains("-v") && !c.contains("-version"), ProcessRunner.Result.notStarted("no such file " + Fx.USER));

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.evidence()).startsWith("Maven did not answer `mvn -v` in the service's repo");
        assertThat(fx.runner.calls).hasSize(1);
        noNames(o);
    }

    @Test
    void withoutInternalGroupsItIsNotConfiguredAndRunsNothing() {
        TextFiles.write(fx.work.resolve(".aisdlc").resolve("config.yaml"), "deps:\n  internalGroups: []\n");

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.SKIPPED);
        assertThat(o.evidence()).startsWith("not configured: deps.internalGroups is empty").endsWith("nothing was changed");
        assertThat(o.settings()).isEmpty();
        assertThat(fx.runner.calls).isEmpty();
    }

    @Test
    void outsideAServiceRepoItIsSkipped() throws IOException {
        Files.delete(fx.work.resolve("pom.xml"));

        Outcome o = run();

        assertThat(o.status()).isEqualTo(Status.SKIPPED);
        assertThat(o.evidence()).startsWith("no service POM: run doctor --probe in a Maven service's repo");
        assertThat(fx.runner.calls).isEmpty();
    }

    @Test
    void theRunnerWritesTheChoiceToThePlatformLocalFileAndAFailedRunLaterKeepsIt() throws Exception {
        sources(false);
        List<Probe> only19 = Checks.all().stream().filter(p -> p.id().equals("19")).toList();

        int exit = fx.runner(only19, fx.options(false, null)).run();

        assertThat(exit).isZero();
        assertThat(Config.load(fx.work, fx.env().locations()).getString("deps.api")).isEqualTo("signatures");
        JsonNode check = Json.readTree(fx.runFolder().resolve("results.json")).get("checks").get(0);
        assertThat(check.get("settings").get("deps.api").asText()).isEqualTo("signatures");
        String yaml = Files.readString(fx.userHome().platformLocalYaml());
        assertThat(yaml).contains("api: signatures").doesNotContainIgnoringCase(Fx.COMPANY).doesNotContainIgnoringCase(Fx.USER);
        assertThat(fx.said()).contains("... check 19: Maven resolves the service's dependency tree");

        // a later run where the mirror fails records nothing: the earlier choice stays
        poms(false);
        int again = fx.runner(only19, fx.options(false, null)).run();
        assertThat(again).isEqualTo(1);
        assertThat(Config.load(fx.work, fx.env().locations()).getString("deps.api")).isEqualTo("signatures");
    }
}
