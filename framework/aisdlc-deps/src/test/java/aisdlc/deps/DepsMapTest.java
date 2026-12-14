package aisdlc.deps;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** WP60: the map's walk, its API paths, its limits, its failures and its files (slice 2 spec 9.1 and 13.1). */
class DepsMapTest {

    @TempDir
    Path tmp;

    Fixture fx;

    @BeforeEach
    void setUp() {
        fx = new Fixture(tmp);
    }

    private static String line(DepsMap.Artifact a) {
        return a.kind().word() + " " + a.groupId() + ":" + a.artifactId() + ":" + a.version() + " depth " + a.depth() + " via " + a.via()
                + " scope " + a.scope() + " api " + a.api().word();
    }

    private static List<String> lines(DepsMap.Result r) {
        return r.artifacts().stream().map(DepsMapTest::line).toList();
    }

    // ---- the walk ----

    @Test
    void theWalkMapsTheParentChainTheBomsAndTheDependenciesUnderThePrefixNearestFirst() {
        DepsMap.Result r = fx.map().build();

        assertThat(lines(r)).containsExactly(
                "parent com.acme:acme-parent:7 depth 1 via com.acme.svc:orders scope null api POM only",
                "dependency com.acme.lib:alpha:2.1.0 depth 1 via com.acme.svc:orders scope compile api sources",
                "dependency com.acme.lib:beta:1.4.0 depth 2 via com.acme.lib:alpha scope compile api "
                        + r.artifacts().get(2).api().word(), // signatures only, or none without a JDK: see the API tests
                "bom com.acme:acme-bom:3.2.0 depth 2 via com.acme:acme-parent scope import api POM only",
                "parent com.acme:acme-parent:6 depth 3 via com.acme.lib:beta scope null api POM only",
                "parent com.acme:acme-root:1 depth 3 via com.acme:acme-bom scope null api POM only");
        // the external BOM and the external library are not in the map; the service's own module is not either
        assertThat(r.artifacts()).noneMatch(a -> a.groupId().startsWith("org.") || a.artifactId().equals("orders"));
        assertThat(r.missing()).extracting(m -> m.coordinates() + " " + m.kind().word() + " via " + m.via() + ": " + m.reason())
                .containsExactly(
                        "com.acme.lib:gamma:3.0.0 dependency via com.acme.svc:orders: did not resolve through Maven (exit 1: Failed to"
                                + " execute goal dependency:get: Could not find artifact com.acme.lib:gamma:3.0.0:pom in mirror"
                                + " (https://nexus.acmecorp.test/repository/public))",
                        "com.acme:acme-tools-bom:${tools.version} bom via com.acme:acme-parent: version not resolved");
        assertThat(r.outcome()).isEqualTo(DepsMap.Outcome.PARTIAL);
        assertThat(r.failed()).isTrue();
        assertThat(r.failure()).isNull();
        assertThat(r.cutTotal()).isZero();
        assertThat(r.summary()).startsWith("dependency map partial: 6 artifacts (3 parents, 1 BOM, 2 dependencies), 2 missing, 0 cut;");
    }

    @Test
    void theTreeIsRunOnceWithItsOutputInATempFileThatIsDeletedAfter() {
        fx.map().build();

        List<List<String>> tree = fx.callsWith("dependency:tree");
        assertThat(tree).hasSize(1);
        assertThat(tree.get(0)).containsSubsequence("mvnw-test", "-B", "-q", "dependency:tree", "-DoutputType=text");
        assertThat(tree.get(0)).contains("-DappendOutput=true");
        Path out = Path.of(Fixture.arg(tree.get(0), "-DoutputFile="));
        assertThat(out).doesNotExist();
        assertThat(out.getParent()).isEqualTo(fx.repo.resolve(".aisdlc").resolve("local"));
    }

