package aisdlc.build;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.regex.Pattern;

/**
 * One pass over a Maven log, line by line (the log is never held whole), noting what table 9.3 of the spec needs: the
 * first compiler plugin line, a wrapper or Java problem, a dependency problem, a JVM crash, a compilation error and
 * test failures. Lines that start with {@code [WARNING]}, {@code [INFO]} or {@code [DEBUG]} never count as errors.
 */
public final class LogScan {

    /** How many {@code [ERROR]} lines are kept for the excerpt. */
    public static final int MAX_ERROR_LINES = 80;
    private static final int TAIL_LINES = 40;

    private static final Pattern COMPILER_HEADER =
            Pattern.compile("^(\\[\\w+\\]\\s*)?---\\s+(maven-)?compiler(-plugin)?[:\\s@]");
    private static final Pattern COMPILE_GOAL_FAILED =
            Pattern.compile("Failed to execute goal\\s+\\S*compiler\\S*:(testCompile|compile)\\b");
    private static final Pattern TEST_GOAL_FAILED =
            Pattern.compile("Failed to execute goal\\s+\\S*(surefire|failsafe)\\S*:");
    private static final Pattern TESTS_RUN_FAILED =
            Pattern.compile("Tests run:\\s*\\d+,\\s*Failures:\\s*(\\d+),\\s*Errors:\\s*(\\d+)");
    private static final Pattern PLUGIN_UNRESOLVED = Pattern.compile("Plugin\\s.*could not be resolved");
    private static final Pattern WRAPPER_PROBLEM = Pattern.compile(
            "(?i)JAVA_HOME (environment variable )?(is )?(not (defined|set)|.*not defined correctly)"
                    + "|Error: JAVA_HOME"
                    + "|'java' is not recognized"
                    + "|\\bjava: (command )?not found"
                    + "|Unable to locate a Java Runtime"
                    + "|No Java runtime present"
                    + "|mvnw(\\.cmd)?: (command )?not found"
                    + "|'mvnw(\\.cmd)?' is not recognized"
                    + "|Could not find or load main class org\\.apache\\.maven\\.wrapper"
                    + "|org\\.apache\\.maven\\.wrapper\\S*(Exception|Error)"
                    + "|Cannot (download|access) .*maven.*(distribution|bin\\.zip)");

    public boolean compilerLine;
    public boolean wrapperProblem;
    public boolean dependencyProblem;
    public boolean jvmCrash;
    public boolean outOfMemory;
    public boolean compilationError;
    public boolean testFailure;
    public boolean buildFailure;

    /** The first line of each kind of finding (trimmed), for summaries; null when none. */
    public String wrapperLine;
    public String dependencyLine;
    public String jvmLine;
    public String compileLine;

    /** The first {@link #MAX_ERROR_LINES} {@code [ERROR]} lines, without Maven's help lines. */
    public final List<String> errorLines = new ArrayList<>();
    /** The last lines of the log. */
    public final Deque<String> tail = new ArrayDeque<>();
    public long lines;

    private LogScan() {
    }

    public static LogScan scan(Path log) {
        LogScan s = new LogScan();
        try (BufferedReader r = Files.newBufferedReader(log, StandardCharsets.UTF_8)) {
            String line;
            while ((line = r.readLine()) != null) {
                s.accept(line);
            }
        } catch (IOException e) {
            // a missing or unreadable log gives an empty scan
        }
        return s;
    }

    public static LogScan scan(Iterable<String> lines) {
        LogScan s = new LogScan();
        for (String line : lines) {
            s.accept(line);
        }
        return s;
    }

    public static LogScan scanText(String text) {
        return scan(List.of(text.split("\r?\n", -1)));
    }

    private void accept(String line) {
        lines++;
        if (tail.size() == TAIL_LINES) {
            tail.removeFirst();
        }
        tail.addLast(line);
        String t = line.strip();
        boolean soft = t.startsWith("[WARNING]") || t.startsWith("[INFO]") || t.startsWith("[DEBUG]");
        if (!compilerLine && COMPILER_HEADER.matcher(t).find()) {
            compilerLine = true;
        }
        if (t.contains("BUILD FAILURE")) {
            buildFailure = true;
        }
        if (t.contains("hs_err_pid") || t.contains("The forked VM terminated without properly saying goodbye")) {
            jvmCrash = true;
            jvmLine = first(jvmLine, t);
        }
        if (t.contains("OutOfMemoryError")) {
            outOfMemory = true;
            jvmLine = first(jvmLine, t);
        }
        if (soft) {
            return;
        }
        if (WRAPPER_PROBLEM.matcher(t).find()) {
            wrapperProblem = true;
            wrapperLine = first(wrapperLine, t);
        }
        if ((t.startsWith("[ERROR]") || t.startsWith("[FATAL]")) && isDependencyProblem(t)) {
            dependencyProblem = true;
            dependencyLine = first(dependencyLine, t);
        }
        if (t.contains("COMPILATION ERROR") || COMPILE_GOAL_FAILED.matcher(t).find()) {
            compilationError = true;
            compileLine = first(compileLine, t);
        }
        if (TEST_GOAL_FAILED.matcher(t).find() || t.contains("There are test failures")
                || t.startsWith("[ERROR] Failures:") || t.startsWith("[ERROR] Errors:") || t.startsWith("[ERROR] Tests in error")
                || t.startsWith("Failed tests:") || t.startsWith("Tests in error:") || failedCounts(t)) {
            testFailure = true;
        }
        if (t.startsWith("[ERROR]") && errorLines.size() < MAX_ERROR_LINES && !isHelp(t)) {
            errorLines.add(t);
        }
    }

    private static boolean failedCounts(String t) {
        var m = TESTS_RUN_FAILED.matcher(t);
        return m.find() && (!m.group(1).equals("0") || !m.group(2).equals("0"));
    }

    /**
     * Only Maven's own resolution lines count (review finding A8). A network word on its own, such as "Connection refused"
     * in a failing test's summary line, says nothing about the mirror.
     */
    private static boolean isDependencyProblem(String t) {
        return t.contains("Could not resolve dependencies") || t.contains("Could not transfer artifact")
                || t.contains("Could not transfer metadata") || t.contains("Non-resolvable parent POM")
                || t.contains("Non-resolvable import POM") || t.contains("Failed to read artifact descriptor")
                || t.contains("Failed to collect dependencies") || t.contains("artifacts could not be resolved")
                || t.contains("Unresolveable build extension") || PLUGIN_UNRESOLVED.matcher(t).find();
    }

    private static boolean isHelp(String t) {
        return t.contains("[Help ") || t.contains("To see the full stack trace") || t.contains("Re-run Maven using")
                || t.contains("For more information about the errors") || t.equals("[ERROR]");
    }

    private static String first(String current, String candidate) {
        return current != null ? current : candidate.length() > 300 ? candidate.substring(0, 300) : candidate;
    }

    /** The {@code [ERROR]} lines, else the last lines of the log, as one excerpt text (at most 80 lines). */
    public String excerpt() {
        List<String> use = !errorLines.isEmpty() ? errorLines : new ArrayList<>(tail);
        if (use.size() > MAX_ERROR_LINES) {
            use = use.subList(0, MAX_ERROR_LINES);
        }
        return String.join("\n", use);
    }
}
