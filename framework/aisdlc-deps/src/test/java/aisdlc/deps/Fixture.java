package aisdlc.deps;

import aisdlc.core.Clock;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

/**
 * A service repo, a fake mirror and an empty local Maven repository in a temp folder, and a fake Maven that answers
 * from them: {@code dependency:tree} with a tree from the test resources, {@code dependency:get} by copying the file
 * from the mirror folder into the local repository (exit 1 when the mirror has none), {@code -v} with this JVM's
 * {@code java.home}. {@code javap} runs for real. Nothing reaches the network.
 *
 * <p>The mirror ({@code src/test/resources/mirror}) holds an internal parent POM (7) that imports an internal BOM
 * through a nested property, a BOM through a property no POM defines, and an external BOM; the BOM's own parent; an
 * older parent (6); and the POMs of two libraries. The jars are made here: alpha has a sources jar, beta only a binary
 * jar (compiled here). gamma is in the tree but not on the mirror.
 */
final class Fixture {

    static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");
    static final String SERVICE_POM = """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <parent>
                <groupId>com.acme</groupId>
                <artifactId>acme-parent</artifactId>
                <version>7</version>
              </parent>
              <groupId>com.acme.svc</groupId>
              <artifactId>orders</artifactId>
              <version>1.0.0-SNAPSHOT</version>
            </project>
            """;

    final Path root;
    final Path repo;
    final Path mirror;
    final Path local;
    final Path cache;
    final List<List<String>> calls = new CopyOnWriteArrayList<>();
    String tree;
    /** When set, every Maven call gets this answer. */
    ProcessRunner.Result mavenAnswer;
    /** When set, dependency:tree gets this answer (after the tree text is written). */
    ProcessRunner.Result treeAnswer;
    String javaRuntime = System.getProperty("java.home");
    /** Optional per-command answers; null from the function means "answer as usual". */
    Function<List<String>, ProcessRunner.Result> override;

