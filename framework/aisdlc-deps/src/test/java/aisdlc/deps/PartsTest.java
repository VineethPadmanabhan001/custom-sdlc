package aisdlc.deps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.ProcessRunner;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP60: the POM reader, the tree parser and the Maven helpers on their own. */
class PartsTest {

    // ---- Pom ----

    @Test
    void aPomGivesItsCoordinatesParentPropertiesAndImportedBomsOnly() {
        Pom p = Pom.parse("""
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <parent><groupId>com.acme</groupId><artifactId>acme-parent</artifactId><version>7</version></parent>
                  <artifactId>lib</artifactId>
                  <properties><a>1</a><b>${a}.2</b></properties>
                  <dependencyManagement><dependencies>
                    <dependency><groupId>com.acme</groupId><artifactId>bom</artifactId><version>${b}</version><type>pom</type><scope>import</scope></dependency>
                    <dependency><groupId>com.acme</groupId><artifactId>plain</artifactId><version>9</version></dependency>
                  </dependencies></dependencyManagement>
                  <dependencies>
                    <dependency><groupId>com.acme</groupId><artifactId>used</artifactId><version>1</version><scope>import</scope></dependency>
                  </dependencies>
                </project>
                """.getBytes(StandardCharsets.UTF_8));

        assertThat(p.coords()).isEqualTo(new Coords("com.acme", "lib", "7")); // group and version from the parent
        assertThat(p.parent()).isEqualTo(new Coords("com.acme", "acme-parent", "7"));
        assertThat(p.properties()).containsExactly(Map.entry("a", "1"), Map.entry("b", "${a}.2"));
        assertThat(p.imports()).containsExactly(new Coords("com.acme", "bom", "${b}"));
        assertThat(Pom.resolve("${b}", List.of(p.properties(), p.builtIns()))).isEqualTo("1.2");
        assertThat(Pom.resolve("${project.version}-x", List.of(p.properties(), p.builtIns()))).isEqualTo("7-x");
        assertThat(Pom.resolve("${project.parent.artifactId}", List.of(p.builtIns()))).isEqualTo("acme-parent");
        assertThat(Pom.resolve("${nope}", List.of(p.properties()))).isNull();
        assertThat(Pom.resolve("${loop}", List.of(Map.of("loop", "${loop}")))).isNull();
        assertThat(Pom.resolve("3.0", List.of())).isEqualTo("3.0");
        assertThat(Pom.resolve(null, List.of())).isNull();
    }

    @Test
    void theNearestPomOfTheChainWinsForAProperty() {
        List<Map<String, String>> chain = List.of(Map.of("v", "child"), Map.of("v", "parent", "w", "parent-only"));
        assertThat(Pom.resolve("${v}/${w}", chain)).isEqualTo("child/parent-only");
    }

    @Test
    void aPomWithADoctypeOrAnExternalEntityIsRefused(@TempDir Path tmp) throws Exception {
        java.nio.file.Files.writeString(tmp.resolve("secret.txt"), "secret");
        String xxe = "<?xml version=\"1.0\"?><!DOCTYPE project [<!ENTITY x SYSTEM \"" + tmp.resolve("secret.txt").toUri()
                + "\">]><project><artifactId>&x;</artifactId></project>";
        assertThatThrownBy(() -> Pom.parse(xxe.getBytes(StandardCharsets.UTF_8))).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("the POM is not well-formed XML");
        assertThatThrownBy(() -> Pom.parse("<settings/>".getBytes(StandardCharsets.UTF_8))).hasMessage("the file is not a POM (no <project>)");
        assertThatThrownBy(() -> Pom.read(tmp.resolve("none.pom"))).hasMessageStartingWith("the POM cannot be read");
    }

    // ---- DependencyTree ----

    @Test
    void theTreeGivesEachLineItsDepthScopeClassifierAndWhatItHangsFrom() {
        DependencyTree.Tree t = DependencyTree.parse(List.of(
                "com.acme.svc:svc-api:jar:1.0",
                "\\- com.acme.lib:a:jar:1.0:compile",
                "com.acme.svc:svc-impl:jar:1.0",
                "+- com.acme.svc:svc-api:jar:1.0:compile",
                "|  \\- com.acme.lib:a:jar:1.0:compile",
                "+- com.acme.lib:b:jar:tests:2.0:test (optional)",
                "|  +- org.x:y:jar:1:runtime",
                "|  |  \\- com.acme.lib:deep:jar:4:runtime",
                "|  \\- com.acme.lib:c:pom:3:compile",
                "\\- com.acme.lib:d:jar:5:provided",
                "",
                "[INFO] not a tree line: ignored",
                "      \\- com.acme.lib:orphan:jar:1:compile"));

        assertThat(t.modules()).extracting(DependencyTree.Node::artifactId).containsExactly("svc-api", "svc-impl");
        assertThat(t.nodes()).extracting(n -> n.artifactId() + " " + n.depth() + " " + n.scope() + " " + n.classifier() + " " + n.type()
                + " via " + n.via()).containsExactly(
                "a 1 compile null jar via com.acme.svc:svc-api",
                "svc-api 1 compile null jar via com.acme.svc:svc-impl",
                "a 2 compile null jar via com.acme.svc:svc-api",
                "b 1 test tests jar via com.acme.svc:svc-impl",
                "y 2 runtime null jar via com.acme.lib:b",
                "deep 3 runtime null jar via org.x:y",
                "c 2 compile null pom via com.acme.lib:b",
                "d 1 provided null jar via com.acme.svc:svc-impl");
        assertThat(t.ok()).isTrue();
    }

    // ---- Maven ----

