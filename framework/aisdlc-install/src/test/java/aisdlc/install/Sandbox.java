package aisdlc.install;

import aisdlc.core.Clock;
import aisdlc.core.Git;
import aisdlc.core.InstallInfo;
import aisdlc.core.UserHome;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * A whole machine in a temp folder: user home, profile, a fake CLI runner, a fake user environment. Nothing in it
 * reaches the real machine.
 */
final class Sandbox {

    static final Path PLATFORM = Path.of("..", "platform").toAbsolutePath().normalize();
    /** The release the real platform folder names: a healthy install has the same. */
    static final String RELEASE = String.valueOf(aisdlc.core.Json.readYamlMap(PLATFORM.resolve("compatibility.yaml")).get("release"));
    static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");

    final Path root;
    final Path userHomeDir;
    final Path profile;
    final Path work;
    final Path binDirOnPath;
    final FakeRunner runner = new FakeRunner();
    final MemoryUserEnvironment userEnv = new MemoryUserEnvironment();
    final Map<String, String> envMap = new HashMap<>();
    final StringWriter output = new StringWriter();
    ProtocolPing ping = launch -> ProtocolPing.Result.ok(3);
    ProcessLister processes = List::of;
    /** The process IDs that are alive, as the UI's {@code instance.json} sees them. */
    final java.util.Set<Long> alive = new java.util.HashSet<>();
    int javaFeature = 21;
    Clock clock = Clock.fixed(NOW);

