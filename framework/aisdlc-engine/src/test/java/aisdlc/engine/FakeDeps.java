package aisdlc.engine;

import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.deps.DepsMap;
import aisdlc.deps.Maven;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * The dependency map's builder for tests (slice 2, DD-29; WP62): the real {@link DepsMap}, over a fake Maven that
 * starts no process. {@code dependency:tree} answers with the service's internal {@link #dependencies}; each one's POM
 * is in a local repository folder of the test, so the walk finds it; no sources jar and no binary jar resolve, so each
 * library is "no API listed". {@link TestEnv} installs one on its engine, so no engine test can start Maven.
 *
 * <ul>
 *   <li>{@link Mode#BUILT}: every dependency maps.</li>
 *   <li>{@link Mode#PARTIAL}: one more dependency, {@code com.acme:gone:1.0.0}, does not resolve.</li>
 *   <li>{@link Mode#FAILED}: Maven cannot be started.</li>
 *   <li>{@link Mode#TREE_FAILS}: {@code dependency:tree} writes its tree but ends with an error: a failed map that still
 *       holds the artifacts it found.</li>
 *   <li>{@link Mode#THROW}: the builder throws (a broken disk, a bug): the workflow must go on all the same.</li>
 * </ul>
 */
public final class FakeDeps implements Engine.DepsBuilder {

    public enum Mode { BUILT, PARTIAL, FAILED, TREE_FAILS, THROW }

    /** The artifact {@link Mode#PARTIAL} adds, which does not resolve. */
    public static final String GONE = "com.acme:gone:1.0.0";

    public volatile Mode mode = Mode.BUILT;
    /** The service's internal dependencies, {@code group:artifact:version}. */
    public volatile List<String> dependencies = List.of("com.acme:order-store-client:2.4.0");
    /** The repo of each build, in order. */
    public final List<Path> calls = new CopyOnWriteArrayList<>();
    /** Every Maven command the fake answered. */
    public final List<List<String>> maven = new CopyOnWriteArrayList<>();
    public final Path local;
    public final Path cache;
    private final Clock clock;

    /** @param dir a test folder for the local repository and the cache */
    public FakeDeps(Path dir, Clock clock) {
        this.local = dir.resolve("m2");
        this.cache = dir.resolve("cache").resolve("deps");
        this.clock = clock;
    }

    /** The service POM {@link #write} puts in a repo: no internal parent, so only the tree's dependencies are mapped. */
    public static final String SERVICE_POM = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>com.example</groupId><artifactId>orders</artifactId><version>1.2.0</version>
            </project>
            """;

    /** Writes the service POM in the repo root. */
    public static void writePom(Path root) {
        TextFiles.write(root.resolve("pom.xml"), SERVICE_POM);
    }

    public int builds() {
        return calls.size();
    }

    @Override
    public DepsMap.Result build(Path root, Config config) {
        calls.add(root);
        if (mode == Mode.THROW) {
            throw new IllegalStateException("the fake map broke");
        }
        List<String> deps = new ArrayList<>(dependencies);
        for (String d : deps) {
            String[] p = d.split(":");
            Path pom = local.resolve(p[0].replace('.', '/')).resolve(p[1]).resolve(p[2]).resolve(p[1] + "-" + p[2] + ".pom");
            TextFiles.write(pom, "<project><modelVersion>4.0.0</modelVersion><groupId>" + p[0] + "</groupId><artifactId>" + p[1]
                    + "</artifactId><version>" + p[2] + "</version></project>\n");
        }
        if (mode == Mode.PARTIAL) {
            deps.add(GONE);
        }
        Maven m = new Maven(root, runner(deps), "mvnw-fake", List.of(local), null);
        return new DepsMap(root, DepsMap.Settings.of(config), m, cache, clock, new Paths(root).localDir()).build();
    }

    private ProcessRunner runner(List<String> deps) {
        return request -> {
            List<String> cmd = request.command();
            maven.add(cmd);
            if (mode == Mode.FAILED) {
                return ProcessRunner.Result.notStarted("the fake Maven is not installed");
            }
            if (cmd.contains("dependency:tree")) {
                StringBuilder tree = new StringBuilder("com.example:orders:jar:1.2.0\n");
                for (int i = 0; i < deps.size(); i++) {
                    String[] p = deps.get(i).split(":");
                    tree.append(i == deps.size() - 1 ? "\\- " : "+- ").append(p[0]).append(':').append(p[1]).append(":jar:")
                            .append(p[2]).append(":compile\n");
                }
                String out = cmd.stream().filter(a -> a.startsWith("-DoutputFile=")).findFirst().orElseThrow()
                        .substring("-DoutputFile=".length());
                try {
                    Files.writeString(Path.of(out), tree.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return mode == Mode.TREE_FAILS ? ProcessRunner.Result.of(1, "[ERROR] Failed to execute goal dependency:tree: "
                        + "Could not resolve dependencies\n[ERROR] -> [Help 1]") : ProcessRunner.Result.success("");
            }
            return ProcessRunner.Result.of(1, "[ERROR] Failed to execute goal dependency:get: Could not find artifact in "
                    + "the fake mirror\n[ERROR] -> [Help 1]");
        };
    }
}
