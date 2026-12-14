package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import aisdlc.deps.DepsMap;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * The dependency map in the workflow (slice 2, DD-29; spec 9.3 to 9.5; WP62). {@code aisdlc-deps} builds and writes the
 * map; this class decides when the workflow builds it, runs it as a mechanical step, records what happened, and gives
 * the matcher, the technical briefs, {@code status} and the timeline what they read of it.
 *
 * <ul>
 *   <li><b>When it is due</b> ({@link #dueReason}): {@code deps.internalGroups} is set, the repo has a root
 *       {@code pom.xml}, and there is no stored map, or the POM's SHA-256 is not the one in the map's header, or the
 *       groups changed. A failed map with the POM's hash of now is not due again: it is built again only when the POM
 *       changes, so a mirror that is down costs one Maven run, not one per step.</li>
 *   <li><b>The three moments</b> (spec 9.4): the end of stage 1, after {@code input done} ({@link IngestStage}); in
 *       quick mode, just before the short plan ({@link PlanStage}); and before each knowledge feature match when a map
 *       exists and the POM changed ({@link KnowledgeLayers#refresh}).</li>
 *   <li><b>A mechanical step</b>: the {@code mechanical} marker (kind {@value #KIND}) is set while Maven runs, so a
 *       second {@code step} is refused ({@link MechanicalStep}), and cleared after. The state lock is not held
 *       meanwhile.</li>
 *   <li><b>It never blocks</b> (DD-4, T-13): a built or partial map records {@value #EVENT_BUILT}; a failed or partial
 *       one records {@value #EVENT_FAILED} with cause {@code infrastructure}, and the answer gains one warning line. The
 *       stage goes on either way.</li>
 *   <li><b>A usable map</b> ({@link #usable}) is a built or partial one while {@code deps.internalGroups} is set. Only a
 *       usable map's artifacts are matched (spec 9.3), and only a usable map is named in the technical briefs. A failed
 *       map is not used: matching then rests on the service's POM alone (design 14.5).</li>
 * </ul>
 *
 * <p>Without {@code deps.internalGroups} nothing here runs Maven, writes a file or records an event, and every value it
 * gives is the one before step 4, so a feature with no new input is as before (spec section 1).
 */
public final class DepsSteps {

    /** History event: a map was built, fully or in part. */
    public static final String EVENT_BUILT = "deps.built";
    /** History event: a map failed, or is partial; its cause is {@value #CAUSE}. */
    public static final String EVENT_FAILED = "deps.failed";
    /** The cause a failed map is recorded with (DD-4): never counted, never a stop. */
    public static final String CAUSE = CheckRunner.INFRASTRUCTURE;
    /** The {@code mechanical} marker's kind while the map is built. */
    public static final String KIND = "dependency map";
    /** The words {@code status} and the timeline's badge use (spec 9.1, 9.5). */
    public static final String NOT_BUILT = "dependency map not built";

    /** The moments of spec 9.4, in the events' {@code moment}. */
    public static final String MOMENT_GATHER_INPUTS = "gather-inputs";
    public static final String MOMENT_QUICK_PLAN = "quick-plan";
    public static final String MOMENT_FEATURE_MATCH = "feature-match";

    /** A brief's value when there is no usable map (1c's value, kept). */
    public static final String NONE = "(none)";

    private final Engine engine;

    public DepsSteps(Engine engine) {
        this.engine = engine;
    }

    // ---- what there is ----

    /** {@code deps.internalGroups} of the configuration now, blanks dropped. */
    public List<String> internalGroups() {
        return DepsMap.Settings.of(engine.config()).internalGroups();
    }

    /** True when {@code deps.internalGroups} is set. */
    public boolean configured() {
        return !internalGroups().isEmpty();
    }

    /** True when the repo has a root {@code pom.xml}. */
    public boolean hasPom() {
        return Files.isRegularFile(engine.root().resolve("pom.xml"));
    }

    /** The stored map, or null. */
    public DepsMap.Result stored() {
        return DepsMap.read(engine.paths());
    }

    /** The stored map when it is built or partial and {@code deps.internalGroups} is set; else null. */
    public DepsMap.Result usable() {
        if (!configured()) {
            return null;
        }
        DepsMap.Result r = stored();
        return r != null && (r.outcome() == DepsMap.Outcome.BUILT || r.outcome() == DepsMap.Outcome.PARTIAL) ? r : null;
    }

    /**
     * Why the map is due now, or null when it is not: {@code no map yet}, {@code the POM changed} or
     * {@code deps.internalGroups changed}. Never due without {@code deps.internalGroups} or without a root
     * {@code pom.xml}.
     */
    public String dueReason() {
        List<String> groups = internalGroups();
        if (groups.isEmpty() || !hasPom()) {
            return null;
        }
        DepsMap.Result s = stored();
        return s == null ? "no map yet" : staleReason(s, groups);
    }

    private String staleReason(DepsMap.Result s, List<String> groups) {
        String sha = DepsMap.pomSha256(engine.root());
        if (s.pomSha256() == null || !s.pomSha256().equals(sha)) {
            return "the POM changed";
        }
        if (!new LinkedHashSet<>(s.internalGroups()).equals(new LinkedHashSet<>(groups))) {
            return "deps.internalGroups changed";
        }
        return null;
    }

    // ---- building ----

    /**
     * What one build gave: the result (null when the builder threw, or when nothing was due), and one line for the
     * answer: a warning when the map failed or is partial, else what was built.
     */
    public record Built(DepsMap.Result result, String line, boolean warning) {
    }

    /** Spec 9.4's first two moments: builds the map when it is due. Null when it is not due. */
    public Built buildIfDue(String feature, String moment) {
        String why = dueReason();
        return why == null ? null : build(feature, moment, why);
    }

    /**
     * Spec 9.4's third moment, before a knowledge feature match: builds the map again when one is stored and the POM
     * (or {@code deps.internalGroups}) changed since. Null when there is no map or it is current. A warning goes into
     * the knowledge notices, so the next answer names it.
     */
    public Built rebuildIfStale(String feature) {
        List<String> groups = internalGroups();
        if (groups.isEmpty() || !hasPom()) {
            return null;
        }
        DepsMap.Result s = stored();
        String why = s == null ? null : staleReason(s, groups);
        if (why == null) {
            return null;
        }
        Built b = build(feature, MOMENT_FEATURE_MATCH, why);
        if (b != null && b.warning()) {
            engine.store().update(feature, st -> st.knowledgeOrNew().notices.add(b.line()));
        }
        return b;
    }

    /**
     * Builds the map now, as a mechanical step: the marker while it runs, the events after. Never throws for the map
     * itself: a builder that throws is a failed map. Null when the builder found nothing to do (not configured, no POM).
     */
    Built build(String feature, String moment, String why) {
        long pid = ProcessHandle.current().pid();
        boolean ours = mark(feature, pid);
        DepsMap.Result r = null;
        String error = null;
        try {
            r = engine.depsBuilder().build(engine.root(), engine.config());
        } catch (RuntimeException e) {
            error = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        } finally {
            if (ours) {
                unmark(feature, pid);
            }
        }
        if (r != null && !r.written()) {
            return null;
        }
        DepsMap.Result result = r;
        String failure = error;
        engine.store().update(feature, st -> record(st, result, failure, moment, why));
        if (result == null) {
            return new Built(null, notBuiltLine(failure), true);
        }
        return switch (result.outcome()) {
            case BUILT -> new Built(result, builtLine(result), false);
            case PARTIAL -> new Built(result, partialLine(result), true);
            default -> new Built(result, notBuiltLine(result.failure()), true);
        };
    }

    /** Sets the marker unless another is set; true when this call set it. Best effort: a marker never stops the map. */
    private boolean mark(String feature, long pid) {
        boolean[] ours = {false};
        try {
            engine.store().update(feature, st -> {
                if (st.mechanical == null) {
                    FeatureState.Mechanical m = new FeatureState.Mechanical();
                    m.kind = KIND;
                    m.startedAt = engine.clock().iso();
                    m.pid = pid;
                    st.mechanical = m;
                    ours[0] = true;
                }
            });
        } catch (RuntimeException e) {
            return false;
        }
        return ours[0];
    }

    private void unmark(String feature, long pid) {
        try {
            engine.store().update(feature, st -> {
                if (st.mechanical != null && st.mechanical.pid == pid && KIND.equals(st.mechanical.kind)) {
                    st.mechanical = null;
                }
            });
        } catch (RuntimeException e) {
            // best effort: MechanicalStep clears a marker this process left
        }
    }

    private void record(FeatureState st, DepsMap.Result r, String error, String moment, String why) {
        if (r != null && (r.outcome() == DepsMap.Outcome.BUILT || r.outcome() == DepsMap.Outcome.PARTIAL)) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("outcome", r.outcome().word());
            d.put("artifacts", r.artifacts().size());
            d.put("parents", r.count(DepsMap.Kind.PARENT));
            d.put("boms", r.count(DepsMap.Kind.BOM));
            d.put("dependencies", r.count(DepsMap.Kind.DEPENDENCY));
            d.put("missing", r.missing().size());
            d.put("cut", r.cutTotal());
            d.put("pomSha256", r.pomSha256());
            d.put("moment", moment);
            d.put("why", why);
            st.record(engine.clock(), EVENT_BUILT, d);
        }
        if (r == null || r.failed()) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("cause", CAUSE);
            d.put("outcome", r == null ? DepsMap.Outcome.FAILED.word() : r.outcome().word());
            d.put("failure", r == null ? error : r.failure() != null ? r.failure() : firstMissing(r));
            d.put("missing", r == null ? 0 : r.missing().size());
            d.put("pomSha256", r == null ? DepsMap.pomSha256(engine.root()) : r.pomSha256());
            d.put("moment", moment);
            d.put("why", why);
            st.record(engine.clock(), EVENT_FAILED, d);
        }
    }

    // ---- the lines ----

    /** {@code dependency map built: 6 artifacts (3 parents, 1 BOM, 2 dependencies), 0 missing, 0 cut}: no library text. */
    static String mapLine(DepsMap.Result r) {
        return "dependency map " + r.outcome().word() + ": " + r.counts() + ", " + r.missing().size() + " missing, "
                + r.cutTotal() + " cut";
    }

    private String builtLine(DepsMap.Result r) {
        return "The dependency map is built: " + r.counts() + (r.cutTotal() > 0 ? ", " + r.cutTotal()
                + " cut by deps.maxDepth or deps.maxArtifacts" : "") + ". `aisdlc deps show` prints it.";
    }

    private static String partialLine(DepsMap.Result r) {
        return "The dependency map is partial: " + r.missing().size() + " missing (" + firstMissing(r) + "). The workflow "
                + "goes on; `aisdlc deps show` lists what is missing, and `aisdlc deps map` tries again.";
    }

    private static String notBuiltLine(String failure) {
        return "The dependency map was not built: " + text(failure) + ". The workflow goes on; run `aisdlc deps map` to "
                + "try again.";
    }

    private static String firstMissing(DepsMap.Result r) {
        if (r.missing().isEmpty()) {
            return "nothing listed";
        }
        DepsMap.Missing m = r.missing().get(0);
        return m.coordinates() + ": " + m.reason();
    }

    /** Library and Maven text on one line, without control characters or a trailing full stop. */
    private static String text(String s) {
        String t = DepsMap.clean(s == null || s.isBlank() ? "no reason given" : s).strip();
        while (t.endsWith(".")) {
            t = t.substring(0, t.length() - 1).strip();
        }
        return t;
    }

    // ---- what the matcher, the briefs, status and the timeline read ----

    /**
     * The artifacts of the usable map, {@code group:artifact:version} (spec 9.3): the map's own artifacts only, not
     * what brought them in, nor what is missing or was cut. Empty without a usable map.
     */
    public List<String> artifactCoordinates() {
        DepsMap.Result r = usable();
        return r == null ? List.of() : coordinates(r);
    }

    /** The map's artifacts as {@code group:artifact:version}, each once, in the map's order. */
    static List<String> coordinates(DepsMap.Result r) {
        List<String> out = new ArrayList<>();
        for (DepsMap.Artifact a : r.artifacts()) {
            if (a.groupId() == null || a.artifactId() == null || a.groupId().isBlank() || a.artifactId().isBlank()) {
                continue;
            }
            String c = a.groupId() + ":" + a.artifactId() + (a.version() == null || a.version().isBlank() ? "" : ":" + a.version());
            if (!out.contains(c)) {
                out.add(c);
            }
        }
        return out;
    }

    /**
     * The technical briefs' {@code depsMap} value (spec 6.2, 9.3; check 5 of the technical run): the map's path, its
     * result, and the two commands that read it. {@value #NONE} without a usable map.
     */
    public String briefLine() {
        DepsMap.Result r = usable();
        Paths paths = engine.paths();
        if (r == null || !Files.isRegularFile(paths.depsMap())) {
            return NONE;
        }
        return "`" + paths.rel(paths.depsMap()) + "`: " + mapLine(r) + ". Print it with `aisdlc deps show`. Search the "
                + "sources and signatures of its libraries with `aisdlc deps find <text|class>`. Check each technical "
                + "requirement against it.";
    }

    /**
     * True once the map's moment has passed for the feature: {@code input done} was run, a build was recorded, or quick
     * mode is past its plan's first run.
     */
    static boolean momentPassed(FeatureState s) {
        if (s.inputs != null && s.inputs.doneAt != null) {
            return true;
        }
        if (FeatureState.MODE_QUICK.equals(s.mode) && (s.stage > 6 || s.plan.attempts > 0)) {
            return true;
        }
        return s.history.stream().anyMatch(h -> EVENT_BUILT.equals(h.event) || EVENT_FAILED.equals(h.event));
    }

    /**
     * The timeline's badge (spec 9.5): {@code deps.internalGroups} is set, the repo has a root {@code pom.xml}, the
     * map's moment has passed, and there is no map or it failed.
     */
    public boolean notBuilt(FeatureState s) {
        if (!configured() || !hasPom() || !momentPassed(s)) {
            return false;
        }
        DepsMap.Result r = stored();
        return r == null || r.outcome() == DepsMap.Outcome.FAILED;
    }

    /**
     * {@code status}'s line (spec 9.1): "Dependency map not built" when {@link #notBuilt}; "Dependency map partial"
     * with the count of what is missing; else null.
     */
    public String statusLine(FeatureState s) {
        if (!configured() || !hasPom() || !momentPassed(s)) {
            return null;
        }
        DepsMap.Result r = stored();
        if (r == null) {
            return "Dependency map not built. The workflow goes on without it; `aisdlc deps map` builds it.";
        }
        if (r.outcome() == DepsMap.Outcome.FAILED) {
            return "Dependency map not built: " + text(r.failure()) + ". The workflow goes on without it; `aisdlc deps map` "
                    + "tries again.";
        }
        if (r.outcome() == DepsMap.Outcome.PARTIAL) {
            return "Dependency map partial: " + r.missing().size() + " missing (`aisdlc deps show` lists them).";
        }
        return null;
    }

    /** {@code status --json}'s {@code depsMap} block; null without {@code deps.internalGroups}. */
    public Map<String, Object> statusData(FeatureState s) {
        if (!configured()) {
            return null;
        }
        DepsMap.Result r = stored();
        Map<String, Object> x = new LinkedHashMap<>();
        x.put("internalGroups", internalGroups());
        x.put("outcome", r == null ? null : r.outcome().word());
        x.put("builtAt", r == null ? null : r.builtAt());
        x.put("artifacts", r == null ? 0 : r.artifacts().size());
        x.put("missing", r == null ? 0 : r.missing().size());
        x.put("cut", r == null ? 0 : r.cutTotal());
        x.put("current", r != null && DepsMap.current(engine.root()));
        x.put("notBuilt", notBuilt(s));
        return x;
    }
}
