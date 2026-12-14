package aisdlc.build;

import aisdlc.core.AisdlcException;
import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.LineListener;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Starts the Maven wrapper for a precheck or a test run (spec 9.1): resolves the command from the configuration,
 * sets {@code JAVA_HOME} from {@code build.javaHome}, streams the output to the log file and the listener, keeps the
 * {@code current.json} pointer while the run goes, and kills the process tree on timeout (the {@link ProcessRunner}
 * does that). The caller holds the {@link BuildLock}.
 */
final class MavenBuild {

    /** Characters allowed in a selector: Surefire's {@code -Dtest} syntax, and nothing a shell would act on. */
    private static final Pattern SELECTOR = Pattern.compile("^[A-Za-z0-9_.$#*,!+()\\[\\]-]+$");

    /**
     * One run. {@code command} is the logical command ({@code mvnw.cmd -B ...}, as written to the result file);
     * {@code problem} is set when Maven could not be started at all.
     */
    record Run(List<String> command, String javaHome, ProcessRunner.Result result, Path log, String problem) {

        boolean started() {
            return problem == null;
        }
    }

    private final Path root;
    private final Paths paths;
    private final Config config;
    private final ProcessRunner runner;
    private final Clock clock;
    private final boolean windows;

    MavenBuild(Path root, Config config, ProcessRunner runner, Clock clock, boolean windows) {
        this.root = root;
        this.paths = new Paths(root);
        this.config = config;
        this.runner = runner;
        this.clock = clock;
        this.windows = windows;
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows");
    }

    /** Characters the Windows command shell acts on when it runs {@code mvnw.cmd}, and line breaks. */
    private static final Pattern SHELL_CHARACTERS = Pattern.compile("[&|<>^%\"\\r\\n]");

    /**
     * Review finding A3: {@code precheck.command} and {@code test.command} run only the service's Maven wrapper. The first
     * element must be {@code {mvnw}}, and no argument may carry a character the command shell acts on (it runs
     * {@code mvnw.cmd}). Exit 2 otherwise; nothing is started.
     */
    static void requireWrapperCommand(String key, List<String> template) {
        if (template.isEmpty() || !template.get(0).equals("{mvnw}")) {
            throw AisdlcException.usage("config key " + key + " must start with {mvnw}: aisdlc runs only the service's Maven "
                    + "wrapper, found '" + (template.isEmpty() ? "" : template.get(0)) + "'");
        }
        for (String part : template.subList(1, template.size())) {
            if (SHELL_CHARACTERS.matcher(part).find()) {
                throw AisdlcException.usage("config key " + key + " has an argument with a character the command shell acts "
                        + "on: '" + part.replace("\r", "\\r").replace("\n", "\\n") + "'; it must run {mvnw} and nothing else");
            }
        }
    }

    /** A selector is safe to pass on the command line; exit 2 when it is not. */
    static String requireSelector(String selector) {
        if (selector == null || selector.isBlank()) {
            return null;
        }
        String s = selector.strip();
        if (!SELECTOR.matcher(s).matches()) {
            throw AisdlcException.usage("the test selector '" + selector + "' has characters that are not allowed; use a class "
                    + "name, Class#method, or a pattern with * and commas");
        }
        return s;
    }

    /** The command as it is recorded: {@code {mvnw}} replaced by {@code mvnw.cmd} (Windows) or {@code ./mvnw}; {@code {selector}} filled in or its argument left out. */
    List<String> logicalCommand(List<String> template, String selector) {
        List<String> out = new ArrayList<>();
        for (String part : template) {
            if (part.contains("{selector}")) {
                if (selector != null) {
                    out.add(part.replace("{selector}", selector));
                }
            } else {
                out.add(part.replace("{mvnw}", windows ? "mvnw.cmd" : "./mvnw"));
            }
        }
        return out;
    }

    Run run(String kind, String feature, String id, List<String> template, String selector, int timeoutMinutes,
            LineListener listener, RunObserver observer) {
        List<String> logical = logicalCommand(template, selector);
        String javaHome = config.getString("build.javaHome", "");
        String effectiveJavaHome = javaHome.isBlank() ? System.getenv("JAVA_HOME") : javaHome;
        boolean usesWrapper = !template.isEmpty() && template.get(0).equals("{mvnw}");
        Path log = paths.buildLog(feature, id);
        List<String> actual = new ArrayList<>(logical);
        if (usesWrapper) {
            Path script = root.resolve(windows ? "mvnw.cmd" : "mvnw");
            if (!Files.isRegularFile(script)) {
                return new Run(logical, effectiveJavaHome, null, null, LogVerdict.HINT_WRAPPER);
            }
            if (windows || Files.isExecutable(script)) {
                actual.set(0, script.toString());
            } else {
                actual.set(0, "sh");
                actual.add(1, script.toString());
            }
        }
        Map<String, String> env = new LinkedHashMap<>();
        if (!javaHome.isBlank()) {
            env.put("JAVA_HOME", javaHome);
        }
        CurrentBuild pointer = new CurrentBuild(id, kind, feature, paths.rel(log), clock.iso(), ProcessHandle.current().pid());
        pointer.write(paths.currentBuild());
        java.util.concurrent.atomic.AtomicBoolean told = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            ProcessRunner.Request req = ProcessRunner.Request.of(actual, root, Duration.ofMinutes(Math.max(1, timeoutMinutes)))
                    .withEnv(env)
                    .withLog(log)
                    .withListener(listener)
                    .withOnStart(pid -> {
                        pointer.withPid(pid).write(paths.currentBuild());
                        told.set(true);
                        observer.started(kind, id, pid);
                    });
            ProcessRunner.Result result = runner.run(req);
            if (!told.get() && !result.notStarted()) {
                observer.started(kind, id, pointer.pid());
            }
            if (result.notStarted()) {
                return new Run(logical, effectiveJavaHome, result, log,
                        "Maven could not be started: " + result.startError() + (usesWrapper ? " (" + LogVerdict.HINT_WRAPPER + ")" : ""));
            }
            return new Run(logical, effectiveJavaHome, result, log, null);
        } finally {
            CurrentBuild.delete(paths.currentBuild());
            observer.finished(kind, id);
        }
    }
}
