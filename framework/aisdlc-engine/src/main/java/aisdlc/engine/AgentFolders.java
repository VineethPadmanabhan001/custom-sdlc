package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.plan.PlanDoc;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * {@code aisdlc mkdir <folder>...} (WP41, the 1b eval's finding): creates folders, with their parents, for an agent during
 * a build. Copilot CLI's {@code create} tool refuses a file whose parent folder is missing, and a shell {@code mkdir} needs
 * the developer's approval, which nobody can give in batch mode. The builder role may run this command (guards).
 *
 * <p><b>When.</b> Only while a build or fix step is open: an agent step issued by the {@link AttemptLoop} whose lease has
 * not run out. With no {@code --feature}, the feature is the one with such a step. With none open it refuses: the
 * command is for agents during a build.
 *
 * <p><b>What it refuses</b>, before it creates anything:
 * <ul>
 *   <li>(exit 2) an empty name, an absolute path, a drive or stream name ({@code :}), a {@code ..} segment, a wildcard, or
 *       a segment that ends with a dot or a space (Windows drops those, so the folder made would differ from the one
 *       checked);</li>
 *   <li>(exit 3) a path that leaves the repo after normalisation, following links and junctions of the folders that
 *       exist;</li>
 *   <li>(exit 3) anything under {@code .git/} (at any depth), {@code docs/aisdlc/} or {@code .aisdlc/}, compared without
 *       case, on the name given and on the real name of its nearest existing folder;</li>
 *   <li>(exit 3) a path, or a parent of it, that exists as a file;</li>
 *   <li>(exit 3) in a task attempt (and in its report-mode violations attempt): a folder outside the task's {@code Files}.
 *       A folder is inside when it is at or below the fixed prefix of a glob (the path before the first segment with a
 *       wildcard), at or below an entry that ends with {@code /}, or the parent folder (or an ancestor) of a literal file
 *       path. Both the name given and the name on disk must be inside. In a fix attempt only the rules above apply.</li>
 * </ul>
 */
public final class AgentFolders {

    /** One folder: its repo-relative name, and whether it was made now (false: it was there). */
    public record Made(String folder, boolean created) {
    }

    /** What was done, for which work. {@code kind} is the work's kind ({@code task}, {@code review-fix}, ...). */
    public record Result(String feature, String work, String kind, List<Made> folders) {
    }

    private final Engine engine;

    public AgentFolders(Engine engine) {
        this.engine = engine;
    }

    /**
     * Checks every folder, then creates them.
     *
     * @param explicitFeature the {@code --feature} value, or null to use the feature whose build or fix step is open
     * @param folders         repo-relative folder names, with {@code /} or {@code \}
     */
    public Result make(String explicitFeature, List<String> folders) {
        if (folders == null || folders.isEmpty()) {
            throw AisdlcException.usage("name at least one folder, relative to the repo root: aisdlc mkdir <folder>...");
        }
        Open open = openStep(explicitFeature);
        List<String> rels = new ArrayList<>();
        for (String f : folders) {
            String rel = normalise(f);
            refuseProtected(rel, f);
            String real = refuseOutsideRepo(rel, f);
            refuseProtected(real, f);
            refuseFile(rel);
            // both the name given and the name on disk (links, junctions, short names) must lie inside the Files
            if (open.files() != null && !(insideFiles(rel, open.files()) && insideFiles(real, open.files()))) {
                throw AisdlcException.refused("`" + rel + "` is outside the Files of " + open.task() + " ("
                        + String.join(", ", open.files()) + "). A builder creates folders only where the task may write "
                        + "files. If the task truly needs this folder, say so in your summary and raise it with "
                        + "`aisdlc questions add`.");
            }
            if (!rels.contains(rel)) {
                rels.add(rel);
            }
        }
        List<Made> made = new ArrayList<>();
        for (String rel : rels) {
            Path target = engine.root().resolve(rel);
            boolean existed = Files.isDirectory(target);
            try {
                Files.createDirectories(target);
            } catch (FileAlreadyExistsException e) {
                throw AisdlcException.refused("`" + rel + "` cannot be made: " + e.getFile() + " exists as a file");
            } catch (IOException e) {
                throw AisdlcException.internal("cannot create " + rel + ": " + e.getMessage(), e);
            }
            made.add(new Made(rel, !existed));
        }
        return new Result(open.feature(), open.work(), open.kind(), made);
    }

    // ---- the open step ----

    /**
     * The open build or fix step.
     *
     * @param files the task's {@code Files} (a task or violations attempt), or null (a fix attempt)
     * @param task  the task whose {@code Files} apply, or null
     */
    private record Open(String feature, String work, String kind, String task, List<String> files) {
    }

    private Open openStep(String explicitFeature) {
        List<String> candidates = explicitFeature != null && !explicitFeature.isBlank()
                ? List.of(Feature.require(explicitFeature.strip())) : engine.store().list();
        List<Open> open = new ArrayList<>();
        for (String f : candidates) {
            if (!engine.store().exists(f)) {
                continue;
            }
            Open o = openStepOf(f, engine.store().read(f));
            if (o != null) {
                open.add(o);
            }
        }
        if (open.isEmpty()) {
            throw AisdlcException.refused("no build or fix step is open" + (explicitFeature == null || explicitFeature.isBlank()
                    ? "" : " in feature " + explicitFeature.strip()) + ". `aisdlc mkdir` is for agents during a build: it "
                    + "makes the folders a task or fix attempt needs. Outside a build step, create folders yourself.");
        }
        if (open.size() > 1) {
            throw AisdlcException.usage("several features have a build or fix step open ("
                    + String.join(", ", open.stream().map(Open::feature).toList()) + "); name one with --feature <feature>");
        }
        return open.get(0);
    }

    /** The feature's open attempt step (an agent step of the attempt loop, lease not run out), or null. */
    private Open openStepOf(String feature, FeatureState s) {
        if (s.openStep == null || engine.clock().isExpired(s.openStep.leaseUntil)) {
            return null;
        }
        OpenStepView view = OpenStepView.of(s.openStep);
        if (!view.isAgent() || !AttemptLoop.isAttemptStep(view) || view.work() == null) {
            return null;
        }
        String work = view.work();
        FeatureState.Work w = s.work.get(work);
        String kind = w == null ? null : w.kind;
        if ("review-fix".equals(kind) || "phase-fix".equals(kind)) {
            return new Open(feature, work, kind, null, null);
        }
        String task;
        if ("task".equals(kind)) {
            task = work;
        } else if ("violations".equals(kind) && work.endsWith(BuildStage.VIOLATIONS)) {
            task = work.substring(0, work.length() - BuildStage.VIOLATIONS.length());
        } else {
            throw AisdlcException.refused("the open step's work " + work + " is of kind " + kind + "; `aisdlc mkdir` knows "
                    + "task and fix attempts only");
        }
        Path plan = engine.paths().planMd(feature);
        PlanDoc.Task t = Files.isRegularFile(plan) ? PlanDoc.read(plan).task(task).orElse(null) : null;
        if (t == null) {
            throw AisdlcException.refused("plan.md of " + feature + " has no task " + task + ", so its Files are unknown");
        }
        return new Open(feature, work, kind, task, t.files());
    }

    // ---- the name ----

    /** The folder as a repo-relative path with forward slashes and no {@code .} segments; usage errors for bad names. */
    static String normalise(String folder) {
        String f = folder == null ? "" : folder.strip().replace('\\', '/');
        if (f.isEmpty()) {
            throw AisdlcException.usage("a folder name is empty");
        }
        if (f.startsWith("/") || f.contains(":")) {
            throw AisdlcException.usage("`" + folder + "` is absolute or names a drive: give a folder relative to the repo "
                    + "root, such as src/main/java/com/example/orders/oms");
        }
        if (f.contains("*") || f.contains("?") || f.contains("\n") || f.contains("\r")) {
            throw AisdlcException.usage("`" + folder + "` holds a wildcard or a line break: name one folder exactly");
        }
        List<String> parts = new ArrayList<>();
        for (String seg : f.split("/")) {
            if (seg.isEmpty() || seg.equals(".")) {
                continue;
            }
            if (seg.equals("..")) {
                throw AisdlcException.usage("`" + folder + "` has a '..' segment: give a folder inside the repo, relative "
                        + "to its root, without '..'");
            }
            if (seg.endsWith(".") || seg.endsWith(" ") || seg.startsWith(" ")) {
                throw AisdlcException.usage("`" + folder + "` has a segment that starts or ends with a space or ends with a "
                        + "dot ('" + seg + "'); Windows would make another folder than the one named");
            }
            parts.add(seg);
        }
        if (parts.isEmpty()) {
            throw AisdlcException.usage("`" + folder + "` names the repo root itself, which exists");
        }
        String rel = String.join("/", parts);
        try {
            if (Path.of(rel).isAbsolute()) {
                throw AisdlcException.usage("`" + folder + "` is absolute: give a folder relative to the repo root");
            }
        } catch (InvalidPathException e) {
            throw AisdlcException.usage("`" + folder + "` is not a valid folder name: " + e.getReason());
        }
        return rel;
    }

    /** Refuses {@code .git} at any depth, and {@code .aisdlc/} and {@code docs/aisdlc/} at the root (case ignored). */
    static void refuseProtected(String rel, String given) {
        List<String> segs = Arrays.asList(rel.toLowerCase(Locale.ROOT).split("/"));
        String why = null;
        if (segs.contains(".git")) {
            why = ".git/";
        } else if (segs.get(0).equals(".aisdlc")) {
            why = ".aisdlc/";
        } else if (segs.size() > 1 && segs.get(0).equals("docs") && segs.get(1).equals("aisdlc")) {
            why = "docs/aisdlc/";
        }
        if (why != null) {
            throw AisdlcException.refused("`" + given.strip() + "` lies under " + why + ", which agents never change: git "
                    + "and the aisdlc jar own it");
        }
    }

    /**
     * Refuses a folder that leaves the repo: the nearest folder of the path that exists is resolved with its links and
     * junctions, and must lie inside the repo's real folder.
     *
     * @return the folder as the file system names it (the real name of that existing folder, plus the rest as given),
     *         repo-relative with forward slashes
     */
    private String refuseOutsideRepo(String rel, String given) {
        Path root = engine.root();
        Path target = root.resolve(rel).normalize();
        if (!target.startsWith(root)) {
            throw AisdlcException.refused("`" + given.strip() + "` leaves the repo");
        }
        Path existing = target;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }
        try {
            Path realRoot = root.toRealPath();
            Path real = existing == null ? null : existing.toRealPath();
            if (real == null || !real.startsWith(realRoot)) {
                throw AisdlcException.refused("`" + given.strip() + "` leaves the repo (through " + existing + ")");
            }
            Path rest = existing.relativize(target);
            Path resolved = rest.toString().isEmpty() ? real : real.resolve(rest);
            String out = realRoot.relativize(resolved).toString().replace('\\', '/');
            return out.isEmpty() ? rel : out;
        } catch (IOException e) {
            throw AisdlcException.refused("`" + given.strip() + "` cannot be checked: " + e.getMessage());
        }
    }

    /** Refuses a path, or a parent of it, that exists as something other than a folder. */
    private void refuseFile(String rel) {
        Path p = engine.root().resolve(rel);
        while (p != null && p.startsWith(engine.root()) && !p.equals(engine.root())) {
            if (Files.exists(p) && !Files.isDirectory(p)) {
                String name = engine.root().relativize(p).toString().replace('\\', '/');
                throw AisdlcException.refused("`" + name + "` exists as a file" + (name.equals(rel) ? "" : ", so `" + rel
                        + "` cannot be made under it"));
            }
            p = p.getParent();
        }
    }

    // ---- the task's Files ----

    /**
     * True when the folder lies inside the task's {@code Files}: at or below the fixed prefix of a glob (the segments
     * before the first one with {@code *} or {@code ?}; an empty prefix allows any folder), at or below an entry that
     * ends with {@code /}, or the parent folder (or an ancestor) of a literal file path. Case-sensitive, as the outside-files
     * check is. An entry with a {@code ..} segment is ignored.
     */
    static boolean insideFiles(String rel, List<String> files) {
        for (String entry : files) {
            if (entry == null || entry.isBlank()) {
                continue;
            }
            String g = entry.strip().replace('\\', '/');
            boolean folderEntry = g.endsWith("/");
            List<String> segs = new ArrayList<>();
            boolean bad = false;
            for (String seg : g.split("/")) {
                if (seg.isEmpty() || seg.equals(".")) {
                    continue;
                }
                if (seg.equals("..")) {
                    bad = true;
                }
                segs.add(seg);
            }
            if (bad || segs.isEmpty()) {
                continue;
            }
            int wild = -1;
            for (int i = 0; i < segs.size(); i++) {
                if (segs.get(i).contains("*") || segs.get(i).contains("?")) {
                    wild = i;
                    break;
                }
            }
            if (wild >= 0 || folderEntry) {
                String prefix = String.join("/", wild >= 0 ? segs.subList(0, wild) : segs);
                if (prefix.isEmpty() || rel.equals(prefix) || rel.startsWith(prefix + "/")) {
                    return true;
                }
            } else if (segs.size() > 1) {
                String parent = String.join("/", segs.subList(0, segs.size() - 1));
                if (parent.equals(rel) || parent.startsWith(rel + "/")) {
                    return true;
                }
            }
        }
        return false;
    }
}