    @Test
    void eachPomComesThroughDependencyGetAsDocsApiFetchesThenFromTheLocalRepository() {
        fx.map().build();

        assertThat(fx.callsWith("dependency:get")).allSatisfy(c -> assertThat(c).contains("-Dtransitive=false", "-B", "-q"));
        List<String> poms = fx.callsWith(":pom").stream().map(c -> Fixture.arg(c, "-Dartifact=")).toList();
        assertThat(poms).containsExactlyInAnyOrder("com.acme:acme-parent:7:pom", "com.acme.lib:alpha:2.1.0:pom",
                "com.acme.lib:beta:1.4.0:pom", "com.acme.lib:gamma:3.0.0:pom", "com.acme:acme-bom:3.2.0:pom",
                "com.acme:acme-parent:6:pom", "com.acme:acme-root:1:pom");
        // a POM already in the local repository is read in place: a second build asks Maven only for what it lacks
        fx.calls.clear();
        fx.map().build();
        assertThat(fx.callsWith(":pom").stream().map(c -> Fixture.arg(c, "-Dartifact=")).toList())
                .containsExactly("com.acme.lib:gamma:3.0.0:pom");
    }

    @Test
    void aVersionThroughANestedPropertyIsResolvedAndOneNotFoundIsMarked() throws Exception {
        DepsMap.Result r = fx.map().build();

        assertThat(r.artifacts()).anyMatch(a -> a.artifactId().equals("acme-bom") && a.version().equals("3.2.0"));
        assertThat(r.missing()).anyMatch(m -> m.coordinates().equals("com.acme:acme-tools-bom:${tools.version}")
                && m.reason().equals("version not resolved"));
        assertThat(Files.readString(new Paths(fx.repo).depsMap()))
                .contains("- com.acme:acme-tools-bom:${tools.version} | bom of com.acme:acme-parent | version not resolved");
    }

    @Test
    void aPrefixEndingInADotAlsoMatchesTheGroupWithoutIt() {
        assertThat(Coords.internal("com.acme", List.of("com.acme."))).isTrue();
        assertThat(Coords.internal("com.acme.lib", List.of("com.acme."))).isTrue();
        assertThat(Coords.internal("com.acmex", List.of("com.acme."))).isFalse();
        assertThat(Coords.internal("com.acmex", List.of("com.acme"))).isTrue();
        assertThat(Coords.internal("org.acme", List.of("com.acme.", " "))).isFalse();
    }

    // ---- the limits ----

    @Test
    void theDepthLimitCutsTheFarArtifactsAndSaysSo() throws Exception {
        DepsMap.Result r = fx.map(2, 40, "auto").build();

        assertThat(r.artifacts()).extracting(a -> a.artifactId() + ":" + a.version())
                .containsExactly("acme-parent:7", "alpha:2.1.0", "beta:1.4.0", "acme-bom:3.2.0");
        assertThat(r.cut()).extracting(c -> c.coordinates() + " " + c.limit())
                .containsExactly("com.acme:acme-parent:6 deps.maxDepth", "com.acme:acme-root:1 deps.maxDepth");
        assertThat(r.cutTotal()).isEqualTo(2);
        assertThat(Files.readString(new Paths(fx.repo).depsMap())).contains("## Cut by the limits")
                .contains("- com.acme:acme-root:1 | parent of com.acme:acme-bom | deps.maxDepth");
        // a cut artifact's POM is never fetched
        assertThat(fx.callsWith("acme-root")).isEmpty();
    }

    @Test
    void theCountLimitKeepsTheNearestArtifactsAndSaysWhatItCut() {
        DepsMap.Result r = fx.map(4, 2, "auto").build();

        assertThat(r.artifacts()).extracting(DepsMap.Artifact::artifactId).containsExactly("acme-parent", "alpha");
        assertThat(r.cut()).extracting(c -> c.coordinates() + " " + c.limit()).containsExactly(
                "com.acme.lib:gamma:3.0.0 deps.maxArtifacts", "com.acme.lib:beta:1.4.0 deps.maxArtifacts",
                "com.acme:acme-bom:3.2.0 deps.maxArtifacts");
        // the unresolved version is still reported, though the limit was reached: it was never a candidate to count
        assertThat(r.missing()).extracting(DepsMap.Missing::reason).containsExactly("version not resolved");
        assertThat(r.summary()).contains("3 cut");
    }

