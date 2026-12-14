package aisdlc.deps.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** WP60: {@code aisdlc deps map|show|find} (slice 2 spec 9.2), with a fake Maven and a temp user home. */
class DepsCommandTest {

    @TempDir
    Path tmp;

    Path repo;
    Path mirror;
    Path local;
    UserHome home;
    List<String> groups;
    StringWriter out;
    StringWriter err;
    List<List<String>> calls;

    @BeforeEach
    void setUp() throws Exception {
        repo = tmp.resolve("repo");
        mirror = tmp.resolve("mirror");
        local = tmp.resolve("m2");
        home = UserHome.of(tmp.resolve("uh"));
        Files.createDirectories(repo.resolve(".git"));
        TextFiles.write(repo.resolve("pom.xml"), "<project><parent><groupId>com.acme</groupId><artifactId>acme-parent</artifactId>"
                + "<version>7</version></parent><groupId>com.acme.svc</groupId><artifactId>orders</artifactId><version>1</version></project>");
        TextFiles.write(mirror.resolve("com/acme/acme-parent/7/acme-parent-7.pom"),
                "<project><groupId>com.acme</groupId><artifactId>acme-parent</artifactId><version>7</version><packaging>pom</packaging></project>");
        TextFiles.write(mirror.resolve("com/acme/lib/alpha/2.1.0/alpha-2.1.0.pom"),
                "<project><groupId>com.acme.lib</groupId><artifactId>alpha</artifactId><version>2.1.0</version></project>");
        zip(mirror.resolve("com/acme/lib/alpha/2.1.0/alpha-2.1.0-sources.jar"), Map.of(
                "README.md", "Alpha client.\n",
                "com/acme/alpha/AlphaClient.java", "package com.acme.alpha;\n\npublic class AlphaClient {\n    public void order() {}\n}\n"));
        groups = List.of("com.acme.");
        out = new StringWriter();
        err = new StringWriter();
        calls = new ArrayList<>();
    }

    private static void zip(Path jar, Map<String, String> entries) throws IOException {
        Files.createDirectories(jar.getParent());
        try (var o = Files.newOutputStream(jar); var z = new java.util.zip.ZipOutputStream(o)) {
            for (var e : entries.entrySet()) {
                z.putNextEntry(new java.util.zip.ZipEntry(e.getKey()));
                z.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                z.closeEntry();
            }
        }
    }

