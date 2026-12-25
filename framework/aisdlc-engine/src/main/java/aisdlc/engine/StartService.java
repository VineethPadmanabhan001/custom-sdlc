package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.core.UserHome;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * {@code aisdlc start}: stage 0. The feature folder, the plan branch, the state, the excludes and the guards; the repo
 * is also listed in {@code <user home>/repos.json} (O-16).
 *
 * <p><b>Quick mode</b> (DD-24, O-6, section 8.10): {@code start <f> --mode quick --description-file <file>
 * --api-change yes|no}. The description file must be inside the feature folder (the {@code start} skill writes
 * {@code docs/aisdlc/<f>/quick-description.txt}); the jar reads it and keeps it, and writes {@code description.md}.
 * Stages 1, 3, 4 and 7 are recorded as skipped with the reason {@code quick mode}, and stages 2 and 5 too when the API
 * does not change. The plan branch holds the plan and the code.
 *
 * <p>An existing feature folder is refused unless it is empty, or, in quick mode, holds only the description file.
 */
public final class StartService {

    /** The reason recorded for the stages quick mode skips. */
    public static final String QUICK_REASON = "quick mode";
    public static final String QUICK_NO_API_REASON = "quick mode, no API change";
    /** Where the {@code start} skill writes the description. */
    public static final String QUICK_DESCRIPTION_FILE = "quick-description.txt";