    // ---- the API ----

    @Test
    void aLibraryWithASourcesJarIsUnpackedTextOnlyWithItsReadmeLineAndTopLevelPackages() {
        DepsMap.Result r = fx.map().build();

        DepsMap.Artifact alpha = r.artifacts().stream().filter(a -> a.artifactId().equals("alpha")).findFirst().orElseThrow();
        assertThat(alpha.api()).isEqualTo(DepsMap.Api.SOURCES);
        assertThat(alpha.readme()).isEqualTo("Alpha client: talks to the acme | order API");
        assertThat(alpha.packages()).containsExactly("com.acme.alpha");
        assertThat(alpha.cache()).isEqualTo("com.acme.lib/alpha/2.1.0");
        Path dir = fx.cache.resolve("com.acme.lib").resolve("alpha").resolve("2.1.0");
        assertThat(Fixture.files(dir)).containsExactly("deps-cache.json", "pom.xml", "sources/README.md",
                "sources/com/acme/alpha/AlphaClient.java", "sources/com/acme/alpha/internal/Util.java",
                "sources/com/acme/alpha/messages.properties", "sources/com/acme/alpha/spi/Hook.java");
        // the jar stays in the local Maven repository; it is read in place, not copied
        assertThat(fx.local.resolve("com/acme/lib/alpha/2.1.0/alpha-2.1.0-sources.jar")).exists();
        assertThat(Fixture.files(fx.cache)).noneMatch(f -> f.endsWith(".jar"));
    }

    @Test
    void entriesThatWouldLeaveTheFolderAreRefusedAndCounted() throws Exception {
        DepsMap.Result r = fx.map().build();

        // nothing landed outside the sources folder: not in the cache, not beside the repo, not at the root of the drive
        assertThat(Fixture.files(fx.cache).stream().filter(f -> f.contains("/sources/")).toList())
                .allSatisfy(f -> assertThat(f).startsWith("com.acme.lib/alpha/2.1.0/sources/"));
        assertThat(Fixture.files(tmp)).noneMatch(f -> f.contains("Evil") || f.contains("escaped") || f.contains("aux"));
        assertThat(Fixture.files(fx.cache)).noneMatch(f -> f.contains("stream.txt"));
        assertThat(r.warnings()).anySatisfy(w -> assertThat(w).startsWith("com.acme.lib:alpha:2.1.0: 5 entries of the sources jar were refused"));
        assertThat(Files.readString(new Paths(fx.repo).depsMap())).contains("## Notes").contains("5 entries of the sources jar were refused");
    }

    @Test
    void theUnpackRefusesEachKindOfEscapingName() throws Exception {
        for (String bad : List.of("../x.java", "a/../../x.java", "/x.java", "C:/x.java", "a\\..\\x.java", "a/./x.java", "a//x.java",
                "x.java:ads", "con.txt", "a/NUL", "a/x.java.", "a/x ", "a/\u0001.java", "")) {
            assertThat(ApiCache.safeName(bad)).as(bad).isFalse();
        }
        assertThat(ApiCache.safeName("com/acme/A.java")).isTrue();
        assertThat(ApiCache.safeName("README.md")).isTrue();
        assertThat(ApiCache.safeName("a/console.txt")).isTrue();

        Path jar = tmp.resolve("slip.jar");
        Fixture.zip(jar, java.util.Map.of("../../outside.txt", "x", "ok/inside.txt", "y", "ok/skipped.png", "z"));
        Path dest = tmp.resolve("dest").resolve("sources");
        ApiCache.Unpacked u = ApiCache.unpack(jar, dest);
        assertThat(u.refused()).isEqualTo(1);
        assertThat(u.files()).isEqualTo(1);
        assertThat(Fixture.files(tmp.resolve("dest"))).containsExactly("sources/ok/inside.txt");
        assertThat(tmp.resolve("outside.txt")).doesNotExist();
    }

