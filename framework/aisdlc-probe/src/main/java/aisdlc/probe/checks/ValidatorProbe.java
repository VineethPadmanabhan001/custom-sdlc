package aisdlc.probe.checks;

import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.install.Executables;
import aisdlc.probe.Compat;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Check 17: do the contract validator, Spring Boot 4 and JDK 25 work together here, through the Maven mirror? Copies
 * {@code <platform home>\probes\validator-probe} into the run folder (the platform home may be read-only), resolves its
 * dependencies, and runs {@code mvn -q test}. Maven goes through the mirror only. Three steps, so the evidence says
 * which one broke: the Java that Maven runs on (JDK 25 is needed), the resolution (the mirror lacks a version), or the
 * test itself (the validator and Spring Boot 4 do not work together).
 *
 * <p>{@code build.javaHome} (platform.yaml), when set, is passed as {@code JAVA_HOME}. The versions come from
 * {@code compatibility.yaml}: the validator as {@code -Dswagger-request-validator.version}, Spring Boot in the copy's POM.
 */
final class ValidatorProbe extends BaseProbe {

    private static final Pattern JAVA_VERSION = Pattern.compile("Java version:\\s*(\\d+)");
    private static final Pattern PARENT_VERSION = Pattern.compile(
            "(<artifactId>spring-boot-starter-parent</artifactId>\\s*(?:<!--.*?-->\\s*)?<version>)[^<]+(</version>)",
            Pattern.DOTALL);
    private static final Pattern TESTS = Pattern.compile("tests=\"(\\d+)\"");
    private static final Pattern FAILURES = Pattern.compile("(?:failures|errors)=\"([1-9]\\d*)\"");

    ValidatorProbe() {
        super("17", "The contract validator works with Spring Boot 4 and JDK 25 through the mirror", Mode.AUTO);
    }

    @Override
    public String waitNote() {
        return "Maven resolves Spring Boot 4 and the validator through the mirror, then tests; this can take several minutes";
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        Path source = ctx.locations().platformFile("probes/validator-probe");
        if (source == null || !Files.isDirectory(source)) {
            return Outcome.fail("the platform home has no probes/validator-probe (is AISDLC_HOME set?)");
        }
        String path = ctx.env().env().apply("PATH") != null ? ctx.env().env().apply("PATH") : ctx.env().env().apply("Path");
        Path mvn = Executables.find("mvn", path);
        if (mvn == null) {
            return Outcome.fail("mvn is not on the PATH");
        }
        Compat compat = Compat.read(ctx.locations());
        String javaHome = ctx.config().getString("build.javaHome");
        List<String> launch = Executables.launch(mvn);

        // 1. the Java Maven runs on
        ProcessRunner.Result version = run(ctx, "mvn-version", launch, List.of("-B", "-v"), ctx.runDir(), javaHome, Duration.ofSeconds(ctx.tuning().commandSeconds()));
        Matcher m = JAVA_VERSION.matcher(version.out());
        if (!version.ok() || !m.find()) {
            return Outcome.fail("`mvn -v` did not answer with a Java version (" + lastLine(version) + ")");
        }
        int java = Integer.parseInt(m.group(1));
        if (java != compat.serviceJava()) {
            return Outcome.fail("Maven runs on Java " + java + ", the service build needs " + compat.serviceJava()
                    + ": set build.javaHome in platform.yaml (or JAVA_HOME) to a JDK " + compat.serviceJava() + ". The test was not run.");
        }

        Path copy = ctx.runDir().resolve("validator-probe");
        try {
            copyTree(source, copy);
            Path pom = copy.resolve("pom.xml");
            String text = TextFiles.read(pom);
            TextFiles.write(pom, PARENT_VERSION.matcher(text).replaceFirst("$1" + compat.springBoot() + "$2"));
        } catch (IOException | RuntimeException e) {
            return Outcome.fail("the probe project could not be copied: " + e.getClass().getSimpleName());
        }
        Duration limit = Duration.ofMinutes(ctx.tuning().mavenMinutes());
        String sb = compat.springBoot();
        String val = compat.validator();

        // 2. resolution through the mirror
        ProcessRunner.Result resolve = run(ctx, "resolve", launch, List.of("-B", "-q", "-ntp", "dependency:resolve",
                "-Dswagger-request-validator.version=" + val), copy, javaHome, limit);
        if (!resolve.ok()) {
            return Outcome.fail("Maven could not resolve Spring Boot " + sb + " and validator " + val + " through the mirror ("
                    + (resolve.timedOut() ? "timed out" : lastLine(resolve)) + "). Ask for the versions on the mirror, or change"
                    + " the versions in compatibility.yaml.");
        }
        // 3. the test
        ProcessRunner.Result test = run(ctx, "test", launch, List.of("-B", "-q", "-ntp", "test", "-Dswagger-request-validator.version=" + val),
                copy, javaHome, limit);
        int tests = surefireTests(copy);
        if (!test.ok() || failed(copy)) {
            return Outcome.fail("the probe test failed on JDK " + java + " with Spring Boot " + sb + " and validator " + val + " ("
                    + (test.timedOut() ? "timed out" : lastLine(test)) + "). Fallback of design check 17: a thin adapter of our own"
                    + " calls the validator's core module, which does not depend on Spring.");
        }
        return Outcome.pass(tests + " tests passed on JDK " + java + " with Spring Boot " + sb + " and validator " + val
                + ", all resolved through the mirror");
    }

    private static ProcessRunner.Result run(ProbeContext ctx, String logName, List<String> launch, List<String> args, Path dir, String javaHome,
                                            Duration limit) {
        List<String> cmd = new ArrayList<>(launch);
        cmd.addAll(args);
        ProcessRunner.Request req = ProcessRunner.Request.of(cmd, dir, limit).withLog(ctx.runDir().resolve("logs")
                .resolve("check17-" + logName + ".log"));
        if (javaHome != null && !javaHome.isBlank()) {
            req = req.withEnv("JAVA_HOME", javaHome);
        }
        return ctx.runner().run(req);
    }

    private static String lastLine(ProcessRunner.Result r) {
        if (r.notStarted()) {
            return "could not be started";
        }
        String out = r.out() == null ? "" : r.out().strip();
        if (out.isEmpty()) {
            return "exit " + r.exitCode();
        }
        String[] lines = out.split("\n");
        String last = lines[lines.length - 1].strip();
        return last.length() > 120 ? last.substring(0, 120) : last;
    }

    private static int surefireTests(Path copy) {
        int total = 0;
        for (Path f : reports(copy)) {
            Matcher m = TESTS.matcher(TextFiles.read(f));
            if (m.find()) {
                total += Integer.parseInt(m.group(1));
            }
        }
        return total;
    }

    private static boolean failed(Path copy) {
        for (Path f : reports(copy)) {
            if (FAILURES.matcher(TextFiles.read(f)).find()) {
                return true;
            }
        }
        return false;
    }

    private static List<Path> reports(Path copy) {
        Path dir = copy.resolve("target").resolve("surefire-reports");
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().startsWith("TEST-") && p.toString().endsWith(".xml")).toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path rel = from.relativize(p);
                if (rel.toString().startsWith("target")) {
                    continue;
                }
                Path out = to.resolve(rel.toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(p, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }
}
