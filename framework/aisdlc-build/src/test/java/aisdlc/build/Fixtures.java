package aisdlc.build;

import aisdlc.core.Config;
import aisdlc.core.Git;
import aisdlc.core.Locations;
import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** A small service repo, a scripted stand-in for Maven, and fixture logs and reports. No process is started. */
final class Fixtures {

    static final String FEATURE = "order-status";

    private Fixtures() {
    }

    static final String POM = """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <groupId>t</groupId><artifactId>svc</artifactId><version>1</version>
              <build><plugins>
                <plugin><artifactId>maven-surefire-plugin</artifactId><version>3.5.4</version></plugin>
              </plugins></build>
            </project>
            """;

    /**
     * A repo with one commit: a pom, a source file, .gitignore, and both wrapper scripts (so the wrapper check passes
     * on either OS, and neither script is a change to the build settings).
     */
    static Git repo(Path dir, boolean windows) throws IOException {
        Git git = Git.init(dir);
        write(dir.resolve(".gitignore"), "target/\n.aisdlc/local/\n");
        write(dir.resolve("pom.xml"), POM);
        write(dir.resolve("src/main/java/A.java"), "class A {}\n");
        write(dir.resolve("mvnw"), "echo\n");
        write(dir.resolve("mvnw.cmd"), "echo\n");
        git.add(".");
        git.commit("initial");
        return git;
    }

    /**
     * One repo for a whole test class: git is slow on some machines, so every test starts with a reset to the first commit
     * (and a clean that also removes ignored files) instead of a new repo.
     */
    static final class SharedRepo {
        final Path dir;
        final Git git;
        final String base;

        SharedRepo(Path dir, boolean windows) throws IOException {
            this.dir = dir;
            this.git = repo(dir, windows);
            this.base = git.headCommit();
        }

        void reset() {
            git.exec("checkout", "-q", "-f", "main");
            git.exec("reset", "-q", "--hard", base);
            git.exec("clean", "-fdxq");
        }
    }

    static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    static void commitAll(Git git, String message) {
        git.add(".");
        git.commit(message);
    }

