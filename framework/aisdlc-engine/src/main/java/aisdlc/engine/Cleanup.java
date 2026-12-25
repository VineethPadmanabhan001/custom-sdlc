package aisdlc.engine;

import aisdlc.build.CurrentBuild;
import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The cleanup (D-089; the user, 2026-12-26: "a session clean up stage at the end so that we dont have hanging files in
 * user machine at end of session"). It removes the scratch files aisdlc leaves on this machine, never the record, and
 * never work: branches, stashes, clones and the state all stay.
 *
 * <ul>
 *   <li><b>End of a work session</b>: {@code aisdlc cleanup}, or <b>Clean up</b> on the web UI's features list, for every
 *       feature of the repo. A feature in progress loses only what it no longer needs: its build logs but the newest, and
 *       the choice and answer files an abandoned step left.</li>
 *   <li><b>End of a feature</b>: once it is finished ({@link #finished}: complete, and every PR it opened merged or
 *       closed; or dropped with {@code aisdlc close}), {@code aisdlc step} offers {@code aisdlc cleanup <feature>}. It
 *       removes all of the feature's scratch files: every build log, the PR text drafts, the patches of abandoned
 *       conflict resolvers, the state's copies from schema upgrades, and Copilot's logs of the web UI's runs.</li>
 * </ul>
 *
 * <p><b>Kept, always</b>, because the audit trail links to it or work depends on it: the state and its history, the
 * agents' briefs, the check and test results (their numbers count on), the approvals, the usage, the retro, the rejected
 * plans, the failed attempts' refs, every git branch and stash, the library clones, and everything in git.
 *
 * <p>A feature with an open step or a running build is skipped, and said. The command is human-only (the guard asks the
 * developer); {@code --dry-run} only lists. Each feature whose files went records {@value #EVENT}.
 */
public final class Cleanup {

    /** The human action of a finished feature's step. */
    public static final String ACTION = "cleanup";
    /** The history event of a cleanup. */
    public static final String EVENT = "cleanup.done";

    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    /** How old a repo-wide temporary file must be before it counts as left behind (another command may be using it). */
    private static final Duration LEFT_BEHIND = Duration.ofMinutes(10);

    /** One file or folder to remove. */
    public record Item(Path path, long bytes, String feature, String what) {
    }

    /** What a cleanup would remove, and what it skips. */
    public record Plan(List<Item> items, List<String> notes, boolean wholeRepo) {

        public long bytes() {
            return items.stream().mapToLong(Item::bytes).sum();
        }

        public boolean isEmpty() {
            return items.isEmpty();
        }

        /** One line per kind of file: {@code 12 build logs (34.5 MB)}. */
        public List<String> lines() {
            Map<String, long[]> by = new LinkedHashMap<>();
            for (Item i : items) {
                long[] n = by.computeIfAbsent(i.what(), k -> new long[2]);
                n[0]++;
                n[1] += i.bytes();
            }
            List<String> out = new ArrayList<>();
            by.forEach((what, n) -> out.add(n[0] + " " + what + (n[0] == 1 ? "" : "s") + " (" + size(n[1]) + ")"));
            return out;
        }

        /** The plan for the developer, before anything goes. */
        public String text() {
            List<String> out = new ArrayList<>();
            if (items.isEmpty()) {
                out.add("Nothing to clean up: aisdlc left no scratch files" + (wholeRepo ? " in this repo." : " for this feature."));
            } else {
                out.add("aisdlc can remove " + items.size() + " scratch file" + (items.size() == 1 ? "" : "s") + " ("
                        + size(bytes()) + "):");
                lines().forEach(l -> out.add("- " + l));
            }
            out.addAll(notes);
            out.add(KEPT);
            return String.join("\n", out);
        }
    }

    /** What a cleanup removed. */
    public record Result(int files, long bytes, List<String> failed, List<String> notes) {

        public String text() {
            List<String> out = new ArrayList<>();
            out.add(files == 0 ? "Nothing was removed: aisdlc left no scratch files."
                    : "Removed " + files + " scratch file" + (files == 1 ? "" : "s") + " (" + size(bytes) + ").");
            if (!failed.isEmpty()) {
                out.add("Could not remove " + String.join(", ", failed) + " (in use, or no permission); the next cleanup "
                        + "tries again.");
            }
            out.addAll(notes);
            out.add(KEPT);
            return String.join("\n", out);
        }
    }

    static final String KEPT = "Kept: each feature's record (its state and history, the agents' briefs, the check "
            + "results, the approvals, the retro), every branch and stash, and the library clones.";

    private final Engine engine;

    public Cleanup(Engine engine) {
        this.engine = engine;
    }

    /**
     * True when nothing more happens to the feature on this machine: it is complete, and every PR it opened (has a
     * number) is merged or closed ({@code pr merged}, with any outcome).
     */
    public static boolean finished(FeatureState s) {
        if (!Engine.isComplete(s)) {
            return false;
        }
        for (FeatureState.Pr pr : s.prs) {
            if (pr.number != null && pr.merged == null) {
                return false;
            }
        }
        return true;
    }

    // ---- the plan ----

    /** End of a work session: every feature of the repo (dropped ones too), and the repo's own leftovers. */
    public Plan planAll() {
        List<Item> items = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Optional<CurrentBuild> build = running();
        boolean conflict = false;
        for (String f : engine.store().list()) {
            FeatureState s;
            try {
                s = engine.store().read(f);
            } catch (RuntimeException e) {
                notes.add(f + ": skipped, its state cannot be read (" + Briefs.oneLine(e.getMessage()) + ").");
                continue;
            }
            conflict |= s.conflict != null;
            feature(s, false, build, items, notes);
        }
        for (FeatureState s : closed()) {
            feature(s, true, build, items, notes);
        }
        repo(conflict, build.isPresent(), items);
        return new Plan(List.copyOf(items), List.copyOf(notes), true);
    }

    /** One feature: what it no longer needs, or, once finished, all its scratch files. */
    public Plan plan(String feature) {
        Feature.require(feature);
        List<Item> items = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        Optional<CurrentBuild> build = running();
        if (engine.store().exists(feature)) {
            feature(engine.store().read(feature), false, build, items, notes);
        } else {
            FeatureState s = closed().stream().filter(x -> feature.equals(x.feature)).findFirst()
                    .orElseThrow(() -> AisdlcException.usage("no feature '" + feature + "' in this repo, open or closed"));
            feature(s, true, build, items, notes);
        }
        return new Plan(List.copyOf(items), List.copyOf(notes), false);
    }

    private void feature(FeatureState s, boolean closed, Optional<CurrentBuild> build, List<Item> items, List<String> notes) {
        String f = s.feature;
        Paths p = engine.paths();
        if (s.openStep != null || build.map(b -> f.equals(b.feature())).orElse(false)) {
            notes.add(f + ": skipped, " + (s.openStep != null ? "a step is open" : "a build is running") + ". Clean up "
                    + "again when it ends.");
            return;
        }
        boolean done = closed || finished(s);
        List<Path> logs = files(p.logsDir(f), "*.log");
        logs.sort(Comparator.comparing(Cleanup::modified));
        if (!done && !logs.isEmpty()) {
            logs.remove(logs.size() - 1); // a message may name the newest log; it goes once the feature is finished
        }
        logs.forEach(x -> items.add(item(x, f, "build log")));
        for (String glob : List.of("choice-*.txt", "answer-*.txt")) {
            files(p.featureDir(f), glob).forEach(x -> items.add(item(x, f, "file an ended step left")));
        }
        if (!done) {
            return;
        }
        files(p.localDir(), "pr-" + f + "-*.md").forEach(x -> items.add(item(x, f, "PR text draft")));
        files(p.localDir().resolve("conflicts"), f + "-*.patch").forEach(x -> items.add(item(x, f,
                "patch of an ended conflict resolver")));
        files(p.localDir(), f + ".json.schema*.bak").forEach(x -> items.add(item(x, f, "copy of an old state")));
        Path sessions = copilotHome().resolve("session-state");
        for (FeatureState.HistoryEntry h : s.history) {
            Object id = "step.session".equals(h.event) && h.detail != null ? h.detail.get("sdkSessionId") : null;
            if (id == null || !SAFE_ID.matcher(id.toString()).matches() || id.toString().contains("..")) {
                continue;
            }
            Path dir = sessions.resolve(id.toString());
            if (Files.isDirectory(dir) && dir.normalize().getParent().equals(sessions.normalize())) {
                items.add(new Item(dir, folderSize(dir), f, "Copilot log of a web UI run"));
            }
        }
    }

    /** The repo's own leftovers: a conflict's message file with no conflict paused, and temporary files a crash left. */
    private void repo(boolean conflict, boolean building, List<Item> items) {
        Path local = engine.paths().localDir();
        if (!conflict) {
            files(local, "conflict-message-*.txt").forEach(x -> items.add(item(x, null, "file an ended step left")));
        }
        Instant before = engine.clock().now().minus(LEFT_BEHIND);
        for (Path x : List.of(local.resolve("commit-message.txt"), engine.paths().treeIndex())) {
            if (!building && Files.isRegularFile(x) && modified(x).isBefore(before)) {
                items.add(item(x, null, "temporary file"));
            }
        }
    }

    /** The build that runs now; a pointer a crash left, whose process is gone, is none. */
    private Optional<CurrentBuild> running() {
        return CurrentBuild.read(engine.paths().currentBuild())
                .filter(b -> b.pid() <= 0 || ProcessHandle.of(b.pid()).map(ProcessHandle::isAlive).orElse(false));
    }

    /** The features dropped with {@code aisdlc close}: their states, kept in {@code .aisdlc/local/closed}. */
    private List<FeatureState> closed() {
        List<FeatureState> out = new ArrayList<>();
        for (Path x : files(engine.paths().localDir().resolve("closed"), "*.json")) {
            try {
                FeatureState s = Json.read(x, FeatureState.class);
                if (s.feature != null && Feature.isValid(s.feature) && !engine.store().exists(s.feature)) {
                    out.add(s);
                }
            } catch (RuntimeException e) {
                // an unreadable archive offers nothing
            }
        }
        return out;
    }

    /**
     * The Copilot folder, as the UI's runs find it: {@code watch.copilotHome}, else {@code COPILOT_HOME}, else
     * {@code <user.home>/.copilot}.
     */
    Path copilotHome() {
        String configured = engine.config().getString("watch.copilotHome", null);
        if (configured != null && !configured.isBlank()) {
            return Path.of(configured.strip()).toAbsolutePath().normalize();
        }
        String env = System.getenv("COPILOT_HOME");
        if (env != null && !env.isBlank()) {
            return Path.of(env.strip()).toAbsolutePath().normalize();
        }
        return Path.of(System.getProperty("user.home"), ".copilot").toAbsolutePath().normalize();
    }

    // ---- the run ----

    /** Removes what the plan lists, and records {@value #EVENT} in each open feature whose files went. */
    public Result run(Plan plan) {
        int files = 0;
        long bytes = 0;
        List<String> failed = new ArrayList<>();
        Map<String, long[]> byFeature = new LinkedHashMap<>();
        for (Item i : plan.items()) {
            try {
                if (Files.isDirectory(i.path())) {
                    deleteTree(i.path());
                } else {
                    Files.deleteIfExists(i.path());
                }
                files++;
                bytes += i.bytes();
                if (i.feature() != null) {
                    long[] n = byFeature.computeIfAbsent(i.feature(), k -> new long[2]);
                    n[0]++;
                    n[1] += i.bytes();
                }
            } catch (IOException | RuntimeException e) {
                failed.add(engine.paths().root().relativize(i.path()).toString().startsWith("..") ? i.path().toString()
                        : engine.paths().rel(i.path()));
            }
        }
        for (String f : List.copyOf(byFeature.keySet())) {
            removeEmpty(engine.paths().logsDir(f));
        }
        removeEmpty(engine.paths().localDir().resolve("conflicts"));
        for (Map.Entry<String, long[]> e : byFeature.entrySet()) {
            if (engine.store().exists(e.getKey())) {
                engine.store().update(e.getKey(), st -> st.record(engine.clock(), EVENT, AttemptLoop.detail("files",
                        e.getValue()[0], "bytes", e.getValue()[1], "finished", finished(st), "wholeRepo", plan.wholeRepo())));
            }
        }
        return new Result(files, bytes, List.copyOf(failed), plan.notes());
    }

    // ---- files ----

    private static List<Path> files(Path dir, String glob) {
        List<Path> out = new ArrayList<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (DirectoryStream<Path> s = Files.newDirectoryStream(dir, glob)) {
            for (Path x : s) {
                if (Files.isRegularFile(x)) {
                    out.add(x);
                }
            }
        } catch (IOException e) {
            // an unreadable folder offers nothing
        }
        out.sort(Comparator.comparing(Path::toString));
        return out;
    }

    private static Item item(Path file, String feature, String what) {
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            size = 0;
        }
        return new Item(file, size, feature, what);
    }

    private static Instant modified(Path x) {
        try {
            return Files.getLastModifiedTime(x).toInstant();
        } catch (IOException e) {
            return Instant.EPOCH;
        }
    }

    private static long folderSize(Path dir) {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).mapToLong(x -> {
                try {
                    return Files.size(x);
                } catch (IOException e) {
                    return 0;
                }
            }).sum();
        } catch (IOException | RuntimeException e) {
            return 0;
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path x : s.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(x);
            }
        }
    }

    private static void removeEmpty(Path dir) {
        try (Stream<Path> s = Files.isDirectory(dir) ? Files.list(dir) : Stream.empty()) {
            if (Files.isDirectory(dir) && s.findAny().isEmpty()) {
                Files.deleteIfExists(dir);
            }
        } catch (IOException e) {
            // a folder that stays is harmless
        }
    }

    /** {@code 512 B}, {@code 3.4 KB}, {@code 12.0 MB}. */
    public static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.ROOT, "%.1f KB", kb);
        }
        return String.format(Locale.ROOT, "%.1f MB", kb / 1024.0);
    }
}
