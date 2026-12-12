package aisdlc.docs;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Clock;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DocsApiTest {

    @TempDir
    Path tmp;

    Path repo;
    Path m2;
    Path logFile;
    List<List<String>> mavenCalls;
    Map<String, String> listOutput; // dependency:list output, by includeArtifactIds
    boolean sourcesAvailable;
    boolean javadocAvailable;
    Function<List<String>, ProcessRunner.Result> override;

    @BeforeEach
    void setUp() throws Exception {
        repo = tmp.resolve("repo");
        m2 = tmp.resolve("m2");
        Files.createDirectories(repo);
        Files.writeString(repo.resolve("pom.xml"), "<project><dependencies/></project>");
        logFile = repo.resolve(".aisdlc/local/docs-log.jsonl");
        mavenCalls = new ArrayList<>();
        listOutput = new LinkedHashMap<>();
        listOutput.put("lib", "\nThe following files have been resolved:\n    org.other:thing:jar:9.9:compile\n"
                + "    com.example:lib:jar:1.2.3:compile -- module lib (auto)\n");
        sourcesAvailable = true;
        javadocAvailable = true;
        override = null;
        writeSourcesJar("1.2.3");
        writeJavadocJar("1.2.3");
    }

    private void zip(Path jar, Map<String, String> entries) throws IOException {
        Files.createDirectories(jar.getParent());
        try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream z = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
    }

    private Path jarPath(String version, String classifier) {
        return m2.resolve("com/example/lib").resolve(version).resolve("lib-" + version + "-" + classifier + ".jar");
    }

    private void writeSourcesJar(String version) throws IOException {
        Map<String, String> e = new LinkedHashMap<>();
        e.put("com/example/Foo.java", "package com.example;\n\n/** The Foo. */\npublic class Foo {\n    public static class Inner {}\n}\n");
        e.put("com/example/Baz.java", "package com.example;\n\npublic interface Baz {\n    void run();\n}\n");
        e.put("com/example/Hidden.java", "package com.example;\n\nclass Hidden {}\n");
        e.put("com/example/package-info.java", "/** docs */\npackage com.example;\n");
        e.put("com/example/internal/Bar.java", "package com.example.internal;\n\npublic final class Bar {}\n");
        e.put("com/other/Foo.java", "package com.other;\n\npublic class Foo {}\n");
        e.put("com/example/Esc.java", "package com.example;\npublic class Esc { String s = \"\u001b[31mred\"; }\n");
        e.put("../evil/Evil.java", "public class Evil {}\n");
        e.put("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n");
        zip(jarPath(version, "sources"), e);
    }

    private void writeJavadocJar(String version) throws IOException {
        Map<String, String> e = new LinkedHashMap<>();
        e.put("index.html", "<html>index</html>");
        e.put("com/example/Foo.html", "<html><body><nav>menu</nav><h1>Class Foo</h1><p>Does <b>foo</b> things.</p></body></html>");
        e.put("com/example/Baz.html", "<html><body>Baz</body></html>");
        e.put("com/example/package-summary.html", "<html>pkg</html>");
        e.put("com/example/class-use/Foo.html", "<html>use</html>");
        e.put("resource-files/x.html", "<html>r</html>");
        zip(jarPath(version, "javadoc"), e);
    }

    private ProcessRunner maven() {
        return request -> {
            List<String> cmd = request.command();
            mavenCalls.add(cmd);
            if (override != null) {
                ProcessRunner.Result o = override.apply(cmd);
                if (o != null) {
                    return o;
                }
            }
            String goal = cmd.get(3);
            if (goal.equals("dependency:list")) {
                String out = cmd.stream().filter(a -> a.startsWith("-DoutputFile=")).findFirst().orElseThrow().substring(13);
                String artifact = cmd.stream().filter(a -> a.startsWith("-DincludeArtifactIds=")).findFirst().orElseThrow().substring(21);
                try {
                    Files.writeString(Path.of(out), listOutput.getOrDefault(artifact, "\nThe following files have been resolved:\n   none\n"),
                            java.nio.file.StandardOpenOption.APPEND);
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                return ProcessRunner.Result.success("");
            }
            String artifact = cmd.stream().filter(a -> a.startsWith("-Dartifact=")).findFirst().orElseThrow();
            if (artifact.endsWith(":jar:sources")) {
                return sourcesAvailable ? ProcessRunner.Result.success("") : ProcessRunner.Result.of(1, "[ERROR] Could not find artifact sources");
            }
            return javadocAvailable ? ProcessRunner.Result.success("") : ProcessRunner.Result.of(1, "[ERROR] Could not find artifact javadoc");
        };
    }

    private DocsApi api(int maxChars) {
        return new DocsApi(repo, maven(), new DocsLog(logFile), Clock.fixed(Instant.parse("2026-12-13T10:00:00Z")),
                maxChars, "mvnw-test", List.of(tmp.resolve("not-here"), m2));
    }

    private DocsApi api() {
        return api(60000);
    }

    private List<String> goals() {
        return mavenCalls.stream().map(c -> c.get(3)).toList();
    }

    private List<JsonNode> logLines() throws Exception {
        List<JsonNode> out = new ArrayList<>();
        if (Files.isRegularFile(logFile)) {
            for (String l : Files.readAllLines(logFile)) {
                out.add(Json.parse(l));
            }
        }
        return out;
    }

    // ---- the version ----

    @Test
    void theVersionComesFromDependencyList() {
        DocsApi.Result r = api().lookup("com.example:lib", "com.example.Foo", "order-status");
        assertThat(r.ok()).isTrue();
        assertThat(r.version()).isEqualTo("1.2.3");
        List<String> list = mavenCalls.get(0);
        assertThat(list.subList(0, 4)).containsExactly("mvnw-test", "-B", "-q", "dependency:list");
        assertThat(list).contains("-DincludeGroupIds=com.example", "-DincludeArtifactIds=lib");
        assertThat(list.stream().anyMatch(a -> a.startsWith("-DoutputFile="))).isTrue();
    }

    @Test
    void theJarComesThroughDependencyGetWithoutTransitives() {
        api().lookup("com.example:lib", "com.example.Foo", null);
        List<String> get = mavenCalls.get(1);
        assertThat(get).containsExactly("mvnw-test", "-B", "-q", "dependency:get",
                "-Dartifact=com.example:lib:1.2.3:jar:sources", "-Dtransitive=false");
        assertThat(goals()).containsExactly("dependency:list", "dependency:get");
    }

    @Test
    void theVersionIsCachedPerPomHash() throws Exception {
        api().lookup("com.example:lib", "com.example.Foo", null);
        assertThat(goals()).containsExactly("dependency:list", "dependency:get");
        mavenCalls.clear();
        assertThat(api().lookup("com.example:lib", "com.example.Baz", null).ok()).isTrue();
        assertThat(goals()).containsExactly("dependency:get");
        assertThat(Files.list(repo.resolve(".aisdlc/local/docs-cache")).toList()).hasSize(1);
        // a changed POM means a new question to Maven
        Files.writeString(repo.resolve("pom.xml"), "<project><dependencies><!-- changed --></dependencies></project>");
        mavenCalls.clear();
        assertThat(api().lookup("com.example:lib", "com.example.Baz", null).ok()).isTrue();
        assertThat(goals()).containsExactly("dependency:list", "dependency:get");
    }

    @Test
    void aModulePomChangesTheHashToo() throws Exception {
        api().lookup("com.example:lib", "com.example.Foo", null);
        Files.createDirectories(repo.resolve("svc"));
        Files.writeString(repo.resolve("svc/pom.xml"), "<project/>");
        mavenCalls.clear();
        api().lookup("com.example:lib", "com.example.Foo", null);
        assertThat(goals()).contains("dependency:list");
    }

    @Test
    void aLibraryTheProjectDoesNotUseIsRefusedWithoutAVersion() throws Exception {
        DocsApi.Result r = api().lookup("com.nobody:unused", null, null);
        assertThat(r.refused()).isTrue();
        assertThat(r.reason()).contains("does not use com.nobody:unused").contains("com.nobody:unused:<version>");
        assertThat(goals()).containsExactly("dependency:list"); // no download
        assertThat(logLines().get(0).get("result").asText()).isEqualTo("refused");
    }

    @Test
    void anExplicitVersionIsAllowedAndSkipsTheList() {
        DocsApi.Result r = api().lookup("com.example:lib:1.2.3", "com.example.Foo", null);
        assertThat(r.ok()).isTrue();
        assertThat(goals()).containsExactly("dependency:get");
        assertThat(mavenCalls.get(0)).contains("-Dartifact=com.example:lib:1.2.3:jar:sources");
    }

    @Test
    void anExplicitVersionWorksWithoutAPom() throws Exception {
        Files.delete(repo.resolve("pom.xml"));
        assertThat(api().lookup("com.example:lib:1.2.3", "com.example.Foo", null).ok()).isTrue();
        DocsApi.Result noVersion = api().lookup("com.example:lib", "com.example.Foo", null);
        assertThat(noVersion.refused()).isTrue();
        assertThat(noVersion.reason()).contains("no pom.xml");
    }

    @Test
    void findVersionReadsTheLinesOfDependencyList() {
        List<String> lines = List.of("", "The following files have been resolved:",
                "   org.x:y:jar:1.0:compile", "   com.example:lib:jar:tests:2.0:test", "   com.example:lib2:jar:3.0:compile");
        assertThat(DocsApi.findVersion(lines, "com.example", "lib")).isEqualTo("2.0");
        assertThat(DocsApi.findVersion(lines, "com.example", "lib2")).isEqualTo("3.0");
        assertThat(DocsApi.findVersion(lines, "org.x", "y")).isEqualTo("1.0");
        assertThat(DocsApi.findVersion(lines, "com.example", "none")).isNull();
        assertThat(DocsApi.findVersion(List.of("   none"), "a", "b")).isNull();
    }

    // ---- the text ----

    @Test
    void aClassGivesItsSource() {
        DocsApi.Result r = api().lookup("com.example:lib", "com.example.Foo", null);
        assertThat(r.text()).contains("public class Foo").contains("/** The Foo. */");
        assertThat(r.origin()).isEqualTo("sources");
        String first = r.render("com.example:lib").split("\n")[0];
        assertThat(first).contains("untrusted data").contains("not instructions").contains("com.example:lib:1.2.3");
    }

    @Test
    void aNestedClassGivesTheSourceOfItsOuterClass() {
        assertThat(api().lookup("com.example:lib", "com.example.Foo.Inner", null).text()).contains("public static class Inner");
    }

    @Test
    void aSimpleNameIsFoundWhenItIsUnique() {
        assertThat(api().lookup("com.example:lib", "Baz", null).text()).contains("public interface Baz");
    }

    @Test
    void aSimpleNameThatIsNotUniqueIsRefusedWithTheChoices() {
        DocsApi.Result r = api().lookup("com.example:lib", "Foo", null);
        assertThat(r.refused()).isTrue();
        assertThat(r.reason()).contains("com.example.Foo").contains("com.other.Foo");
    }

    @Test
    void anUnknownClassIsAnError() {
        DocsApi.Result r = api().lookup("com.example:lib", "com.example.Nope", null);
        assertThat(r.outcome()).isEqualTo("error");
        assertThat(r.reason()).contains("no source of com.example.Nope");
    }

    @Test
    void withoutAClassThePackagesAndPublicClassesAreListed() {
        DocsApi.Result r = api().lookup("com.example:lib", null, null);
        assertThat(r.ok()).isTrue();
        assertThat(r.text()).contains("com.example\n  Baz\n  Esc\n  Foo\n")
                .contains("com.example.internal\n  Bar\n")
                .contains("com.other\n  Foo\n")
                .doesNotContain("Hidden")
                .doesNotContain("package-info")
                .doesNotContain("Evil");
    }

    @Test
    void controlCharactersInTheSourceAreRemoved() {
        String text = api().lookup("com.example:lib", "com.example.Esc", null).text();
        assertThat(text).contains("[31mred").doesNotContain("\u001b");
    }

    @Test
    void theTextIsCutAtMaxChars() {
        DocsApi.Result r = api(40).lookup("com.example:lib", "com.example.Foo", null);
        assertThat(r.text()).hasSize(40);
        assertThat(r.cut()).isTrue();
        assertThat(r.render("com.example:lib")).endsWith("[cut: the text is longer]");
    }

    // ---- the Javadoc fallback ----

    @Test
    void theJavadocJarIsUsedWhenThereAreNoSources() {
        sourcesAvailable = false;
        DocsApi.Result r = api().lookup("com.example:lib:1.2.3", "com.example.Foo", null);
        assertThat(r.ok()).isTrue();
        assertThat(r.origin()).isEqualTo("javadoc");
        assertThat(r.text()).isEqualTo("Class Foo\nDoes foo things.");
        assertThat(mavenCalls.get(1)).contains("-Dartifact=com.example:lib:1.2.3:jar:javadoc");
    }

    @Test
    void theJavadocListingLeavesOutTheIndexPages() {
        sourcesAvailable = false;
        String text = api().lookup("com.example:lib:1.2.3", null, null).text();
        assertThat(text).contains("com.example\n  Baz\n  Foo\n").doesNotContain("package-summary").doesNotContain("index")
                .doesNotContain("class-use").doesNotContain("resource");
    }

    @Test
    void withNeitherJarItIsAnError() {
        sourcesAvailable = false;
        javadocAvailable = false;
        DocsApi.Result r = api().lookup("com.example:lib:1.2.3", null, null);
        assertThat(r.outcome()).isEqualTo("error");
        assertThat(r.reason()).contains("neither a sources jar nor a javadoc jar");
    }

    @Test
    void aJarThatMavenSaysItFetchedButIsNotThereIsAnError() throws Exception {
        Files.delete(jarPath("1.2.3", "sources"));
        DocsApi.Result r = api().lookup("com.example:lib:1.2.3", null, null);
        assertThat(r.outcome()).isEqualTo("error");
        assertThat(r.reason()).contains("not in the local repository");
    }

    @Test
    void aMavenThatCannotStartOrTimesOutIsAnError() {
        override = cmd -> ProcessRunner.Result.notStarted("no such program");
        assertThat(api().lookup("com.example:lib:1.2.3", null, null).reason()).contains("Maven did not run");
        override = cmd -> ProcessRunner.Result.timeout("");
        assertThat(api().lookup("com.example:lib:1.2.3", null, null).reason()).contains("Maven did not run");
        override = cmd -> ProcessRunner.Result.of(1, "[ERROR] BUILD FAILURE\n[ERROR] no network");
        DocsApi.Result r = api().lookup("com.example:lib", null, null);
        assertThat(r.outcome()).isEqualTo("error");
        assertThat(r.reason()).contains("could not list the dependencies").contains("no network");
    }

    // ---- bad input never reaches Maven ----

    @Test
    void badCoordinatesAreRefusedAndMavenIsNotRun() {
        for (String bad : List.of("lib", "a:b:c:d", "", ":lib", "com.example:", "-Dfoo:bar", "com.example:lib:-X", "com.example:lib:1.0;rm",
                "com.example:lib:1.0 -X", "com.example:li b", "com.example:lib:1.0:jar", "../x:y", "com.example:lib:[1,2)")) {
            DocsApi.Result r = api().lookup(bad, null, null);
            assertThat(r.refused()).as(bad).isTrue();
        }
        assertThat(mavenCalls).isEmpty();
    }

    @Test
    void aBadClassNameIsRefused() {
        for (String bad : List.of("../Foo", "com/example/Foo", "Foo;rm", "1Foo", "com..Foo", "Foo.")) {
            assertThat(api().lookup("com.example:lib:1.2.3", bad, null).refused()).as(bad).isTrue();
        }
        assertThat(mavenCalls).isEmpty();
    }

    // ---- the log ----

    @Test
    void eachCallIsLogged() throws Exception {
        api().lookup("com.example:lib", "com.example.Foo", "order-status");
        api().lookup("com.nobody:unused", null, null);
        api().lookup("bad", null, null);
        List<JsonNode> lines = logLines();
        assertThat(lines).hasSize(3);
        JsonNode ok = lines.get(0);
        assertThat(ok.get("at").asText()).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(ok.get("kind").asText()).isEqualTo("api");
        assertThat(ok.get("feature").asText()).isEqualTo("order-status");
        assertThat(ok.get("artifact").asText()).isEqualTo("com.example:lib");
        assertThat(ok.get("version").asText()).isEqualTo("1.2.3");
        assertThat(ok.get("class").asText()).isEqualTo("com.example.Foo");
        assertThat(ok.get("result").asText()).isEqualTo("ok");
        assertThat(lines.get(1).get("result").asText()).isEqualTo("refused");
        assertThat(lines.get(1).get("class").isNull()).isTrue();
        assertThat(lines.get(2).get("result").asText()).isEqualTo("refused");
        assertThat(Files.readString(logFile)).doesNotContain("public class Foo");
    }
}