    /** The built-in defaults with some keys changed: {@code config(repo, "precheck.timeoutMinutes", 1)}. */
    static Config config(Path repo, Object... keyValues) {
        Map<String, Object> map = Config.load(repo, Locations.of(null, null)).toMap();
        for (int i = 0; i < keyValues.length; i += 2) {
            put(map, (String) keyValues[i], keyValues[i + 1]);
        }
        return Config.of(map, Map.of(), Map.of());
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> root, String path, Object value) {
        String[] parts = path.split("\\.");
        Map<String, Object> cur = root;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = cur.get(parts[i]);
            if (!(next instanceof Map)) {
                next = new LinkedHashMap<String, Object>();
                cur.put(parts[i], next);
            }
            cur = (Map<String, Object>) next;
        }
        cur.put(parts[parts.length - 1], value);
    }

    // ---- logs ----

    static final String LOG_GREEN = """
            [INFO] Scanning for projects...
            [INFO] --- clean:3.2.0:clean (default-clean) @ svc ---
            [INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---
            [INFO] --- surefire:3.5.4:test (default-test) @ svc ---
            [INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
            WARNING: A terminally deprecated method in sun.misc.Unsafe has been called
            WARNING: sun.misc.Unsafe::objectFieldOffset has been called by com.example.Foo
            [INFO] BUILD SUCCESS
            """;

    static final String LOG_COMPILE = """
            [INFO] --- maven-compiler-plugin:3.11.0:compile (default-compile) @ svc ---
            [ERROR] COMPILATION ERROR :
            [ERROR] /x/src/main/java/A.java:[3,9] cannot find symbol
            [INFO] BUILD FAILURE
            [ERROR] Failed to execute goal org.apache.maven.plugins:maven-compiler-plugin:3.11.0:compile (default-compile) on project svc: Compilation failure
            [ERROR] -> [Help 1]
            """;

    static final String LOG_TEST = """
            [INFO] --- compiler:3.14.0:compile (default-compile) @ svc ---
            [INFO] --- surefire:3.5.4:test (default-test) @ svc ---
            [ERROR] Tests run: 3, Failures: 1, Errors: 0, Skipped: 0
            [INFO] BUILD FAILURE
            [ERROR] Failed to execute goal org.apache.maven.plugins:maven-surefire-plugin:3.5.4:test (default-test) on project svc: There are test failures.
            """;

    static final String LOG_DEPENDENCY = """
            [INFO] Scanning for projects...
            [INFO] --- clean:3.2.0:clean (default-clean) @ svc ---
            [INFO] BUILD FAILURE
            [ERROR] Failed to execute goal on project svc: Could not resolve dependencies for project t:svc:jar:1: Could not transfer artifact org.x:y:pom:1 from/to central (https://mirror.invalid/maven): Connect to mirror.invalid failed: Connection refused
            """;

    // ---- reports ----

    /** A Surefire report file; each case is {@code name} (passed), {@code name:failure:message}, {@code name:error:message} or {@code name:skipped}. */
    static void report(Path repo, String dir, String classname, String... cases) throws IOException {
        StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<testsuite name=\"" + classname + "\" tests=\"" + cases.length + "\">\n");
        for (String c : cases) {
            String[] p = c.split(":", 3);
            x.append("  <testcase name=\"").append(p[0]).append("\" classname=\"").append(classname).append("\" time=\"0.01\"");
            if (p.length == 1) {
                x.append("/>\n");
            } else if (p[1].equals("skipped")) {
                x.append("><skipped/></testcase>\n");
            } else {
                x.append("><").append(p[1]).append(" message=\"").append(p.length > 2 ? p[2] : "").append("\" type=\"AssertionError\">stack\n</")
                        .append(p[1]).append("></testcase>\n");
            }
        }
        x.append("</testsuite>\n");
        write(repo.resolve(dir).resolve("target/surefire-reports/TEST-" + classname + ".xml"), x.toString());
    }

    static void calls(Path repo, String module, String... lines) throws IOException {
        write(repo.resolve(module).resolve("target/aisdlc/contract-calls.jsonl"), String.join("\n", lines) + "\n");
    }

    static String call(String method, String path, int status, boolean valid, String test) {
        return "{\"method\":\"" + method + "\",\"path\":\"" + path + "\",\"status\":" + status + ",\"valid\":" + valid
                + ",\"violations\":" + (valid ? "[]" : "[\"missing orderId\"]") + ",\"test\":\"" + test + "\"}";
    }

    /** A contract: one server with a base path, a templated path, a 4XX response and a default response. */
    static final String CONTRACT = """
            openapi: 3.0.3
            info: { title: Orders, version: "1" }
            servers:
              - url: https://api.example.test/api
            paths:
              /v1/orders/{orderId}/status:
                get:
                  operationId: getOrderStatus
                  responses:
                    "200": { description: ok }
                    "404": { description: not found }
                    "4XX": { description: other client error }
                    default: { description: error }
              /v1/orders:
                post:
                  operationId: createOrder
                  responses:
                    "201": { description: created }
              /v1/orders/search:
                get:
                  operationId: searchOrders
                  responses:
                    "200": { description: ok }
            """;

    /** Pins {@link #CONTRACT} as {@code orders-api} and generates its effective contract, as the jar does. */
    static void effectiveContract(Path repo) throws IOException {
        Path source = repo.resolve("target/contract-source/orders-api.yaml");
        write(source, CONTRACT);
        aisdlc.core.Config onConfig = config(repo, "contract.tests", "on");
        new aisdlc.contract.ContractPin(repo, aisdlc.core.Clock.system(), onConfig).pin(source, "orders-api", null);
    }

    // ---- the scripted Maven ----

    /** Plays the scripted runs in order. Each run can change files first (reports, calls) and says what it printed. */
    static final class FakeMaven implements ProcessRunner {

        record Script(int exit, boolean timedOut, String output, Consumer<ProcessRunner.Request> effect) {
        }

        final List<ProcessRunner.Request> requests = new ArrayList<>();
        private final Deque<Script> scripts = new ArrayDeque<>();
        /** Lines the listener had when the process was still "running" (for the streaming test). */
        Consumer<String> beforeEnd;

        FakeMaven then(int exit, String output) {
            scripts.add(new Script(exit, false, output, null));
            return this;
        }

        FakeMaven then(int exit, String output, Consumer<ProcessRunner.Request> effect) {
            scripts.add(new Script(exit, false, output, effect));
            return this;
        }

        FakeMaven thenTimeout(String output) {
            scripts.add(new Script(-1, true, output, null));
            return this;
        }

        int runs() {
            return requests.size();
        }

        ProcessRunner.Request last() {
            return requests.get(requests.size() - 1);
        }

        @Override
        public Result run(Request r) {
            requests.add(r);
            Script s = scripts.poll();
            if (s == null) {
                throw new AssertionError("no scripted run left for " + r.command());
            }
            if (r.onStart() != null) {
                r.onStart().accept(4242);
            }
            if (s.effect() != null) {
                s.effect().accept(r);
            }
            List<String> lines = s.output().isEmpty() ? List.of() : List.of(s.output().split("\n", -1));
            StringBuilder log = new StringBuilder();
            for (int i = 0; i < lines.size(); i++) {
                if (i == lines.size() - 1 && lines.get(i).isEmpty()) {
                    break;
                }
                log.append(lines.get(i)).append('\n');
                if (r.listener() != null) {
                    r.listener().line(lines.get(i));
                }
            }
            if (r.logFile() != null) {
                try {
                    Files.createDirectories(r.logFile().getParent());
                    Files.writeString(r.logFile(), log.toString(), StandardCharsets.UTF_8);
                } catch (IOException e) {
                    throw new AssertionError(e);
                }
            }
            return new Result(s.timedOut() ? -1 : s.exit(), s.timedOut(), null, 1500, s.output(), "", lines.size());
        }
    }
}
