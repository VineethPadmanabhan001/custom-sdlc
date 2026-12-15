package aisdlc.engine;

import aisdlc.build.PrecheckResult;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.Matcher;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * The retro's evidence (slice 2, DD-32, T-16; spec 10.2): gathered in code from the state, the review findings, the
 * knowledge read log, the griller's flags, the POM and the dependency map. It reads only; nothing here writes.
 *
 * <p><b>Signals</b> point at a skill, or at a skill that is missing, and any new one starts a retro run. Each has a
 * stable key, its kind and its subject, so "a new signal" is one whose key the last reported run did not see
 * ({@code retro.seen}):
 * <ul>
 *   <li>{@code gap:<task>:<skill>}: a knowledge gap (layer 4);</li>
 *   <li>{@code waiver:<skill>:<task or feature>:<rule or all>}: the developer's waiver, with its reason;</li>
 *   <li>{@code show:<skill>:<work or stage-n>}: {@code knowledge show} of a skill that the step's brief did not carry;</li>
 *   <li>{@code find:<words>}: {@code knowledge find} with no result, or {@code knowledge show} of an ID that is not in
 *       the catalogue (a missing skill);</li>
 *   <li>{@code finding:<RF-id>}: a review finding that cites a {@code Must} rule;</li>
 *   <li>{@code fix:<P1-fix-1>}: a fix from human review comments ({@code aisdlc fix}) in a phase whose tasks used a skill;</li>
 *   <li>{@code drift:<skill>:<group:artifact>:<major>}: the build uses another major version of an artifact than the one
 *       the skill names;</li>
 *   <li>{@code flag:<skill>:<hash>}: the griller's knowledge flag.</li>
 * </ul>
 * <b>Context</b> is given to a run with the signals but never starts one: {@code attempt:<work>:<n>}, a failed attempt on
 * a task that used a skill, with the precheck's first error lines; {@code repeat:<title>}, review findings that cite no
 * rule and came up more than once in the feature. The retro's own steps (owner {@code stage-12}) are never evidence.
 */
public final class RetroEvidence {

    public static final String GAP = "gap";
    public static final String WAIVER = "waiver";
    public static final String SHOW = "show";
    public static final String FIND = "find";
    public static final String FINDING = "finding";
    public static final String FIX = "fix";
    public static final String DRIFT = "drift";
    public static final String FLAG = "flag";
    /** The kinds of signal, in the order they are listed. */
    public static final List<String> SIGNAL_KINDS = List.of(GAP, WAIVER, SHOW, FIND, FINDING, FIX, DRIFT, FLAG);

    public static final String ATTEMPT = "attempt";
    public static final String REPEAT = "repeat";
    /** The kinds of context. */
    public static final List<String> CONTEXT_KINDS = List.of(ATTEMPT, REPEAT);

    /** The precheck's error lines a failed attempt carries at most. */
    static final int ERROR_LINES = 5;

    private static final Pattern FIX_WORK = Pattern.compile("^P(\\d+)-fix-\\d+$");
    private static final Pattern WORK_PHASE = Pattern.compile("^(P\\d+)-.*$");
    private static final Pattern TASK_WORK = Pattern.compile("^P\\d+-T\\d+$");
    private static final Pattern REVIEW_FILE = Pattern.compile("p(\\d+)\\.json");

    /**
     * One item of the evidence.
     *
     * @param key    its stable key: kind and subject
     * @param kind   one of {@link #SIGNAL_KINDS} or {@link #CONTEXT_KINDS}
     * @param skills the skills it concerns (empty for a missing skill and for a repeated finding)
     * @param text   one line for the agent and the developer
     */
    public record Item(String key, String kind, List<String> skills, String text) {

        public Item {
            skills = List.copyOf(skills);
        }