    @Test
    void mvnVersionNamesTheJdkAndItsJavap(@TempDir Path tmp) throws Exception {
        Path jdk = tmp.resolve("jdk-25");
        aisdlc.core.TextFiles.write(jdk.resolve("bin").resolve("javap.exe"), "");
        Maven.Jdk found = Maven.readJdk(ProcessRunner.Result.success("Apache Maven 3.9.9\r\nJava version: 25.0.1, vendor: Oracle"
                + " Corporation, runtime: " + jdk + "\r\nDefault locale: en_US\r\n"));
        assertThat(found.mavenRan()).isTrue();
        assertThat(found.javaVersion()).isEqualTo("25.0.1");
        assertThat(found.runtime()).isEqualTo(jdk);
        assertThat(found.javap()).isEqualTo(jdk.resolve("bin").resolve("javap.exe"));
        assertThat(found.problem()).isNull();

        // a Java 8 runtime is the jre folder inside the JDK
        Path jdk8 = tmp.resolve("jdk1.8");
        aisdlc.core.TextFiles.write(jdk8.resolve("bin").resolve("javap"), "");
        assertThat(Maven.readJdk(ProcessRunner.Result.success("Java version: 1.8.0_402, vendor: X, runtime: " + jdk8.resolve("jre")))
                .javap()).isEqualTo(jdk8.resolve("bin").resolve("javap"));

        Maven.Jdk jre = Maven.readJdk(ProcessRunner.Result.success("Java version: 17, vendor: X, runtime: " + tmp.resolve("jre17")));
        assertThat(jre.javap()).isNull();
        assertThat(jre.problem()).isEqualTo("the JDK Maven runs on has no javap");
        assertThat(Maven.readJdk(ProcessRunner.Result.success("Apache Maven 3.9.9")).problem()).isEqualTo("`mvn -v` names no Java runtime");
        assertThat(Maven.readJdk(ProcessRunner.Result.notStarted("no mvn")).mavenRan()).isFalse();
    }

    @Test
    void aFailedRunIsDescribedByItsExitAndFirstErrorLine() {
        assertThat(Maven.describe(ProcessRunner.Result.of(1, "[INFO] x\n[ERROR] Could not find artifact a:b:pom:1\n[ERROR] -> [Help 1]")))
                .isEqualTo("exit 1: Could not find artifact a:b:pom:1");
        assertThat(Maven.describe(ProcessRunner.Result.of(1, ""))).isEqualTo("exit 1");
        assertThat(Maven.describe(ProcessRunner.Result.timeout(""))).isEqualTo("Maven did not finish in time");
        assertThat(Maven.describe(ProcessRunner.Result.notStarted("boom"))).isEqualTo("Maven could not be started: boom");
        assertThat(Maven.describe(ProcessRunner.Result.of(1, "[ERROR] " + "x".repeat(400)))).hasSize(200);
    }

    @Test
    void aWrapperScriptIsNotGivenAnArgumentTheShellWouldActOn(@TempDir Path tmp) {
        List<List<String>> calls = new ArrayList<>();
        ProcessRunner r = req -> {
            calls.add(req.command());
            return ProcessRunner.Result.success("");
        };
        Maven cmd = new Maven(tmp, r, tmp.resolve("mvnw.cmd").toString(), List.of(tmp), "C:\\jdk25");
        assertThat(cmd.get(new Coords("a", "b", "1"), null, "pom", tmp).ok()).isTrue();
        assertThat(cmd.run(List.of("-DoutputFile=C:\\R&D\\x.txt"), tmp, Maven.GET_TIMEOUT).notStarted()).isTrue();
        assertThat(calls).hasSize(1);
        assertThat(calls.get(0)).containsExactly(tmp.resolve("mvnw.cmd").toString(), "-B", "-q", "dependency:get", "-Dartifact=a:b:1:pom",
                "-Dtransitive=false");
        // a plain mvn (not a script) gets it, as ProcessBuilder passes it as one argument
        Maven plain = new Maven(tmp, r, "mvn", List.of(tmp), null);
        assertThat(plain.run(List.of("-DoutputFile=C:\\R&D\\x.txt"), tmp, Maven.GET_TIMEOUT).ok()).isTrue();
    }

    @Test
    void buildJavaHomeBecomesJavaHomeForMaven(@TempDir Path tmp) {
        List<ProcessRunner.Request> calls = new ArrayList<>();
        Maven m = new Maven(tmp, req -> {
            calls.add(req);
            return ProcessRunner.Result.success("");
        }, "mvn", List.of(tmp), "C:\\jdk25");
        m.run(List.of("-v"), tmp, Maven.VERSION_TIMEOUT);
        assertThat(calls.get(0).env()).containsEntry("JAVA_HOME", "C:\\jdk25");
        new Maven(tmp, req -> {
            calls.add(req);
            return ProcessRunner.Result.success("");
        }, "mvn", List.of(tmp), " ").run(List.of("-v"), tmp, Maven.VERSION_TIMEOUT);
        assertThat(calls.get(1).env()).doesNotContainKey("JAVA_HOME");
    }

    @Test
    void coordinatesThatAreNotPlainAreNeitherAFolderNorAnArgument() {
        assertThat(new Coords("com.acme", "a", "1.0+b").plain()).isTrue();
        assertThat(new Coords("com.acme", "a", "${v}").plain()).isFalse();
        assertThat(new Coords("com.acme", "..", "1").plain()).isFalse();
        assertThat(new Coords("com.acme", "a", "1&calc").plain()).isFalse();
        assertThat(new Coords("com/acme", "a", "1").plain()).isFalse();
        assertThat(new Coords("com.acme", "a", "1.0-SNAPSHOT").snapshot()).isTrue();
    }
}