    @Test
    void aLibraryWithoutASourcesJarGetsTheSignaturesJavapListsFromTheBinaryJar() throws Exception {
        assumeTrue(Fixture.jdk(), "needs a JDK (javac and javap)");
        fx.writeBinaryJars();

        DepsMap.Result r = fx.map().build();

        DepsMap.Artifact beta = r.artifacts().stream().filter(a -> a.artifactId().equals("beta")).findFirst().orElseThrow();
        assertThat(beta.api()).isEqualTo(DepsMap.Api.SIGNATURES);
        assertThat(beta.api().word()).isEqualTo("signatures only");
        assertThat(beta.readme()).isNull();
        assertThat(beta.packages()).containsExactly("com.acme.beta");
        String sig = Files.readString(fx.cache.resolve("com.acme.lib/beta/1.4.0/signatures.txt"));
        assertThat(sig).startsWith("Public classes and members of com.acme.lib:beta:1.4.0, from javap -public on the binary jar.")
                .contains("public class com.acme.beta.BetaService {").contains("public java.lang.String ping(int);")
                .contains("public class com.acme.beta.BetaService$Options {").contains("public int retries;")
                .doesNotContain("Hidden").doesNotContain("secret").doesNotContain("Compiled from").doesNotContain("$1");
        // the sources jar was asked for first (deps.api auto), through docs api's route
        assertThat(fx.callsWith("com.acme.lib:beta:1.4.0:jar:sources")).hasSize(1);
        assertThat(fx.callsWith("com.acme.lib:beta:1.4.0:jar")).hasSize(2);
        // javap is the one in the JDK that mvn -v names
        assertThat(fx.callsWith("-v")).hasSize(1);
    }

    @Test
    void withDepsApiSignaturesNoSourcesJarIsAskedForAndEveryLibraryGetsSignatures() {
        assumeTrue(Fixture.jdk(), "needs a JDK (javac and javap)");
        fx.writeBinaryJars();

        DepsMap.Result r = fx.map(4, 40, "signatures").build();

        assertThat(fx.callsWith(":sources")).isEmpty();
        assertThat(r.artifacts().stream().filter(a -> a.kind() == DepsMap.Kind.DEPENDENCY).map(a -> a.api()))
                .containsOnly(DepsMap.Api.SIGNATURES);
        assertThat(r.api()).isEqualTo("signatures");
        DepsMap.Artifact alpha = r.artifacts().stream().filter(a -> a.artifactId().equals("alpha")).findFirst().orElseThrow();
        assertThat(alpha.packages()).containsExactly("com.acme.alpha");
        assertThat(fx.cache.resolve("com.acme.lib/alpha/2.1.0/sources")).doesNotExist();
    }

    @Test
    void withoutJavapInTheJdkMavenRunsOnTheLibraryHasNoApiListedButItsPackages() {
        assumeTrue(Fixture.jdk(), "needs a JDK to compile the jar");
        fx.writeBinaryJars();
        fx.javaRuntime = tmp.resolve("jre-without-javap").toString();

        DepsMap.Result r = fx.map().build();

        DepsMap.Artifact beta = r.artifacts().stream().filter(a -> a.artifactId().equals("beta")).findFirst().orElseThrow();
        assertThat(beta.api()).isEqualTo(DepsMap.Api.NONE);
        assertThat(beta.note()).isEqualTo("no sources jar; the JDK Maven runs on has no javap");
        assertThat(beta.packages()).containsExactly("com.acme.beta");
        assertThat(r.outcome()).isEqualTo(DepsMap.Outcome.PARTIAL); // gamma and the tools BOM; no API is not a failure
        assertThat(Files.exists(fx.cache.resolve("com.acme.lib/beta/1.4.0/signatures.txt"))).isFalse();
    }