    /** What a start did. */
    public record Result(String feature, String mode, String branch, String featureDir, String guardForm,
                         List<Integer> skipped, String descriptionFile, List<String> notes, String linkedTo) {

        public Result(String feature, String mode, String branch, String featureDir, String guardForm) {
            this(feature, mode, branch, featureDir, guardForm, List.of(), null, List.of(), null);
        }

        public Result(String feature, String mode, String branch, String featureDir, String guardForm,
                      List<Integer> skipped, String descriptionFile, List<String> notes) {
            this(feature, mode, branch, featureDir, guardForm, skipped, descriptionFile, notes, null);
        }

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("feature", feature);
            m.put("mode", mode);
            m.put("stage", 0);
            m.put("branch", branch);
            m.put("featureDir", featureDir);
            m.put("guards", guardForm);
            if (FeatureState.MODE_QUICK.equals(mode)) {
                m.put("skipped", skipped);
                m.put("description", descriptionFile);
            }
            if (linkedTo != null) {
                m.put("linkedTo", linkedTo); // slice 2, DD-30
            }
            if (!notes.isEmpty()) {
                m.put("notes", notes);
            }
            return m;
        }
    }

    private final Engine engine;

    public StartService(Engine engine) {
        this.engine = engine;
    }

    /**
     * {@code start <f> --mode quick --make-folder}: makes the empty feature folder, so the {@code start} skill can write
     * the description file into it (an agent's create tool refuses a file whose folder is missing). Nothing else is made:
     * no state, no branch. A folder that holds anything but the description file is refused, as {@code start} would.
     *
     * @return the description file to write, relative to the repo root
     */
    public String prepareQuick(String feature) {
        Feature.require(feature);
        if (!Files.exists(engine.root().resolve(".git"))) {
            throw AisdlcException.usage(engine.root() + " is not a git repository; run git init first");
        }
        if (engine.store().exists(feature)) {
            throw AisdlcException.refused("feature '" + feature + "' is already started (state: .aisdlc/local/" + feature
                    + ".json)");
        }
        Path dir = engine.paths().featureDir(feature);
        Path description = dir.resolve(QUICK_DESCRIPTION_FILE);
        try {
            refuseExistingContent(feature, Files.isDirectory(dir) ? dir.toRealPath().resolve(QUICK_DESCRIPTION_FILE) : description);
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + dir + ": " + e.getMessage(), e);
        }
        return engine.paths().rel(description);
    }

    /** Starts a feature in mode full or understand (quick needs {@link #start(String, String, Path, String)}). */
    public Result start(String feature, String mode) {
        return start(feature, mode, null, null);
    }

    /**
     * Starts a feature.
     *
     * @param descriptionFile quick mode only: the one-line description, inside the feature folder
     * @param apiChange       quick mode only: {@code yes} or {@code no}
     */
    public Result start(String feature, String mode, Path descriptionFile, String apiChange) {
        return start(feature, mode, descriptionFile, apiChange, null);
    }

    /**
     * Starts a feature, linked to a home feature in another repo when {@code linkedTo} is given (slice 2, DD-30):
     * {@code <home repo path>#<home feature>}. The state records the {@code link}, and the feature gets the input source
     * {@code linked-<home feature>} (kind technical) built from the home feature, which is only read. A home repo or
     * feature that does not exist is refused (exit 2) before anything is made.
     *
     * @param linkedTo null for a feature that is not linked
     */
    public Result start(String feature, String mode, Path descriptionFile, String apiChange, String linkedTo) {
        Feature.require(feature);
        String m = mode == null || mode.isBlank() ? FeatureState.MODE_FULL : mode.trim().toLowerCase(Locale.ROOT);
        boolean quick = FeatureState.MODE_QUICK.equals(m);
        if (!quick && !FeatureState.MODE_FULL.equals(m) && !FeatureState.MODE_UNDERSTAND.equals(m)) {
            throw AisdlcException.usage("mode must be 'full', 'understand' or 'quick', not '" + mode + "'");
        }
        if (!quick && (descriptionFile != null || apiChange != null)) {
            throw AisdlcException.usage("--description-file and --api-change go with --mode quick");
        }
        Boolean api = null;
        if (quick) {
            if (descriptionFile == null || apiChange == null) {
                throw AisdlcException.usage("--mode quick needs --description-file <file> (the one-line description) and "
                        + "--api-change yes|no");
            }
            api = switch (apiChange.trim().toLowerCase(Locale.ROOT)) {
                case "yes" -> Boolean.TRUE;
                case "no" -> Boolean.FALSE;
                default -> throw AisdlcException.usage("--api-change must be yes or no, not '" + apiChange + "'");
            };
        }
        Path root = engine.root();
        if (!Files.exists(root.resolve(".git"))) {
            throw AisdlcException.usage(root + " is not a git repository; run git init first");
        }
        if (engine.store().exists(feature)) {
            throw AisdlcException.refused("feature '" + feature + "' is already started (state: .aisdlc/local/" + feature + ".json)");
        }
        ConflictPath.refuseMidRebase(engine, "start");
        Paths paths = engine.paths();
        Path description = quick ? descriptionIn(feature, descriptionFile) : null;
        String text = quick ? readDescription(description) : null;
        refuseExistingContent(feature, description);
        // slice 2, DD-30: the home is checked and read before anything is made; it is never written
        Links links = new Links(engine);
        Links.Home home = linkedTo == null ? null : links.requireHome(linkedTo);
        String linkedText = home == null ? null : links.sourceText(home);
        Config config = engine.config();
        Git git = engine.git();
        String branch = Paths.planBranch(config.getString("branches.prefix", "aisdlc"), feature);
        if (git.branchExists(branch)) {
            throw AisdlcException.refused("branch " + branch + " exists already, but the feature has no state; "
                    + "choose another name or delete the branch");
        }
        for (String line : Paths.EXCLUDES) {
            git.addExclude(line);
        }
        Guards guards = new Guards(engine);
        guards.install();

        git.createAndCheckout(branch, null);
        try {
            Files.createDirectories(paths.featureDir(feature));
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + paths.featureDir(feature) + ": " + e.getMessage(), e);
        }
        FeatureState s = FeatureState.create(feature, m, engine.clock());
        s.branches.put("plan", branch);
        List<Integer> skipped = new ArrayList<>();
        if (quick) {
            s.quick = new FeatureState.Quick();
            s.quick.description = text.replaceAll("\\s*\\R\\s*", " ").strip();
            s.quick.apiChange = api;
            List<Integer> stages = api ? List.of(1, 3, 4, 7) : List.of(1, 2, 3, 4, 5, 7);
            for (int stage : stages) {
                String reason = api || (stage != 2 && stage != 5) ? QUICK_REASON : QUICK_NO_API_REASON;
                s.skipped.add(new FeatureState.Skip(stage, reason, engine.clock().iso()));
                skipped.add(stage);
            }
            TextFiles.write(paths.quickDescription(feature), "# Description: " + feature + "\n\n" + text.strip() + "\n\n"
                    + "API change: " + (api ? "yes" : "no") + "\n");
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("mode", m);
        detail.put("branch", branch);
        if (quick) {
            detail.put("apiChange", api);
            detail.put("skipped", skipped);
        }
        if (home != null) {
            s.link = links.link(home);
            detail.put("linkedTo", s.link.homeRepo + "#" + s.link.homeFeature);
        }
        s.record(engine.clock(), "start", detail);
        engine.store().create(s);
        List<String> notes = new ArrayList<>();
        if (home != null) {
            aisdlc.ingest.InputService.Added added = new GatherInputs(engine).addLinked(feature,
                    Links.sourceName(home.feature()), linkedText, Links.originFile(home), "linked from " + home.feature());
            notes.add("linked to feature " + home.feature() + " in " + home.root() + "; its technical requirements for this "
                    + "repo, notes and knowledge are the input source " + added.name() + " (" + added.chunks()
                    + " chunk(s), kind " + added.kind() + ")");
        }
        // review X8: an empty repo shows no layout; a new library repo has to say it
        if (aisdlc.core.ProjectLayout.of(root, config) == aisdlc.core.ProjectLayout.UNKNOWN && !links.linkedAsLibrary(feature)) {
            notes.add("aisdlc found no class that starts a Spring Boot application in this repo. If it is an API library "
                    + "(its code and tests here, the application elsewhere), set project.layout: library in "
                    + ".aisdlc/config.yaml, so that every brief says so. For an application, set project.layout: application");
        }
        String listed = listRepo();
        if (listed != null) {
            notes.add(listed);
        }
        return new Result(feature, m, branch, engine.featureRel(feature), config.getString("guards.form", "java"), skipped,
                description == null ? null : paths.rel(description), notes,
                home == null ? null : home.root() + "#" + home.feature());
    }

    /** The description file, which must be a file inside the feature folder. */
    private Path descriptionIn(String feature, Path given) {
        Path file = given.isAbsolute() ? given : engine.root().resolve(given);
        file = file.toAbsolutePath().normalize();
        Path dir = engine.paths().featureDir(feature).toAbsolutePath().normalize();
        if (!Files.isRegularFile(file)) {
            throw AisdlcException.usage("no such file: " + given + " (the start skill writes the description to "
                    + engine.featureRel(feature) + QUICK_DESCRIPTION_FILE + ")");
        }
        try {
            Path real = file.toRealPath();
            Path realDir = dir.toRealPath();
            if (!real.startsWith(realDir) || real.equals(realDir)) {
                throw AisdlcException.usage("--description-file must be inside the feature folder (" + engine.featureRel(feature)
                        + ")");
            }
            return real;
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + given + ": " + e.getMessage());
        }
    }

    private static String readDescription(Path file) {
        String s = TextFiles.read(file);
        if (s.startsWith("﻿")) {
            s = s.substring(1);
        }
        s = s.replaceAll("[\\r\\n]+$", "");
        if (s.isBlank()) {
            throw AisdlcException.usage("the description file is empty: " + file.getFileName());
        }
        return s;
    }

    /** An existing feature folder must be empty, or hold only the quick description file. */
    private void refuseExistingContent(String feature, Path description) {
        Path dir = engine.paths().featureDir(feature);
        if (!Files.isDirectory(dir)) {
            if (Files.exists(dir)) {
                throw AisdlcException.refused(engine.featureRel(feature) + " exists and is not a folder");
            }
            return;
        }
        List<String> other = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            for (Path p : s.toList()) {
                if (description != null && p.toRealPath().equals(description)) {
                    continue;
                }
                other.add(p.getFileName().toString());
            }
        } catch (IOException e) {
            throw AisdlcException.internal("cannot list " + dir + ": " + e.getMessage(), e);
        }
        if (!other.isEmpty()) {
            throw AisdlcException.refused("the feature folder " + engine.featureRel(feature) + " exists already and holds "
                    + String.join(", ", other.subList(0, Math.min(5, other.size()))) + (other.size() > 5 ? " and more" : "")
                    + "; choose another name, or move that content away");
        }
    }

    /**
     * Adds the repo to {@code <user home>/repos.json} ({@code {"repos": [{"path", "addedAt"}]}}) unless it is listed.
     * Best effort: a failure gives a note, never a failed start.
     *
     * @return a note for people, or null
     */
    private String listRepo() {
        UserHome home = engine.userHome();
        if (home == null) {
            return null;
        }
        Path file = home.reposJson();
        String path = engine.root().toString();
        try {
            List<Map<String, Object>> repos = new ArrayList<>();
            if (Files.isRegularFile(file)) {
                JsonNode root = Json.readTree(file);
                for (JsonNode r : root.path("repos")) {
                    Map<String, Object> e = new LinkedHashMap<>();
                    e.put("path", r.path("path").asText());
                    e.put("addedAt", r.path("addedAt").isMissingNode() || r.path("addedAt").isNull() ? null
                            : r.path("addedAt").asText());
                    repos.add(e);
                }
            }
            for (Map<String, Object> r : repos) {
                if (same(String.valueOf(r.get("path")), path)) {
                    return null;
                }
            }
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("path", path);
            e.put("addedAt", engine.clock().iso());
            repos.add(e);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("repos", repos);
            TextFiles.writeAtomic(file, Json.pretty(out) + "\n");
            return null;
        } catch (RuntimeException ex) {
            return "could not list this repo in " + file + " (" + ex.getMessage() + "); `aisdlc update` will not see its runs";
        }
    }

    private static boolean same(String a, String b) {
        String x = a.replace('\\', '/');
        String y = b.replace('\\', '/');
        return java.io.File.separatorChar == '\\' ? x.equalsIgnoreCase(y) : x.equals(y);
    }
}