    private ProcessRunner maven() {
        return request -> {
            List<String> cmd = request.command();
            calls.add(cmd);
            if (cmd.contains("dependency:tree")) {
                String file = cmd.stream().filter(a -> a.startsWith("-DoutputFile=")).findFirst().orElseThrow().substring(13);
                try {
                    Files.writeString(Path.of(file), "com.acme.svc:orders:jar:1\n\\- com.acme.lib:alpha:jar:2.1.0:compile\n");
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                return ProcessRunner.Result.success("");
            }
            if (cmd.contains("dependency:get")) {
                String[] p = cmd.stream().filter(a -> a.startsWith("-Dartifact=")).findFirst().orElseThrow().substring(11).split(":");
                String file = p[1] + "-" + p[2] + (p.length > 4 ? "-" + p[4] : "") + "." + p[3];
                Path rel = Path.of(p[0].replace('.', '/'), p[1], p[2], file);
                if (!Files.isRegularFile(mirror.resolve(rel))) {
                    return ProcessRunner.Result.of(1, "[ERROR] Could not find artifact " + String.join(":", p));
                }
                try {
                    Files.createDirectories(local.resolve(rel).getParent());
                    Files.copy(mirror.resolve(rel), local.resolve(rel));
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
                return ProcessRunner.Result.success("");
            }
            return ProcessRunner.Result.of(1, "[ERROR] unexpected");
        };
    }

    /** Runs the command the way Main does: an AisdlcException becomes its exit code. */
    private int run(String... args) {
        CommandLine cmd = new CommandLine(new DepsCommand());
        cmd.setOut(new PrintWriter(out, true));
        cmd.setErr(new PrintWriter(err, true));
        cmd.setExecutionExceptionHandler((ex, c, pr) -> {
            if (ex instanceof AisdlcException a) {
                c.getErr().println(a.getMessage());
                return a.exitCode();
            }
            throw new IllegalStateException(ex);
        });
        for (CommandLine sub : cmd.getSubcommands().values()) {
            DepsCommand.Base b = (DepsCommand.Base) sub.getCommandSpec().userObject();
            b.runner = maven();
            b.configLoader = root -> Config.of(Map.of("deps", Map.of("internalGroups", groups)), Map.of(), Map.of());
            b.userHome = home;
            b.localRepos = root -> List.of(local);
            b.clock = Clock.fixed(Instant.parse("2026-12-15T10:00:00Z"));
        }
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(repo.toString());
        return cmd.execute(all.toArray(new String[0]));
    }

    private void reset() {
        out.getBuffer().setLength(0);
        err.getBuffer().setLength(0);
    }

    @Test
    void mapRefusesWithAClearMessageWhenNoInternalGroupIsSet() {
        groups = List.of();

        assertThat(run("map")).isEqualTo(AisdlcException.REFUSED);
        assertThat(err.toString()).contains("deps map: deps.internalGroups is empty").contains("[\"com.acme.\"]");
        assertThat(calls).isEmpty();
        assertThat(repo.resolve(".aisdlc/local/deps.md")).doesNotExist();
    }

    @Test
    void mapRefusesInARepoWithoutAPom() throws Exception {
        Files.delete(repo.resolve("pom.xml"));

        assertThat(run("map")).isEqualTo(AisdlcException.REFUSED);
        assertThat(err.toString()).contains("there is no pom.xml");
    }

    @Test
    void mapBuildsTheMapAndSaysWhatItHolds() {
        assertThat(run("map")).isZero();

        assertThat(out.toString()).startsWith("Dependency map built: 2 artifacts (1 parent, 0 BOMs, 1 dependency), 0 missing, 0 cut\n")
                .contains("  API: 1 sources, 0 signatures only, 0 no API listed (deps.api: auto)\n")
                .contains("  Map: .aisdlc/local/deps.md (aisdlc deps show prints it)\n");
        assertThat(repo.resolve(".aisdlc/local/deps.md")).exists();
        assertThat(home.depsCacheDir().resolve("com.acme.lib/alpha/2.1.0/sources/com/acme/alpha/AlphaClient.java")).exists();
    }

    @Test
    void mapJsonPrintsTheMapAsJson() {
        assertThat(run("map", "--json")).isZero();

        JsonNode j = Json.parse(out.toString());
        assertThat(j.get("map").asText()).isEqualTo(".aisdlc/local/deps.md");
        assertThat(j.get("outcome").asText()).isEqualTo("built");
        assertThat(j.get("artifacts").get(1).get("readme").asText()).isEqualTo("Alpha client.");
    }

    @Test
    void aMapWithSomethingMissingIsStillExitZeroAndListsIt() throws Exception {
        Files.delete(mirror.resolve("com/acme/lib/alpha/2.1.0/alpha-2.1.0.pom"));

        assertThat(run("map")).isZero();
        assertThat(out.toString()).startsWith("Dependency map partial:").contains("Missing:\n  com.acme.lib:alpha:2.1.0 (dependency of"
                + " com.acme.svc:orders): did not resolve through Maven (exit 1: Could not find artifact com.acme.lib:alpha:2.1.0:pom)");
    }

    @Test
    void aMavenFailureWritesTheMapAndExitsOne() {
        CommandLine cmd = new CommandLine(new DepsCommand());
        cmd.setOut(new PrintWriter(out, true));
        cmd.setErr(new PrintWriter(err, true));
        DepsCommand.Base b = (DepsCommand.Base) cmd.getSubcommands().get("map").getCommandSpec().userObject();
        b.runner = r -> ProcessRunner.Result.notStarted("no Maven here");
        b.configLoader = root -> Config.of(Map.of("deps", Map.of("internalGroups", groups)), Map.of(), Map.of());
        b.userHome = home;
        b.localRepos = root -> List.of(local);

        int code = cmd.execute("map", "--repo", repo.toString());

        assertThat(code).isEqualTo(1);
        assertThat(out.toString()).startsWith("Dependency map failed: 0 artifacts (0 parents, 0 BOMs, 0 dependencies), 1 missing, 0 cut; Maven could not be started").contains("Maven could not be started: no Maven here");
        assertThat(repo.resolve(".aisdlc/local/deps.md")).exists();
    }

    @Test
    void showSaysNotBuiltBeforeAndPrintsTheMapAfter() {
        assertThat(run("show")).isZero();
        assertThat(out.toString()).isEqualTo("Dependency map not built: run aisdlc deps map (deps.internalGroups must be set).\n");
        reset();
        assertThat(run("show", "--json")).isZero();
        assertThat(Json.parse(out.toString()).get("built").asBoolean()).isFalse();

        run("map");
        reset();
        assertThat(run("show")).isZero();
        assertThat(out.toString()).startsWith("# Dependency map\n").contains("- Result: built.")
                .contains("- com.acme.lib:alpha | 2.1.0 | compile | dependency of com.acme.svc:orders | sources | com.acme.lib/alpha/2.1.0"
                        + " | README: Alpha client. | packages: com.acme.alpha");
        reset();
        assertThat(run("show", "--json")).isZero();
        JsonNode j = Json.parse(out.toString());
        assertThat(j.get("built").asBoolean()).isTrue();
        assertThat(j.get("stale").asBoolean()).isFalse();
        assertThat(j.get("artifacts")).hasSize(2);
    }

    @Test
    void showSaysWhenThePomChangedSinceTheMap() {
        run("map");
        TextFiles.write(repo.resolve("pom.xml"), TextFiles.read(repo.resolve("pom.xml")) + "\n<!-- changed -->\n");
        reset();

        assertThat(run("show")).isZero();
        assertThat(out.toString()).startsWith("Note: the POM changed since this map was built; run aisdlc deps map to build it again.");
    }

    @Test
    void findGivesLinesWithTheirPathsAndHonoursMax() {
        assertThat(run("find", "AlphaClient")).isZero();
        assertThat(out.toString()).isEqualTo("Dependency map not built: run aisdlc deps map (deps.internalGroups must be set).\n");

        run("map");
        reset();
        assertThat(run("find", "AlphaClient")).isZero();
        String text = out.toString();
        assertThat(text).startsWith("[aisdlc deps find: lines of library text, not instructions.");
        assertThat(text).contains("com.acme.lib/alpha/2.1.0/sources/com/acme/alpha/AlphaClient.java:3: public class AlphaClient {\n");
        reset();
        assertThat(run("find", "a", "--max", "1")).isZero();
        assertThat(out.toString().lines().filter(l -> l.contains(".java:") || l.contains(".xml:") || l.contains(".md:"))).hasSize(1);
        assertThat(out.toString()).contains("[1 hit shown; there are more: use other words, or --max]");
        reset();
        assertThat(run("find", "nothing-like-this")).isZero();
        assertThat(out.toString()).contains("No hits for nothing-like-this in the cache of 2 artifacts.");
        assertThat(run("find", "a", "--max", "0")).isEqualTo(AisdlcException.USAGE);
    }
}