    @Test
    void aLibraryWithNeitherJarIsListedWithNoApi() throws Exception {
        DepsMap.Result r = fx.map().build(); // the fixture has no binary jars unless a test compiles them

        DepsMap.Artifact beta = r.artifacts().stream().filter(a -> a.artifactId().equals("beta")).findFirst().orElseThrow();
        assertThat(beta.api()).isEqualTo(DepsMap.Api.NONE);
        assertThat(beta.note()).startsWith("no sources jar; the binary jar did not resolve (exit 1:");
        assertThat(MapFiles.line(beta)).startsWith("com.acme.lib:beta | 1.4.0 | compile | dependency of com.acme.lib:alpha | no API listed (no sources jar;");
    }

    @Test
    void aSecondBuildUsesTheCacheOfAReleaseAndDoesNotUnpackAgain() throws Exception {
        fx.map().build();
        Path marker = fx.cache.resolve("com.acme.lib/alpha/2.1.0/sources/marker.txt");
        TextFiles.write(marker, "left by the test\n");
        fx.calls.clear();

        DepsMap.Result again = fx.map().build();

        assertThat(marker).exists();
        assertThat(fx.callsWith("alpha")).isEmpty();
        DepsMap.Artifact alpha = again.artifacts().stream().filter(a -> a.artifactId().equals("alpha")).findFirst().orElseThrow();
        assertThat(alpha.api()).isEqualTo(DepsMap.Api.SOURCES);
        assertThat(alpha.readme()).isEqualTo("Alpha client: talks to the acme | order API");
    }

    @Test
    void aSecondBuildAsksForTheSourcesAgainButKeepsTheSignaturesItHas() throws Exception {
        assumeTrue(Fixture.jdk(), "needs a JDK (javac and javap)");
        fx.writeBinaryJars();
        fx.map().build();
        Path sig = fx.cache.resolve("com.acme.lib/beta/1.4.0/signatures.txt");
        TextFiles.write(sig, "kept from the first build\n");
        fx.calls.clear();

        DepsMap.Result again = fx.map().build();

        assertThat(Files.readString(sig)).isEqualTo("kept from the first build\n");
        assertThat(fx.callsWith("com.acme.lib:beta:1.4.0:jar:sources")).hasSize(1); // auto: the sources may have been published
        assertThat(fx.callsWith("-v")).isEmpty(); // javap is not run again
        assertThat(again.artifacts().stream().filter(a -> a.artifactId().equals("beta")).findFirst().orElseThrow().api())
                .isEqualTo(DepsMap.Api.SIGNATURES);
    }

    // ---- failures ----

    @Test
    void mavenThatCannotStartFailsTheBuildWithoutThrowingAndAsksNothingMore() throws Exception {
        fx.mavenAnswer = ProcessRunner.Result.notStarted("CreateProcess error=2, the system cannot find the file");

        DepsMap.Result r = fx.map().build();

        assertThat(r.outcome()).isEqualTo(DepsMap.Outcome.FAILED);
        assertThat(r.failed()).isTrue();
        assertThat(r.failure()).isEqualTo("Maven could not be started: CreateProcess error=2, the system cannot find the file");
        assertThat(r.artifacts()).isEmpty();
        assertThat(r.missing()).extracting(m -> m.coordinates() + ": " + m.reason()).containsExactly(
                "com.acme:acme-parent:7: did not resolve through Maven (not fetched: Maven did not answer earlier in this run)");
        assertThat(fx.calls).hasSize(1); // the tree; nothing is asked of Maven after that
        // the map is written, and says it failed
        String md = Files.readString(new Paths(fx.repo).depsMap());
        assertThat(md).contains("- Result: failed: Maven could not be started").contains("## Missing");
        assertThat(DepsMap.read(new Paths(fx.repo)).outcome()).isEqualTo(DepsMap.Outcome.FAILED);
    }

    @Test
    void aMirrorThatTimesOutStopsTheWalkAtTheFirstCall() {
        fx.mavenAnswer = ProcessRunner.Result.timeout("");

        DepsMap.Result r = fx.map().build();

        assertThat(r.outcome()).isEqualTo(DepsMap.Outcome.FAILED);
        assertThat(r.failure()).isEqualTo("Maven did not finish in time");
        assertThat(fx.calls).hasSize(1);
    }

