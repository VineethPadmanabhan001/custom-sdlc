package aisdlc.deps;

import aisdlc.core.Config;
import aisdlc.core.ProcessRunner;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maven, as the dependency map and {@code doctor --probe} check 19 use it: the repo's wrapper (else {@code mvn}), run
 * through a {@link ProcessRunner}, with {@code docs api}'s route for single artifacts ({@code dependency:get ...
 * -Dtransitive=false}, then the file read in place from the local Maven repository). All traffic is Maven's: this class
 * opens no connection.
 *
 * <p>The wrapper and the local repository are found the way {@code docs api} finds them ({@code aisdlc.docs.MavenLocator},
 * which is not public, so its two rules are repeated here). {@code build.javaHome}, when set, becomes {@code JAVA_HOME},
 * as for the service build.
 */
public final class Maven {

    /** A group or artifact ID the map accepts: nothing a shell or a path could act on. */
    public static final Pattern PART = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.\\-]*");
    /** A version the map accepts. */
    public static final Pattern VERSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.+\\-]*");

    static final Duration VERSION_TIMEOUT = Duration.ofMinutes(2);
    static final Duration GET_TIMEOUT = Duration.ofMinutes(5);
    static final Duration TREE_TIMEOUT = Duration.ofMinutes(10);

    private static final Pattern LOCAL_REPOSITORY = Pattern.compile("<localRepository>\\s*([^<]+?)\\s*</localRepository>");
    private static final Pattern REPO_LOCAL_OPTION = Pattern.compile("-Dmaven\\.repo\\.local=(\\S+)");
    private static final Pattern JAVA_LINE = Pattern.compile("(?m)^Java version:\\s*([^,\\s]+)[^\\n]*?runtime:\\s*(.+?)\\s*$");
    /** Characters {@code cmd.exe} acts on when it runs {@code mvnw.cmd}. */
    private static final Pattern SHELL_CHARS = Pattern.compile("[&|<>^%\"\\r\\n]");

    private final Path repoRoot;
    private final ProcessRunner runner;
    private final String mvnw;
    private final List<Path> localRepos;
    private final String javaHome;
    private Jdk jdk;

    /**
     * @param mvnw       the Maven command (the wrapper's absolute path, or {@code mvn})
     * @param localRepos where the local Maven repository may be, most likely first
     * @param javaHome   {@code JAVA_HOME} for Maven, or null to leave the environment alone
     */
    public Maven(Path repoRoot, ProcessRunner runner, String mvnw, List<Path> localRepos, String javaHome) {
        this.repoRoot = repoRoot;
        this.runner = runner;
        this.mvnw = mvnw;
        this.localRepos = List.copyOf(localRepos);
        this.javaHome = javaHome == null || javaHome.isBlank() ? null : javaHome;
    }

    /** Maven for a repo: its wrapper, the local repositories {@code docs api} looks in, {@code build.javaHome}. */
    public static Maven forRepo(Path repoRoot, Config config, ProcessRunner runner) {
        return new Maven(repoRoot, runner, mvnw(repoRoot, System.getenv("PATH")), localRepositories(repoRoot),
                config == null ? null : config.getString("build.javaHome", ""));
    }

    public Path repoRoot() {
        return repoRoot;
    }

    public List<Path> localRepos() {
        return localRepos;
    }

    /** The runner Maven runs through; {@code javap} runs through it too. */
    public ProcessRunner runner() {
        return runner;
    }

    // ---- where things are ----

    /** The repo's Maven wrapper (absolute path), else {@code mvn} from the process's {@code PATH}. */
    public static String mvnw(Path repoRoot) {
        return mvnw(repoRoot, System.getenv("PATH"));
    }

    /**
     * The repo's Maven wrapper (absolute path), else {@code mvn} found on {@code pathValue} (absolute path: on Windows a
     * bare {@code mvn} does not start {@code mvn.cmd}), else {@code mvn}.
     */
    public static String mvnw(Path repoRoot, String pathValue) {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path wrapper = repoRoot.resolve(windows ? "mvnw.cmd" : "mvnw");
        if (Files.isRegularFile(wrapper)) {
            return wrapper.toAbsolutePath().toString();
        }
        if (pathValue != null) {
            for (String dir : pathValue.split(windows ? ";" : java.io.File.pathSeparator)) {
                String d = dir.strip().replace("\"", "");
                if (d.isEmpty()) {
                    continue;
                }
                for (String name : windows ? List.of("mvn.cmd", "mvn.bat", "mvn.exe") : List.of("mvn")) {
                    try {
                        Path p = Path.of(d).resolve(name);
                        if (Files.isRegularFile(p)) {
                            return p.toAbsolutePath().toString();
                        }
                    } catch (RuntimeException e) {
                        // a bad PATH entry: skip it
                    }
                }
            }
        }
        return "mvn";
    }

    /** {@code .mvn/maven.config}, then {@code ~/.m2/settings.xml}, then {@code ~/.m2/repository}. */
    public static List<Path> localRepositories(Path repoRoot) {
        List<Path> out = new ArrayList<>();
        String fromConfig = firstMatch(repoRoot.resolve(".mvn").resolve("maven.config"), REPO_LOCAL_OPTION);
        if (fromConfig != null) {
            out.add(resolve(repoRoot, fromConfig));
        }
        String home = System.getProperty("user.home");
        if (home != null) {
            Path m2 = Path.of(home).resolve(".m2");
            String fromSettings = firstMatch(m2.resolve("settings.xml"), LOCAL_REPOSITORY);
            if (fromSettings != null) {
                out.add(resolve(repoRoot, fromSettings.replace("${user.home}", home)));
            }
            out.add(m2.resolve("repository"));
        }
        return out;
    }

    private static Path resolve(Path base, String text) {
        return base.resolve(text.replace("\"", "")).normalize();
    }

    private static String firstMatch(Path file, Pattern pattern) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            Matcher m = pattern.matcher(Files.readString(file, StandardCharsets.UTF_8));
            return m.find() ? m.group(1) : null;
        } catch (IOException e) {
            return null;
        }
    }

    /** The file of an artifact in the local Maven repository, or null when it is not there. */
    public Path locate(Coords c, String classifier, String extension) {
        String file = c.artifactId() + "-" + c.version() + (classifier == null ? "" : "-" + classifier) + "." + extension;
        String rel = c.groupId().replace('.', '/') + "/" + c.artifactId() + "/" + c.version() + "/" + file;
        for (Path repo : localRepos) {
            Path p = repo.resolve(rel);
            if (Files.isRegularFile(p)) {
                return p;
            }
        }
        return null;
    }

    // ---- runs ----

    /** One Maven run in {@code workDir}. A run that would hand {@code cmd.exe} a character it acts on is not started. */
    public ProcessRunner.Result run(List<String> args, Path workDir, Duration timeout) {
        List<String> command = new ArrayList<>();
        command.add(mvnw);
        command.addAll(args);
        String lower = mvnw.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            for (String a : args) {
                if (SHELL_CHARS.matcher(a).find()) {
                    return ProcessRunner.Result.notStarted("an argument holds a character the Windows command shell acts on");
                }
            }
        }
        ProcessRunner.Request request = ProcessRunner.Request.of(command, workDir, timeout);
        if (javaHome != null) {
            request = request.withEnv("JAVA_HOME", javaHome);
        }
        return runner.run(request);
    }

    /** What one {@code dependency:get} gave. */
    public enum Fetch {
        /** The file is in the local repository (it was there, or Maven fetched it). */
        FOUND,
        /** Maven ran, but the artifact did not resolve (not on the mirror). */
        NOT_FOUND,
        /** Maven did not run, or did not finish in time: nothing more should be asked of it in this run. */
        NOT_RUN
    }

    /** The outcome of {@link #fetch}: the file when found, and a short reason otherwise. */
    public record Fetched(Fetch fetch, Path file, String reason) {

        public boolean found() {
            return fetch == Fetch.FOUND;
        }
    }

    /**
     * The artifact's file, from the local repository when it is there (a release never changes), else through
     * {@code dependency:get -Dartifact=g:a:v:ext[:classifier] -Dtransitive=false}. A {@code -SNAPSHOT} is always fetched.
     */
    public Fetched fetch(Coords c, String classifier, String extension) {
        if (!c.snapshot()) {
            Path there = locate(c, classifier, extension);
            if (there != null) {
                return new Fetched(Fetch.FOUND, there, null);
            }
        }
        ProcessRunner.Result r = get(c, classifier, extension, repoRoot);
        if (!r.ok()) {
            return new Fetched(r.notStarted() || r.timedOut() ? Fetch.NOT_RUN : Fetch.NOT_FOUND, null, describe(r));
        }
        Path p = locate(c, classifier, extension);
        return p != null ? new Fetched(Fetch.FOUND, p, null)
                : new Fetched(Fetch.NOT_FOUND, null, "Maven fetched it, but it is not in the local repository");
    }

    /** {@code dependency:get} of one artifact, run in {@code workDir}; nothing is read afterwards. */
    public ProcessRunner.Result get(Coords c, String classifier, String extension, Path workDir) {
        String artifact = c.groupId() + ":" + c.artifactId() + ":" + c.version() + ":" + extension
                + (classifier == null ? "" : ":" + classifier);
        return run(List.of("-B", "-q", "dependency:get", "-Dartifact=" + artifact, "-Dtransitive=false"), workDir, GET_TIMEOUT);
    }

    /** The JDK Maven runs on, from {@code mvn -v} (T-29), asked once. */
    public Jdk jdk() {
        if (jdk == null) {
            jdk = readJdk(run(List.of("-B", "-v"), repoRoot, VERSION_TIMEOUT));
        }
        return jdk;
    }

    /** The JDK of a {@code mvn -v} answer: its version, its folder and the {@code javap} in it (null when there is none). */
    public record Jdk(boolean mavenRan, String javaVersion, Path runtime, Path javap, String problem) {
    }

    static Jdk readJdk(ProcessRunner.Result r) {
        if (!r.ok()) {
            return new Jdk(false, null, null, null, "Maven did not answer `mvn -v` (" + describe(r) + ")");
        }
        Matcher m = JAVA_LINE.matcher(r.out().replace("\r", ""));
        if (!m.find()) {
            return new Jdk(true, null, null, null, "`mvn -v` names no Java runtime");
        }
        Path runtime;
        try {
            runtime = Path.of(m.group(2).strip());
        } catch (RuntimeException e) {
            return new Jdk(true, m.group(1), null, null, "`mvn -v` names a Java runtime that is not a path");
        }
        Path javap = findJavap(runtime);
        return new Jdk(true, m.group(1), runtime, javap, javap == null ? "the JDK Maven runs on has no javap" : null);
    }

    /** {@code <runtime>\bin\javap}, or one folder up for a Java 8 runtime ({@code <jdk>\jre}). */
    static Path findJavap(Path runtime) {
        List<Path> homes = new ArrayList<>(List.of(runtime));
        if (runtime.getParent() != null && runtime.getFileName() != null && runtime.getFileName().toString().equalsIgnoreCase("jre")) {
            homes.add(runtime.getParent());
        }
        for (Path home : homes) {
            for (String name : List.of("javap.exe", "javap")) {
                Path p = home.resolve("bin").resolve(name);
                if (Files.isRegularFile(p)) {
                    return p;
                }
            }
        }
        return null;
    }

    /** A short account of a failed run: the exit and the last error line, at most 200 characters. */
    public static String describe(ProcessRunner.Result r) {
        if (r.notStarted()) {
            return "Maven could not be started: " + r.startError();
        }
        if (r.timedOut()) {
            return "Maven did not finish in time";
        }
        String out = r.out() == null ? "" : r.out().replace("\r", "").strip();
        String last = null;
        for (String line : out.split("\n")) {
            String l = line.strip();
            if (l.startsWith("[ERROR]") && l.length() > "[ERROR]".length()) {
                last = l.substring("[ERROR]".length()).strip();
                break; // the first error line names the cause; later ones are Maven's advice
            }
        }
        String text = "exit " + r.exitCode() + (last == null || last.isEmpty() ? "" : ": " + last);
        return text.length() > 200 ? text.substring(0, 200) : text;
    }
}