    Sandbox(Path root) {
        this.root = root;
        this.userHomeDir = root.resolve("uh");
        this.profile = root.resolve("profile");
        this.work = root.resolve("work");
        this.binDirOnPath = root.resolve("jdk").resolve("bin");
        try {
            Files.createDirectories(work);
            Files.createDirectories(profile);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        FakeRunner.touch(binDirOnPath.resolve("java.exe"), "");
        FakeRunner.touch(binDirOnPath.resolve("java"), "");
        // the UI's locator (14.4, 5.2) finds the CLI on the PATH: a file of the right name; the fake runner answers for it
        FakeRunner.touch(binDirOnPath.resolve("copilot.exe"), "");
        envMap.put("PATH", binDirOnPath.toString());
        envMap.put("COPILOT_HOME", profile.resolve(".copilot").toString());
        envMap.put("USERPROFILE", profile.toString());
    }

    UserHome userHome() {
        return UserHome.of(userHomeDir);
    }

    InstallEnvironment env() {
        return new InstallEnvironment(userHome(), profile, runner, userEnv, clock, envMap::get, List.of("copilot"),
                launch -> ping.ping(launch), lister(), javaFeature, work, new PrintWriter(output, true));
    }

    private ProcessLister lister() {
        return new ProcessLister() {
            @Override
            public List<Proc> copilotProcesses() {
                return processes.copilotProcesses();
            }

            @Override
            public boolean isAlive(long pid) {
                return alive.contains(pid);
            }
        };
    }

    /** A UI that is running: {@code ui/instance.json} names this process, and the fake process list says it is alive. */
    void runningUi(long pid, int port) {
        FakeRunner.touch(userHome().uiInstanceFile(), "{ \"pid\": " + pid + ", \"port\": " + port
                + ", \"version\": \"0.1.0\", \"startedAt\": \"2026-12-13T09:00:00Z\" }\n");
        alive.add(pid);
    }

    /** A jar of aisdlc-ui whose manifest names this version, as the Spring Boot repackage writes it. */
    static void uiJar(Path file, String version) {
        try {
            Files.createDirectories(file.getParent());
            java.util.jar.Manifest mf = new java.util.jar.Manifest();
            mf.getMainAttributes().put(java.util.jar.Attributes.Name.MANIFEST_VERSION, "1.0");
            mf.getMainAttributes().putValue("Implementation-Title", "aisdlc-ui");
            mf.getMainAttributes().putValue("Implementation-Version", version);
            try (java.util.jar.JarOutputStream out = new java.util.jar.JarOutputStream(Files.newOutputStream(file), mf)) {
                out.flush();
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    String said() {
        return output.toString();
    }

    /** Hand-rolled result of a good setup (no setup run, so a doctor test is fast): everything a check looks at is in place. */
    Path healthy() {
        Path home = userHomeDir.resolve(RELEASE);
        copy(PLATFORM, home);
        Path teamDir = profile.resolve(".aisdlc").resolve("teams").resolve("x");
        FakeRunner.touch(teamDir.resolve("team.yaml"), "branches:\n  prefix: team\n");
        FakeRunner.touch(userHomeDir.resolve("bin").resolve("aisdlc.jar"), "jar");
        FakeRunner.touch(userHomeDir.resolve("bin").resolve("aisdlc.cmd"), "cmd");
        uiJar(userHomeDir.resolve("bin").resolve("aisdlc-ui.jar"), RELEASE);
        userEnv.set("Path", "C:\\Windows;" + userHomeDir.resolve("bin"));
        userEnv.set("COPILOT_AUTO_UPDATE", "false");
        runner.installed.add("aisdlc");
        runner.installed.add("team-x");
        FakeRunner.touch(profile.resolve(".m2").resolve("settings.xml"),
                "<settings><mirrors><mirror><id>m</id><url>https://m.invalid/</url><mirrorOf>*</mirrorOf></mirror></mirrors></settings>");
        envMap.put("AISDLC_HOME", home.toString());
        envMap.put("AISDLC_TEAM_DIR", teamDir.toString());
        javaFeature = 17;
        InstallInfo r = new InstallInfo();
        r.version = RELEASE;
        r.platformHome = home.toString();
        r.jar = userHome().stableJar().toString();
        r.installedAt = "2026-12-13T10:00:00Z";
        r.source = "from";
        r.team = new InstallInfo.Team();
        r.team.name = "x";
        r.team.dir = teamDir.toString();
        r.team.tag = "v1.0.0";
        r.team.plugin = "team-x";
        for (String n : List.of("aisdlc", "team-x")) {
            InstallInfo.Plugin p = new InstallInfo.Plugin();
            p.name = n;
            p.folder = userHomeDir.resolve("plugins").resolve(n).toString();
            p.mode = "installed";
            p.at = "2026-12-13T10:00:00Z";
            r.putPlugin(p);
        }
        r.write(userHome().installJson());
        return home;
    }

    // ---- the three artefacts ---------------------------------------------------------------------------------------

    /** A folder with {@code aisdlc-platform-<v>.zip} (the real {@code platform/} folder), and two fake jars. */
    Path dist(String version) {
        return dist(version, UnaryOperator.identity());
    }

    Path dist(String version, UnaryOperator<String> platformYaml) {
        Path dir = root.resolve("dist-" + version);
        try {
            Files.createDirectories(dir);
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(dir.resolve("aisdlc-platform-" + version + ".zip")))) {
                try (Stream<Path> walk = Files.walk(PLATFORM)) {
                    for (Path p : (Iterable<Path>) walk::iterator) {
                        if (p.equals(PLATFORM)) {
                            continue;
                        }
                        String name = PLATFORM.relativize(p).toString().replace('\\', '/');
                        if (Files.isDirectory(p)) {
                            zip.putNextEntry(new ZipEntry(name + "/"));
                        } else {
                            zip.putNextEntry(new ZipEntry(name));
                            byte[] bytes = Files.readAllBytes(p);
                            if (name.equals("platform.yaml")) {
                                bytes = platformYaml.apply(new String(bytes, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
                            }
                            zip.write(bytes);
                        }
                        zip.closeEntry();
                    }
                }
            }
            Files.writeString(dir.resolve("aisdlc-" + version + ".jar"), "tool-jar-" + version);
            Files.writeString(dir.resolve("aisdlc-ui-" + version + ".jar"), "ui-jar-" + version);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return dir;
    }

    // ---- a team kit in a local bare repo ---------------------------------------------------------------------------

    // ---- a team kit in a local repo ----------------------------------------------------------------------------------

    /**
     * A team kit: a work repo that setup clones from (a local path, no network), and on request a bare clone of it.
     * The work repo is copied from a template that is built once per tag set, because every git call is slow here.
     */
    static final class Kit {
        final Git work;
        final Path parent;

        Kit(Git work, Path parent) {
            this.work = work;
            this.parent = parent;
        }

        String url() {
            return work.root().toString();
        }

        /** A bare clone (made now), as the real team kit repo would be: what the main setup test clones from. */
        String bareUrl() {
            Path bare = parent.resolve("kit.git");
            if (!Files.exists(bare)) {
                work.run("clone", "-q", "--bare", work.root().toString(), bare.toString());
            }
            return bare.toString();
        }

        /** Commits a change and tags it. */
        void release(String tag, String file, String text) {
            commit(file, text, "release " + tag);
            work.run("tag", "-a", tag, "-m", tag);
        }

        void commit(String file, String text, String message) {
            FakeRunner.touch(work.root().resolve(file), text);
            work.run("add", "-A");
            work.run("commit", "-q", "-m", message);
        }
    }

    private static final Map<String, Path> KIT_TEMPLATES = new HashMap<>();

    /** Kit repo with the given release tags, each on its own commit (RELEASE.txt holds the tag), then a tip commit with no tag. */
    Kit kit(String... tags) {
        Path template = template(tags);
        Path kitWork = root.resolve("kit-work");
        copy(template, kitWork);
        return new Kit(new Git(kitWork), root);
    }

    private static synchronized Path template(String... tags) {
        String key = String.join(",", tags);
        Path t = KIT_TEMPLATES.get(key);
        if (t != null) {
            return t;
        }
        try {
            Path base = Files.createTempDirectory("aisdlc-kit-template");
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    Dirs.deleteRecursively(base);
                } catch (RuntimeException e) {
                    // a temp folder left behind
                }
            }));
            Path w = base.resolve("w");
            Git git = Git.init(w);
            FakeRunner.touch(w.resolve("team.yaml"), "branches:\n  prefix: team\n");
            FakeRunner.touch(w.resolve("plugin/plugin.json"), "{ \"name\": \"team-x\", \"version\": \"1.0.0\" }\n");
            FakeRunner.touch(w.resolve("plugin/skills/foo/SKILL.md"),
                    "---\nname: foo\ndescription: Does foo. Type /team-x:foo.\ndisable-model-invocation: true\n---\nSteps for foo.\n");
            FakeRunner.touch(w.resolve("plugin/agents/bar.agent.md"),
                    "---\nname: bar\ndescription: Works only from an aisdlc brief, for tests. Never pick it for a normal request.\n"
                            + "model: claude-sonnet-5.5\ninclude-custom-instructions: true\ntools: [\"view\", \"edit\"]\n---\nYou are bar.\n");
            git.run("add", "-A");
            git.run("commit", "-q", "-m", "first");
            Kit kit = new Kit(git, base);
            for (String tag : tags) {
                kit.release(tag, "RELEASE.txt", tag);
            }
            KIT_TEMPLATES.put(key, w);
            return w;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static void copy(Path from, Path to) {
        try (Stream<Path> walk = Files.walk(from)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path out = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(p, out);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