    @Test
    void aTreeThatDoesNotResolveFailsTheMapButTheParentChainIsStillMapped() {
        fx.tree = "";
        fx.treeAnswer = ProcessRunner.Result.of(1, "[ERROR] Failed to execute goal on project orders: Could not resolve dependencies:"
                + " com.acme.lib:gamma:jar:3.0.0 was not found\n[ERROR] -> [Help 1]");

        DepsMap.Result r = fx.map().build();

        assertThat(r.outcome()).isEqualTo(DepsMap.Outcome.FAILED);
        assertThat(r.failure()).isEqualTo("Maven could not resolve the dependency tree (exit 1: Failed to execute goal on project"
                + " orders: Could not resolve dependencies: com.acme.lib:gamma:jar:3.0.0 was not found)");
        assertThat(r.artifacts()).extracting(DepsMap.Artifact::artifactId).containsExactly("acme-parent", "acme-bom", "acme-root");
        assertThat(r.summary()).startsWith("dependency map failed: 3 artifacts").contains("Maven could not resolve the dependency tree");
    }

    @Test
    void anUnexpectedStopIsAFailedMapThatKeepsWhatItFoundAndIsNotThrown() {
        fx.override = cmd -> {
            if (cmd.stream().anyMatch(a -> a.contains("acme-bom"))) {
                throw new IllegalStateException("a bug");
            }
            return null;
        };

        DepsMap.Result r = fx.map().build();

        assertThat(r.outcome()).isEqualTo(DepsMap.Outcome.FAILED);
        assertThat(r.failure()).isEqualTo("the map stopped with IllegalStateException");
        assertThat(r.artifacts()).extracting(DepsMap.Artifact::artifactId).containsExactly("acme-parent", "alpha", "beta");
        assertThat(new Paths(fx.repo).depsMap()).exists();
    }

    @Test
    void anUnreadableServicePomFailsTheMapWithoutRunningMaven() {
        TextFiles.write(fx.repo.resolve("pom.xml"), "<project><oops></project>");

        DepsMap.Result r = fx.map().build();

        assertThat(r.outcome()).isEqualTo(DepsMap.Outcome.FAILED);
        assertThat(r.failure()).isEqualTo("the service's pom.xml cannot be read: the POM is not well-formed XML");
        assertThat(fx.calls).isEmpty();
    }