        /** As a JSON-friendly map. */
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key);
            m.put("kind", kind);
            m.put("skills", skills);
            m.put("text", text);
            return m;
        }
    }

    /** What was gathered: the signals and the context, each in a fixed order. */
    public record Gathered(List<Item> signals, List<Item> context) {

        public Gathered {
            signals = List.copyOf(signals);
            context = List.copyOf(context);
        }

        /** The signals whose key is not in {@code seen}. */
        public List<Item> newSignals(Collection<String> seen) {
            Set<String> s = seen == null ? Set.of() : new LinkedHashSet<>(seen);
            return signals.stream().filter(i -> !s.contains(i.key())).toList();
        }

        public List<String> signalKeys() {
            return signals.stream().map(Item::key).toList();
        }

        /** Every key, signals then context. */
        public List<String> keys() {
            List<String> out = new ArrayList<>(signalKeys());
            context.forEach(i -> out.add(i.key()));
            return out;
        }

        /** The skills the signals concern, then those of the context, each once. */
        public List<String> skills() {
            Set<String> out = new LinkedHashSet<>();
            signals.forEach(i -> out.addAll(i.skills()));
            context.forEach(i -> out.addAll(i.skills()));
            return new ArrayList<>(out);
        }

        /** One line: how many signals (and how many are new), and how many context items. */
        public String summary(Collection<String> seen) {
            int fresh = newSignals(seen).size();
            return signals.size() + " signal" + (signals.size() == 1 ? "" : "s") + " (" + fresh + " new), "
                    + context.size() + " context item" + (context.size() == 1 ? "" : "s");
        }

        /** As a JSON-friendly map, each signal marked new or seen. */
        public Map<String, Object> toMap(Collection<String> seen) {
            Set<String> s = seen == null ? Set.of() : new LinkedHashSet<>(seen);
            List<Map<String, Object>> sig = new ArrayList<>();
            for (Item i : signals) {
                Map<String, Object> m = i.toMap();
                m.put("new", !s.contains(i.key()));
                sig.add(m);
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("signals", sig);
            m.put("context", context.stream().map(Item::toMap).toList());
            return m;
        }
    }

    private final Engine engine;
    private final KnowledgeLayers layers;

    public RetroEvidence(Engine engine) {
        this(engine, new KnowledgeLayers(engine));
    }

    RetroEvidence(Engine engine, KnowledgeLayers layers) {
        this.engine = engine;
        this.layers = layers;
    }

    /** Gathers the evidence of a feature now. */
    public Gathered gather(String feature) {
        FeatureState s = engine.store().read(feature);
        FeatureState.Knowledge k = s.knowledge;
        Map<String, Item> signals = new LinkedHashMap<>();
        List<ReviewFindings.Finding> findings = findings(feature, s);
        if (k != null) {
            gaps(k, signals);
            waivers(k, signals);
        }
        reads(feature, s, signals);
        ruleFindings(findings, signals);
        if (k != null) {
            fixes(s, k, signals);
            drift(s, k, signals);
            flags(k, signals);
        }
        List<Item> context = new ArrayList<>();
        if (k != null) {
            attempts(feature, s, k, context);
        }
        repeats(findings, context);
        return new Gathered(new ArrayList<>(signals.values()), context);
    }

    private static void put(Map<String, Item> out, Item i) {
        out.putIfAbsent(i.key(), i);
    }

    // ---- signals ----

    private static void gaps(FeatureState.Knowledge k, Map<String, Item> out) {
        for (FeatureState.Gap g : k.gaps) {
            if (g.id == null) {
                continue;
            }
            put(out, new Item(GAP + ":" + g.task + ":" + g.id, GAP, List.of(g.id), "Knowledge gap in " + g.task + ": "
                    + g.id + (g.source == null ? "" : " (" + g.source + ")") + " matched the task's diff ("
                    + nz(g.where) + "), but the task's brief did not carry it."));
        }
    }

    private static void waivers(FeatureState.Knowledge k, Map<String, Item> out) {
        for (FeatureState.Waiver w : k.waivers) {
            if (w.id == null) {
                continue;
            }
            String scope = (w.rule == null ? "the whole skill" : "rule " + w.rule) + " "
                    + (w.task == null ? "for the whole feature" : "for task " + w.task);
            put(out, new Item(WAIVER + ":" + w.id + ":" + (w.task == null ? "feature" : w.task) + ":"
                    + (w.rule == null ? "all" : w.rule), WAIVER, List.of(w.id), "The developer waived " + w.id + ", " + scope
                    + ". Reason: " + oneLine(w.reason) + "."));
        }
    }

    /** {@code knowledge show} of a skill the step's brief did not carry, and finds that found nothing. */
    private void reads(String feature, FeatureState s, Map<String, Item> out) {
        List<KnowledgeReads.Read> reads = new KnowledgeReads(engine).read(feature);
        if (reads.isEmpty()) {
            return;
        }
        Map<String, Map<String, Object>> issued = issuedSteps(s);
        Catalogue c = layers.catalogue();
        for (KnowledgeReads.Read r : reads) {
            Map<String, Object> step = r.step() == null ? null : issued.get(r.step());
            if (step != null && RetroStage.KEY.equals(step.get("owner"))) {
                continue; // the retro's own reads
            }
            String where = where(step);
            if (KnowledgeReads.FIND.equals(r.kind()) && r.hits() == 0 && r.words() != null && !r.words().isBlank()) {
                String words = r.words().strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
                put(out, new Item(FIND + ":" + words, FIND, List.of(), "`knowledge find " + words + "` found nothing"
                        + (where == null ? "" : " (" + where + ")") + ": a skill may be missing."));
            } else if (KnowledgeReads.SHOW.equals(r.kind()) && r.id() != null) {
                if (r.hits() == 0 || !c.contains(c.resolve(r.id()))) {
                    String id = r.id().strip();
                    put(out, new Item(FIND + ":" + id.toLowerCase(Locale.ROOT), FIND, List.of(), "`knowledge show " + id
                            + "` found no such skill" + (where == null ? "" : " (" + where + ")") + ": a skill may be missing."));
                    continue;
                }
                if (step == null) {
                    continue; // a person's read: no brief to compare with
                }
                String id = c.resolve(r.id());
                if (!carried(s, step).contains(id)) {
                    String subject = subject(step);
                    put(out, new Item(SHOW + ":" + id + ":" + subject, SHOW, List.of(id), "The agent of " + where
                            + " looked up " + id + " with `knowledge show`, but its brief did not carry the skill."));
                }
            }
        }
    }

    /** The {@code step.issued} records by step ID. */
    private static Map<String, Map<String, Object>> issuedSteps(FeatureState s) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if ("step.issued".equals(h.event) && h.detail != null && h.detail.get("id") != null) {
                out.put(String.valueOf(h.detail.get("id")), h.detail);
            }
        }
        return out;
    }

    private static String subject(Map<String, Object> step) {
        Object work = step.get("work");
        if (work != null) {
            return String.valueOf(work);
        }
        Object stage = step.get("stage");
        return "stage-" + (stage == null ? "?" : stage);
    }

    private static String where(Map<String, Object> step) {
        if (step == null) {
            return null;
        }
        Object work = step.get("work");
        Object agent = step.get("agent");
        return (work != null ? "task " + work : "stage " + step.get("stage")) + (agent == null ? "" : ", " + agent);
    }

    /**
     * The skills the step's brief carried: a task's brief skills (none when the task had no skill); at stage 9 the review's
     * skills of the phase (of every phase when the step names none); up to stage 7 the feature's matches. Unknown: the
     * feature's matches and every brief's skills.
     */
    private static Set<String> carried(FeatureState s, Map<String, Object> step) {
        Set<String> out = new LinkedHashSet<>();
        FeatureState.Knowledge k = s.knowledge;
        if (k == null) {
            return out;
        }
        String work = step.get("work") == null ? null : String.valueOf(step.get("work"));
        int stage = step.get("stage") instanceof Number n ? n.intValue() : -1;
        if (work != null && TASK_WORK.matcher(work).matches()) {
            FeatureState.TaskKnowledge t = k.tasks.get(work);
            if (t != null) {
                t.brief.forEach(b -> out.add(b.id));
            }
            return out;
        }
        if (stage == 9) {
            java.util.regex.Matcher m = work == null ? null : WORK_PHASE.matcher(work);
            if (m != null && m.matches()) {
                FeatureState.ReviewKnowledge r = k.reviews.get(m.group(1));
                if (r != null) {
                    r.skills.forEach(b -> out.add(b.id));
                }
            } else {
                k.reviews.values().forEach(r -> r.skills.forEach(b -> out.add(b.id)));
            }
            return out;
        }
        k.applied.forEach(a -> out.add(a.id));
        if (stage < 0 || stage > 7) {
            k.tasks.values().forEach(t -> t.brief.forEach(b -> out.add(b.id)));
            k.reviews.values().forEach(r -> r.skills.forEach(b -> out.add(b.id)));
        }
        return out;
    }

    private static void ruleFindings(List<ReviewFindings.Finding> findings, Map<String, Item> out) {
        for (ReviewFindings.Finding f : findings) {
            if (f.rule == null || f.rule.isBlank() || f.id == null) {
                continue;
            }
            int colon = f.rule.lastIndexOf(':');
            String skill = colon > 0 ? f.rule.substring(0, colon) : f.rule;
            put(out, new Item(FINDING + ":" + f.id, FINDING, List.of(skill), "Review finding " + f.id + " ("
                    + nz(f.severity) + ", " + nz(f.status) + (f.task == null ? "" : ", task " + f.task) + ") cites "
                    + f.rule + ": " + oneLine(f.title) + ". " + oneLine(f.detail)));
        }
    }

    /** A phase fix after human review comments, in a phase whose tasks used skills. */
    private void fixes(FeatureState s, FeatureState.Knowledge k, Map<String, Item> out) {
        for (Map.Entry<String, FeatureState.Work> e : s.work.entrySet()) {
            java.util.regex.Matcher m = FIX_WORK.matcher(e.getKey());
            if (!m.matches()) {
                continue;
            }
            String phase = "P" + m.group(1);
            Set<String> skills = new LinkedHashSet<>();
            List<String> tasks = new ArrayList<>();
            for (Map.Entry<String, FeatureState.TaskKnowledge> t : k.tasks.entrySet()) {
                if (t.getKey().startsWith(phase + "-") && t.getValue() != null && !t.getValue().brief.isEmpty()) {
                    tasks.add(t.getKey());
                    t.getValue().brief.forEach(b -> skills.add(b.id));
                }
            }
            if (skills.isEmpty()) {
                continue;
            }
            String comments = commentsFile(s, phase);
            put(out, new Item(FIX + ":" + e.getKey(), FIX, new ArrayList<>(skills), "The fix " + e.getKey() + " changed phase "
                    + phase + " after human review comments on its PR" + (comments == null ? "" : " (" + comments + ")")
                    + ". The phase's tasks " + String.join(", ", tasks) + " used " + String.join(", ", skills) + "."));
        }
    }

    private String commentsFile(FeatureState s, String phase) {
        FeatureState.Phase p = s.phaseById(phase);
        String branch = p != null && p.branch != null ? p.branch : FeatureState.MODE_QUICK.equals(s.mode)
                ? s.branches.get("plan") : null;
        if (branch == null || branch.isBlank()) {
            return null;
        }
        return engine.paths().rel(engine.paths().prComments(s.feature, Paths.shortName(branch)));
    }

    /** The drift the matches recorded, and the drift of the feature's skills against the POM and the map now. */
    private void drift(FeatureState s, FeatureState.Knowledge k, Map<String, Item> out) {
        for (FeatureState.Applied a : k.applied) {
            if (a.drift != null && a.id != null) {
                Integer found = major(a.drift.version);
                put(out, driftItem(a.id, a.drift.artifact, a.drift.major, a.drift.version, found, nz(a.where)));
            }
        }
        Set<String> used = new LinkedHashSet<>();
        k.applied.forEach(a -> used.add(a.id));
        k.tasks.values().forEach(t -> t.brief.forEach(b -> used.add(b.id)));
        Catalogue c = layers.catalogue();
        if (c.skills().isEmpty() || used.isEmpty()) {
            return;
        }
        List<Matcher.Match> matches = new ArrayList<>(Matcher.artifacts(c,
                KnowledgeLayers.pomCoordinates(engine.root().resolve("pom.xml")), "pom.xml"));
        matches.addAll(Matcher.artifacts(c, new DepsSteps(engine).artifactCoordinates(), "the dependency map")); // a built or partial map only (WP62)
        for (Matcher.Match m : matches) {
            if (m.drift() != null && used.contains(m.id())) {
                put(out, driftItem(m.id(), m.drift().artifact(), m.drift().major(), m.drift().version(),
                        major(m.drift().version()), m.where()));
            }
        }
    }

    private static Item driftItem(String skill, String artifact, int skillMajor, String version, Integer found, String where) {
        return new Item(DRIFT + ":" + skill + ":" + artifact + ":" + (found == null ? version : found), DRIFT, List.of(skill),
                skill + " was written for " + artifact + " major version " + skillMajor + ", and the build uses " + version
                        + " (" + where + ").");
    }

    private static void flags(FeatureState.Knowledge k, Map<String, Item> out) {
        for (Map<String, Object> f : k.flags) {
            Object skill = f.get("skill");
            if (skill == null) {
                continue;
            }
            String says = str(f.get("says"));
            String but = str(f.get("but"));
            String where = str(f.get("where"));
            String hash = Ids.sha256(says + "\n" + but + "\n" + where).substring(0, 8);
            put(out, new Item(FLAG + ":" + skill + ":" + hash, FLAG, List.of(String.valueOf(skill)), "The griller flagged "
                    + skill + ": it says " + oneLine(says) + ", but " + oneLine(but)
                    + (where.isEmpty() ? "" : " (" + oneLine(where) + ")") + "."));
        }
    }

    // ---- context ----

    /** Failed attempts on tasks whose brief carried a skill, with the precheck's first error lines. */
    private void attempts(String feature, FeatureState s, FeatureState.Knowledge k, List<Item> out) {
        for (Map.Entry<String, FeatureState.Work> e : s.work.entrySet()) {
            FeatureState.TaskKnowledge tk = k.tasks.get(e.getKey());
            if (tk == null || tk.brief.isEmpty()) {
                continue;
            }
            List<String> skills = tk.brief.stream().map(b -> b.id).toList();
            for (FeatureState.Attempt a : e.getValue().attempts) {
                if (!a.counted || "green".equals(a.result)) {
                    continue;
                }
                out.add(new Item(ATTEMPT + ":" + e.getKey() + ":" + a.n, ATTEMPT, skills, e.getKey() + " attempt " + a.n
                        + (a.agent == null ? "" : " (" + a.agent + ")") + " was " + nz(a.result) + errors(feature, a)));
            }
        }
    }

    private String errors(String feature, FeatureState.Attempt a) {
        List<String> lines = new ArrayList<>();
        if (a.precheck != null) {
            try {
                Path f = engine.paths().precheckFile(feature, a.precheck);
                if (Files.isRegularFile(f)) {
                    PrecheckResult r = Json.read(f, PrecheckResult.class);
                    if (r.failure != null) {
                        if (r.failure.summary != null && !r.failure.summary.isBlank()) {
                            lines.add(oneLine(r.failure.summary));
                        }
                        if (r.failure.excerpt != null) {
                            r.failure.excerpt.lines().map(String::strip).filter(l -> !l.isEmpty())
                                    .limit(ERROR_LINES).forEach(l -> lines.add(cut(l, 200)));
                        }
                    }
                }
            } catch (RuntimeException ex) {
                // an unreadable precheck file gives no lines
            }
        }
        if (lines.isEmpty() && a.summary != null && !a.summary.isBlank()) {
            lines.add(oneLine(a.summary));
        }
        List<String> first = lines.subList(0, Math.min(lines.size(), ERROR_LINES));
        return first.isEmpty() ? "." : ": " + String.join(" | ", first);
    }

    /** Findings that cite no rule and came up more than once (the same title). */
    private static void repeats(List<ReviewFindings.Finding> findings, List<Item> out) {
        Map<String, List<ReviewFindings.Finding>> by = new LinkedHashMap<>();
        for (ReviewFindings.Finding f : findings) {
            if ((f.rule != null && !f.rule.isBlank()) || f.title == null || f.title.isBlank()) {
                continue;
            }
            by.computeIfAbsent(f.title.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " "), x -> new ArrayList<>()).add(f);
        }
        for (Map.Entry<String, List<ReviewFindings.Finding>> e : by.entrySet()) {
            if (e.getValue().size() < 2) {
                continue;
            }
            List<String> ids = e.getValue().stream().map(f -> f.id + (f.task == null ? "" : " (" + f.task + ")")).toList();
            out.add(new Item(REPEAT + ":" + cut(e.getKey(), 80), REPEAT, List.of(), e.getValue().size()
                    + " review findings cite no rule and have the title \"" + oneLine(e.getValue().get(0).title) + "\": "
                    + String.join(", ", ids) + "."));
        }
    }

    // ---- the review findings of every phase ----

    /**
     * The findings of every phase, in phase order. A phase's file is read from the working tree when the phase's branch
     * is checked out, else from the phase's branch, else from the working tree: after the last phase PR the developer
     * may be on any branch, and each phase's file is committed on its own branch.
     */
    List<ReviewFindings.Finding> findings(String feature, FeatureState s) {
        Set<Integer> phases = new TreeSet<>();
        for (FeatureState.Phase p : s.phases) {
            if (p.id != null && p.id.matches("P\\d+")) {
                phases.add(Integer.parseInt(p.id.substring(1)));
            }
        }
        Path dir = engine.paths().reviewsDir(feature);
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                files.forEach(f -> {
                    java.util.regex.Matcher m = REVIEW_FILE.matcher(f.getFileName().toString());
                    if (m.matches()) {
                        phases.add(Integer.parseInt(m.group(1)));
                    }
                });
            } catch (java.io.IOException e) {
                // the files listed by the state are still read
            }
        }
        List<ReviewFindings.Finding> out = new ArrayList<>();
        String current = currentBranch();
        for (int n : phases) {
            ReviewFindings f = reviewFile(feature, s, n, current);
            if (f != null && f.findings != null) {
                out.addAll(f.findings);
            }
        }
        return out;
    }

    private ReviewFindings reviewFile(String feature, FeatureState s, int n, String current) {
        Path file = engine.paths().reviewFindingsJson(feature, n);
        FeatureState.Phase p = s.phaseById("P" + n);
        String branch = p != null && p.branch != null ? p.branch : FeatureState.MODE_QUICK.equals(s.mode)
                ? s.branches.get("plan") : null;
        try {
            if (Files.isRegularFile(file) && (branch == null || branch.equals(current))) {
                return ReviewFindings.read(engine.paths(), feature, "P" + n);
            }
            if (branch != null) {
                String rel = engine.paths().rel(file);
                aisdlc.core.Git.Result r = engine.git().exec("show", branch + ":" + rel);
                if (r.exitCode() == 0 && !r.out().isBlank()) {
                    return Json.mapper().readValue(r.out(), ReviewFindings.class);
                }
            }
            if (Files.isRegularFile(file)) {
                return ReviewFindings.read(engine.paths(), feature, "P" + n);
            }
        } catch (Exception e) {
            // a file that cannot be read gives no findings
        }
        return null;
    }

    private String currentBranch() {
        try {
            return engine.git().currentBranch();
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---- small helpers ----

    /** The major version of a version text ({@code 3.1.0}, {@code v2}); null when it has none. */
    static Integer major(String version) {
        if (version == null) {
            return null;
        }
        java.util.regex.Matcher m = Pattern.compile("^[vV]?(\\d+)").matcher(version.strip());
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).strip();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    static String oneLine(String s) {
        return s == null ? "" : s.strip().replaceAll("\\s+", " ");
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