    Fixture(Path root) {
        this.root = root;
        this.repo = root.resolve("repo");
        this.mirror = root.resolve("mirror");
        this.local = root.resolve("m2");
        this.cache = root.resolve("uh").resolve("cache").resolve("deps");
        try {
            Files.createDirectories(repo.resolve(".git"));
            Files.createDirectories(local);
            copyTree(resource("/mirror"), mirror);
            tree = Files.readString(resource("/trees/orders.txt"), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        TextFiles.write(repo.resolve("pom.xml"), SERVICE_POM);
        writeAlphaSources();
    }

    static Path resource(String name) {
        try {
            return Path.of(Fixture.class.getResource(name).toURI());
        } catch (URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- the jars ----

    static final String ALPHA_CLIENT = """
            package com.acme.alpha;

            /** Places orders with the acme order API. */
            public class AlphaClient {
                public String order(String id) {
                    return "ordered " + id;
                }
            }
            """;
    static final String ALPHA_HOOK = """
            package com.acme.alpha.spi;

            public interface Hook {
                void before(String id);
            }
            """;
    static final String BETA_SERVICE = """
            package com.acme.beta;

            public class BetaService {
                public String ping(int times) {
                    Runnable r = new Runnable() { public void run() { } };
                    r.run();
                    return "pong";
                }

                public static class Options {
                    public int retries;
                }
            }
            """;
    static final String BETA_HIDDEN = """
            package com.acme.beta.internal;

            class Hidden {
                public void secret() {
                }
            }
            """;

    Path mirrorFile(String g, String a, String v, String classifier, String ext) {
        return mirror.resolve(g.replace('.', '/')).resolve(a).resolve(v)
                .resolve(a + "-" + v + (classifier == null ? "" : "-" + classifier) + "." + ext);
    }

    /** alpha's sources jar: a README, sources in three packages, a picture, and three entries that try to leave the folder. */
    void writeAlphaSources() {
        Map<String, String> e = new LinkedHashMap<>();
        e.put("README.md", "[![build](https://ci.example/badge.svg)](https://ci.example)\n\n# Alpha client: talks to the acme | order API\n\nMore text.\n");
        e.put("com/acme/alpha/AlphaClient.java", ALPHA_CLIENT);
        e.put("com/acme/alpha/spi/Hook.java", ALPHA_HOOK);
        e.put("com/acme/alpha/internal/Util.java", "package com.acme.alpha.internal;\n\nfinal class Util {\n}\n");
        e.put("com/acme/alpha/messages.properties", "greeting=hello\n");
        e.put("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n");
        e.put("img/logo.png", "not really a picture");
        e.put("../evil/Evil.java", "public class Evil {}\n");
        e.put("../../escaped.txt", "out\n");
        e.put("/abs/Evil.java", "public class Evil {}\n");
        e.put("com/acme/alpha/stream.txt:hidden", "ads\n");
        e.put("aux.txt", "device\n");
        zip(mirrorFile("com.acme.lib", "alpha", "2.1.0", "sources", "jar"), e);
    }

    static void zip(Path jar, Map<String, String> entries) {
        try {
            Files.createDirectories(jar.getParent());
            try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream z = new ZipOutputStream(out)) {
                for (Map.Entry<String, String> en : entries.entrySet()) {
                    z.putNextEntry(new ZipEntry(en.getKey()));
                    z.write(en.getValue().getBytes(StandardCharsets.UTF_8));
                    z.closeEntry();
                }
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    /** True when this JVM has a compiler and javap (a JDK); the signature tests are skipped otherwise. */
    static boolean jdk() {
        return ToolProvider.getSystemJavaCompiler() != null && Maven.findJavap(Path.of(System.getProperty("java.home"))) != null;
    }

    /** Compiles the binary jars of alpha and beta into the mirror (needs {@link #jdk()}). */
    void writeBinaryJars() {
        compileJar(mirrorFile("com.acme.lib", "alpha", "2.1.0", null, "jar"),
                Map.of("com/acme/alpha/AlphaClient.java", ALPHA_CLIENT, "com/acme/alpha/spi/Hook.java", ALPHA_HOOK));
        compileJar(mirrorFile("com.acme.lib", "beta", "1.4.0", null, "jar"),
                Map.of("com/acme/beta/BetaService.java", BETA_SERVICE, "com/acme/beta/internal/Hidden.java", BETA_HIDDEN));
    }

    void compileJar(Path jar, Map<String, String> sources) {
        try {
            Path work = Files.createTempDirectory(root, "javac-");
            Path src = work.resolve("src");
            Path out = work.resolve("out");
            Files.createDirectories(out);
            List<String> args = new ArrayList<>(List.of("-d", out.toString(), "--release", "17", "-nowarn"));
            for (Map.Entry<String, String> e : sources.entrySet()) {
                Path f = src.resolve(e.getKey());
                TextFiles.write(f, e.getValue());
                args.add(f.toString());
            }
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            int code = javac.run(null, null, null, args.toArray(new String[0]));
            if (code != 0) {
                throw new IllegalStateException("javac failed with " + code);
            }
            Files.createDirectories(jar.getParent());
            try (OutputStream o = Files.newOutputStream(jar); ZipOutputStream z = new ZipOutputStream(o);
                 Stream<Path> walk = Files.walk(out)) {
                for (Path p : (Iterable<Path>) walk.filter(Files::isRegularFile).sorted()::iterator) {
                    z.putNextEntry(new ZipEntry(out.relativize(p).toString().replace('\\', '/')));
                    z.write(Files.readAllBytes(p));
                    z.closeEntry();
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---- the fake Maven ----

    ProcessRunner runner() {
        return request -> {
            List<String> cmd = request.command();
            String program = Path.of(cmd.get(0)).getFileName().toString();
            if (program.startsWith("javap")) {
                return ProcessRunner.system().run(request); // the real javap of this JDK, on the jar the test compiled
            }
            calls.add(cmd);
            if (override != null) {
                ProcessRunner.Result o = override.apply(cmd);
                if (o != null) {
                    return o;
                }
            }
            if (mavenAnswer != null) {
                return mavenAnswer;
            }
            if (cmd.contains("-v")) {
                return ProcessRunner.Result.success("Apache Maven 3.9.9 (fixture)\nMaven home: /maven\nJava version: 17.0.9, vendor: Fixture,"
                        + " runtime: " + javaRuntime + "\nDefault locale: en_US\n");
            }
            if (cmd.contains("dependency:tree")) {
                String out = arg(cmd, "-DoutputFile=");
                try {
                    Files.writeString(Path.of(out), tree, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.APPEND);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return treeAnswer != null ? treeAnswer : ProcessRunner.Result.success("");
            }
            if (cmd.contains("dependency:get")) {
                String[] p = arg(cmd, "-Dartifact=").split(":");
                Path from = mirrorFile(p[0], p[1], p[2], p.length > 4 ? p[4] : null, p[3]);
                if (!Files.isRegularFile(from)) {
                    return ProcessRunner.Result.of(1, "[ERROR] Failed to execute goal dependency:get: Could not find artifact "
                            + String.join(":", p) + " in mirror (https://nexus.acmecorp.test/repository/public)\n[ERROR] -> [Help 1]");
                }
                Path to = local.resolve(mirror.relativize(from).toString());
                try {
                    Files.createDirectories(to.getParent());
                    Files.copy(from, to, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                return ProcessRunner.Result.success("");
            }
            return ProcessRunner.Result.of(1, "[ERROR] the fixture does not know " + cmd);
        };
    }

    static String arg(List<String> cmd, String prefix) {
        return cmd.stream().filter(a -> a.startsWith(prefix)).findFirst().orElseThrow().substring(prefix.length());
    }

    List<List<String>> callsWith(String token) {
        return calls.stream().filter(c -> c.stream().anyMatch(a -> a.contains(token))).toList();
    }

    Maven maven() {
        return new Maven(repo, runner(), "mvnw-test", List.of(root.resolve("not-here"), local), null);
    }

    DepsMap map(int maxDepth, int maxArtifacts, String api) {
        return new DepsMap(repo, new DepsMap.Settings(List.of("com.acme."), maxDepth, maxArtifacts, api), maven(), cache,
                Clock.fixed(NOW), repo.resolve(".aisdlc").resolve("local"));
    }

    DepsMap map() {
        return map(4, 40, "auto");
    }

    static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target);
                }
            }
        }
    }

    /** Every file under a folder, relative, with forward slashes. */
    static List<String> files(Path dir) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).map(p -> dir.relativize(p).toString().replace('\\', '/')).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