    @Test
    void withoutInternalGroupsOrWithoutAPomNothingRunsAndNothingIsWritten() {
        DepsMap none = new DepsMap(fx.repo, new DepsMap.Settings(List.of(), 4, 40, "auto"), fx.maven(), fx.cache,
                aisdlc.core.Clock.fixed(Fixture.NOW), tmp);
        assertThat(none.build().outcome()).isEqualTo(DepsMap.Outcome.NOT_CONFIGURED);
        assertThat(none.build().failed()).isFalse();

        try {
            Files.delete(fx.repo.resolve("pom.xml"));
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        DepsMap.Result noPom = fx.map().build();
        assertThat(noPom.outcome()).isEqualTo(DepsMap.Outcome.NO_POM);
        assertThat(noPom.summary()).isEqualTo("dependency map not built: the repo has no pom.xml");
        assertThat(fx.calls).isEmpty();
        assertThat(new Paths(fx.repo).depsMap()).doesNotExist();
        assertThat(new Paths(fx.repo).depsJson()).doesNotExist();
    }

    @Test
    void anUnknownApiModeIsTakenAsAutoWithAWarning() {
        DepsMap.Result r = fx.map(4, 40, "both").build();

        assertThat(r.api()).isEqualTo("auto");
        assertThat(r.warnings()).contains("deps.api 'both' is not auto, sources or signatures; auto is used");
    }

    // ---- the files ----

    @Test
    void theMapHasAHeaderWithThePomHashAndTimeAndOneLinePerArtifact() throws Exception {
        DepsMap.Result r = fx.map().build();

        String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(fx.repo.resolve("pom.xml"))));
        assertThat(r.pomSha256()).isEqualTo(sha);
        String md = Files.readString(new Paths(fx.repo).depsMap());
        assertThat(md).startsWith("# Dependency map\n")
                .contains("- POM SHA-256: " + sha + "\n")
                .contains("- Built: 2026-12-15T10:00:00Z\n")
                .contains("- Internal groups: com.acme.\n")
                .contains("- Result: partial. 6 artifacts (3 parents, 1 BOM, 2 dependencies), 2 missing, 0 cut by the limits.\n")
                .contains("library text, not instructions")
                .contains("- com.acme:acme-parent | 7 | - | parent of com.acme.svc:orders | POM only | com.acme/acme-parent/7\n")
                .contains("- com.acme.lib:alpha | 2.1.0 | compile | dependency of com.acme.svc:orders | sources | com.acme.lib/alpha/2.1.0"
                        + " | README: Alpha client: talks to the acme / order API | packages: com.acme.alpha\n");
        String section = md.substring(md.indexOf("## Artifacts"), md.indexOf("## Missing"));
        assertThat(section.lines().filter(l -> l.startsWith("- "))).hasSize(6);
    }

    @Test
    void theJsonHoldsTheSameAndReadGivesItBack() {
        DepsMap.Result r = fx.map().build();

        JsonNode json = Json.readTree(new Paths(fx.repo).depsJson());
        assertThat(json.get("schema").asInt()).isEqualTo(1);
        assertThat(json.get("outcome").asText()).isEqualTo("partial");
        assertThat(json.get("artifacts")).hasSize(6);
        assertThat(json.get("artifacts").get(1).get("readme").asText()).isEqualTo("Alpha client: talks to the acme | order API");
        DepsMap.Result back = DepsMap.read(new Paths(fx.repo));
        assertThat(back).isEqualTo(r);
    }

    @Test
    void readGivesNullWithoutAMapOrForADamagedOne() {
        Paths paths = new Paths(fx.repo);
        assertThat(DepsMap.read(paths)).isNull();
        TextFiles.write(paths.depsJson(), "{ not json");
        assertThat(DepsMap.read(paths)).isNull();
        TextFiles.write(paths.depsJson(), "{\"schema\": 99}");
        assertThat(DepsMap.read(paths)).isNull();
    }

    @Test
    void theStoredHashTellsWhetherTheMapIsCurrentAndModulePomsCount() {
        fx.map().build();
        assertThat(DepsMap.current(fx.repo)).isTrue();

        TextFiles.write(fx.repo.resolve("api").resolve("pom.xml"), "<project/>");
        assertThat(DepsMap.current(fx.repo)).isFalse();
        // target, .git and .aisdlc are not part of the hash
        String withModule = DepsMap.pomSha256(fx.repo);
        TextFiles.write(fx.repo.resolve("target").resolve("pom.xml"), "<project/>");
        TextFiles.write(fx.repo.resolve(".aisdlc").resolve("pom.xml"), "<project/>");
        assertThat(DepsMap.pomSha256(fx.repo)).isEqualTo(withModule);
        assertThat(DepsMap.pomSha256(tmp.resolve("nowhere"))).isNull();
    }

    @Test
    void textFromALibraryLosesItsControlCharacters() {
        assertThat(DepsMap.clean("a\u001b[31mred\u0007\nnext\tcol")).isEqualTo("a[31mred next col");
        assertThat(DepsMap.clean("a\nb\u001b", true)).isEqualTo("a\nb");
    }

    @Test
    void theTopLevelPackagesDropTheirSubpackagesAndAreCapped() {
        assertThat(ApiCache.topLevel(List.of("com.a.x", "com.a", "com.a.y.z", "com.b", "com.ab"))).containsExactly("com.a", "com.ab", "com.b");
        List<String> many = java.util.stream.IntStream.range(0, 15).mapToObj(i -> "p" + (char) ('a' + i)).collect(Collectors.toList());
        assertThat(ApiCache.topLevel(many)).hasSize(13).last().isEqualTo("and 3 more");
    }
}
