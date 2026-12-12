package aisdlc.vcs;

import aisdlc.core.Clock;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.core.ProcessRunner;
import aisdlc.core.StateStore;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

/** A work repo with a local bare repo as its remote, a started feature, and helpers to build a stack of phases. */
final class Fixture {

    static final String FEATURE = "order-status";
    static final String PREFIX = "aisdlc";
    static final String PLAN = "aisdlc/order-status/plan";

    final Path tmp;
    final Path root;
    final Path bare;
    final Git git;
    final Clock.Manual clock = Clock.manual(Instant.parse("2026-12-13T10:00:00Z"));
    final StateStore store;
    final GitCli cli;
    final GitRemote remote;

    private static final java.util.Map<Integer, Path> TEMPLATES = new java.util.HashMap<>();

    private Fixture(Path tmp, Path root, Path bare) {
        this.tmp = tmp;
        this.root = root;
        this.bare = bare;
        this.git = new Git(root);
        this.store = new StateStore(root, clock);
        this.cli = new GitCli(root, ProcessRunner.system());
        this.remote = new GitRemote(cli, "origin", PREFIX, FEATURE);
    }

    /**
     * A fixture with {@code phases} phase branches (one commit each, pushed), copied from a template that is built once per
     * JVM, because each git call is slow on some machines. Ends on the last phase branch (or the plan branch).
     */
    static synchronized Fixture of(Path tmp, int phases) throws IOException {
        Path template = TEMPLATES.get(phases);
        if (template == null) {
            template = Files.createTempDirectory("aisdlc-vcs-template");
            Path dir = template;
            Runtime.getRuntime().addShutdownHook(new Thread(() -> deleteTree(dir)));
            Fixture built = build(template, phases);
            built.git.checkout(phases == 0 ? PLAN : built.branch(phases));
            TEMPLATES.put(phases, template);
        }
        Path work = tmp.resolve("work");
        Path bare = tmp.resolve("remote.git");
        copyTree(template.resolve("work"), work);
        copyTree(template.resolve("remote.git"), bare);
        Fixture f = new Fixture(tmp, work, bare);
        f.git.run("remote", "set-url", "origin", bare.toString());
        return f;
    }

    private static Fixture build(Path tmp, int phases) throws IOException {
        Path root = tmp.resolve("work");
        Path bare = tmp.resolve("remote.git");
        Files.createDirectories(bare);
        new Git(bare).run("init", "--bare", "-q");
        new Git(bare).run("symbolic-ref", "HEAD", "refs/heads/main");
        Git.init(root);
        Fixture f = new Fixture(tmp, root, bare);
        f.git.addExclude(".aisdlc/local/");
        f.git.run("remote", "add", "origin", bare.toString());
        f.file("README.md", "hello\n");
        f.git.add("README.md");
        f.git.commit("first");
        f.git.run("push", "-q", "origin", "main");
        FeatureState s = FeatureState.create(FEATURE, "full", f.clock);
        s.branches.put("plan", PLAN);
        s.stage = 10;
        f.store.create(s);
        f.git.createAndCheckout(PLAN, "main");
        f.commit("docs/aisdlc/order-status/plan.md", "plan\n", "plan");
        f.remote.push(PLAN);
        for (int n = 1; n <= phases; n++) {
            f.phase(n, n == 1 ? "First" : n == 2 ? "Second" : "Phase " + n);
        }
        return f;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (var walk = Files.walk(from)) {
            for (Path p : (Iterable<Path>) walk::iterator) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteTree(Path dir) {
        try (var walk = Files.walk(dir)) {
            walk.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                p.toFile().setWritable(true);
                p.toFile().delete();
            });
        } catch (IOException | RuntimeException e) {
            // best effort
        }
    }

    void file(String rel, String text) throws IOException {
        Path p = root.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, text);
    }

    String read(String rel) throws IOException {
        return Files.readString(root.resolve(rel));
    }

    /** Writes the file, stages it, commits, and returns the new commit. */
    String commit(String rel, String text, String message) {
        try {
            file(rel, text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        git.add(rel);
        return git.commit(message);
    }

    /** Creates phase {@code n} on the branch below, adds one commit with its own file, and pushes it. */
    String phase(int n, String title) {
        Branches.createPhaseBranch(git, store, PREFIX, FEATURE, n, title);
        String sha = commit("src/p" + n + ".txt", "phase " + n + "\n", "P" + n + ": work");
        remote.push(Paths.phaseBranch(PREFIX, FEATURE, n));
        return sha;
    }

    String branch(int n) {
        return Paths.phaseBranch(PREFIX, FEATURE, n);
    }

    String tip(String branch) {
        return git.run("rev-parse", "--verify", "refs/heads/" + branch).out().trim();
    }

    /** The tip of a branch on the bare remote. */
    String remoteTip(String branch) {
        return new Git(bare).run("rev-parse", "--verify", "refs/heads/" + branch).out().trim();
    }

    boolean remoteHas(String branch) {
        return new Git(bare).exec("rev-parse", "--verify", "-q", "refs/heads/" + branch).exitCode() == 0;
    }

    /** A second clone of the remote, with an identity, on the given branch. */
    Git otherClone(String name, String branch) {
        Path dir = tmp.resolve(name);
        new Git(tmp).run("clone", "-q", bare.toString(), dir.toString());
        Git g = new Git(dir);
        g.run("config", "user.name", "other");
        g.run("config", "user.email", "other.invalid");
        g.run("config", "core.autocrlf", "false");
        g.run("checkout", "-q", branch);
        return g;
    }

    FeatureState state() {
        return store.read(FEATURE);
    }

    /** Adds a prepared PR to the state. */
    FeatureState.Pr pr(String kind, String phase, String branch, String target, Integer number) {
        FeatureState.Pr[] out = new FeatureState.Pr[1];
        store.update(FEATURE, s -> {
            FeatureState.Pr p = new FeatureState.Pr();
            p.kind = kind;
            p.phase = phase;
            p.branch = branch;
            p.target = target;
            p.preparedAt = clock.iso();
            p.number = number;
            if (number != null) {
                p.recordedAt = clock.iso();
            }
            s.prs.add(p);
            out[0] = p;
        });
        return out[0];
    }
}
