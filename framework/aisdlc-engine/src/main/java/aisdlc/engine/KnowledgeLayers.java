package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.ingest.DesignModel;
import aisdlc.ingest.InputModel;
import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.Matcher;
import aisdlc.knowledge.Microskill;
import aisdlc.plan.PlanDoc;
import aisdlc.plan.PlanKnowledge;
import aisdlc.questions.ClarificationsDoc;
import aisdlc.questions.Notes;
import aisdlc.questions.TechnicalSources;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * The knowledge base in the engine (DD-28; slice 2 spec 8.3, design section 14.4.4): the jar's own rules, which an agent
 * cannot miss, and what the briefs carry.
 *
 * <ul>
 *   <li><b>Layer 1, the feature's matches</b> ({@link #refresh}): names and aliases in the design's chunks, the extra
 *       sources' chunks, the active notes and (before the planner) the TRs; artifacts in the root {@code pom.xml} and in
 *       the dependency map ({@code .aisdlc/local/deps.json}, when it exists). The {@code requires} chain is followed.
 *       They are stored in {@code knowledge.applied}: replaced before the first grilling round and before the planner,
 *       and only added to at every other moment. A skill first matched after the clarifications is new knowledge
 *       (T-22): it goes into the briefs of the tasks built after it, and {@code status} names it.</li>
 *   <li><b>Task matches</b> ({@link #task}): a TR the task covers whose {@code Source} is {@code skill <id>}; the
 *       skills with {@code aisdlc-when-operations: any} for a task with {@code Operations}; {@code aisdlc-when-files}
 *       against the task's plain paths. A brief carries the rule matches, the planner's {@code Uses} and their
 *       {@code requires} chain, less the waivers.</li>
 * </ul>
 *
 * <p>A feature with no knowledge source and no match keeps {@code knowledge} null: nothing here writes the state then,
 * and every brief value is empty, so its briefs are as before.
 */
public final class KnowledgeLayers {

    /** {@code matchedBy} of a skill that another matched skill requires. */
    public static final String BY_REQUIRES = "requires";
    /** {@code matchedBy} of a task's rule match through a TR whose source is the skill. */
    public static final String BY_TR = "tr";
    /** {@code matchedBy} of a task's rule match that is a feature match made after the clarifications (T-22). */
    public static final String BY_LATE = "late";

    /** Origins of a skill in a task's brief. */
    public static final String ORIGIN_RULE = "rule";
    public static final String ORIGIN_PLANNER = "planner";
    public static final String ORIGIN_REQUIRES = "requires";

    /** History event: the feature's matches changed. */
    public static final String EVENT_MATCHED = "knowledge.matched";

    private static final Pattern SKILL_SOURCE = Pattern.compile("(?i)\\bskill\\s+`?([a-z0-9][a-z0-9-]*\\.[a-z0-9][a-z0-9-]*)`?");
    private static final Pattern COORDINATE = Pattern.compile("^[A-Za-z0-9_.-]+:[A-Za-z0-9_.-]+(:[^:\\s]+)*$");

    private final Engine engine;
    private Catalogue catalogue;

    public KnowledgeLayers(Engine engine) {
        this.engine = engine;
    }

    /**
     * The catalogue of this machine: {@code <user home>\knowledge\catalogue.json}, else a scan of the sources (the
     * team kit's {@code knowledge/} included). Empty when there is none, or when it cannot be read: knowledge never
     * stops a step.
     */
    public Catalogue catalogue() {
        if (catalogue == null) {
            try {
                catalogue = Catalogue.load(engine.config(), engine.userHome(), engine.locations().teamDir());
            } catch (RuntimeException e) {
                catalogue = Catalogue.empty();
            }
        }
        return catalogue;
    }

    /** True when the catalogue holds at least one skill. */
    public boolean any() {
        return !catalogue().skills().isEmpty();
    }

    // ---- layer 1: the feature's matches ----

    /** One input text and the words that say where it is: {@code design chunk api-flow}, {@code note DN-001}. */
    record Text(String label, String text) {
    }

    /** One match of the feature, before it is stored. */
    record Found(String id, String source, String sha256, String by, String where, Matcher.Drift drift) {
    }

    /** The inputs the names and aliases are matched in, in this order: the design, the extra sources, the notes, the TRs. */
    List<Text> texts(String feature, boolean withTrs) {
        List<Text> out = new ArrayList<>();
        Path dir = engine.paths().featureDir(feature);
        if (Files.isRegularFile(engine.paths().designManifest(feature))) {
            try {
                for (DesignModel.Chunk c : DesignModel.load(dir).chunks()) {
                    if (c.file() != null && Files.isRegularFile(c.file())) {
                        out.add(new Text("design chunk " + c.id(), TextFiles.read(c.file())));
                    }
                }
            } catch (AisdlcException e) {
                // a design that cannot be read matches nothing
            }
        }
        try {
            for (InputModel.Source s : InputModel.load(engine.root(), feature)) {
                for (InputModel.Chunk c : s.chunks()) {
                    Path f = engine.root().resolve(c.file());
                    if (Files.isRegularFile(f)) {
                        out.add(new Text("input " + c.id(), TextFiles.read(f)));
                    }
                }
            }
        } catch (AisdlcException e) {
            // an extra source that cannot be read matches nothing
        }
        for (Notes.Note n : Notes.load(engine.root(), feature).active()) {
            out.add(new Text("note " + n.id(), n.text()));
        }
        if (withTrs) {
            ClarificationsDoc doc = clarifications(feature);
            if (doc != null) {
                for (ClarificationsDoc.Item tr : doc.technical()) {
                    out.add(new Text(tr.id(), tr.title() + "\n" + tr.key("Statement") + "\n" + tr.key("Source")));
                }
            }
        }
        return out;
    }

    /** The feature's matches as the rules see them now, the {@code requires} chain included; empty without a catalogue. */
    List<Found> match(String feature, boolean withTrs) {
        Catalogue c = catalogue();
        if (c.skills().isEmpty()) {
            return List.of();
        }
        Map<String, Found> direct = new LinkedHashMap<>();
        for (Text t : texts(feature, withTrs)) {
            for (Matcher.Match m : Matcher.text(c, t.text(), t.label())) {
                direct.putIfAbsent(m.id(), found(c, m, m.by() + " \"" + m.what() + "\" in " + t.label()));
            }
        }
        List<String> pom = pomCoordinates(engine.root().resolve("pom.xml"));
        for (Matcher.Match m : Matcher.artifacts(c, pom, "pom.xml")) {
            direct.putIfAbsent(m.id(), found(c, m, "artifact " + m.what() + " in " + m.where()));
        }
        List<String> deps = depsCoordinates(engine.paths().depsJson());
        for (Matcher.Match m : Matcher.artifacts(c, deps, "the dependency map")) {
            direct.putIfAbsent(m.id(), found(c, m, "artifact " + m.what() + " in " + m.where()));
        }
        Map<String, Found> all = new LinkedHashMap<>();
        for (Found f : direct.values()) {
            all.putIfAbsent(f.id(), f);
            follow(c, f.id(), all, direct);
        }
        return new ArrayList<>(all.values());
    }

    private static Found found(Catalogue c, Matcher.Match m, String where) {
        String sha = c.get(m.id()).map(Catalogue.Entry::sha256).orElse(null);
        return new Found(m.id(), m.source(), sha, m.by(), where, m.drift());
    }

    /** Adds what {@code id} requires, depth first, each once; a skill matched directly keeps its own match. */
    private static void follow(Catalogue c, String id, Map<String, Found> all, Map<String, Found> direct) {
        Catalogue.Entry e = c.get(id).orElse(null);
        if (e == null) {
            return;
        }
        for (String raw : e.requires()) {
            String r = c.resolve(raw);
            if (all.containsKey(r) || !c.contains(r)) {
                continue;
            }
            Found f = direct.get(r);
            if (f == null) {
                Catalogue.Entry req = c.get(r).orElseThrow();
                f = new Found(r, req.source(), req.sha256(), BY_REQUIRES, "required by " + id, null);
            }
            all.put(r, f);
            follow(c, r, all, direct);
        }
    }

    /**
     * Matches the feature now and stores the result in {@code knowledge.applied}.
     *
     * @param replace true at the two moments of layer 1 (before the first grilling round, before the planner): the
     *                list becomes the matches of now, each keeping when it was first matched; false at any other moment:
     *                only new matches are added
     * @param withTrs true from the planner on: the TRs of the record are matched too
     * @return the feature's matches as stored (empty when there are none)
     */
    public List<FeatureState.Applied> refresh(String feature, boolean replace, boolean withTrs) {
        FeatureState s = engine.store().read(feature);
        List<FeatureState.Applied> before = s.knowledge == null ? List.of() : s.knowledge.applied;
        if (!any()) {
            return before;
        }
        List<Found> found = match(feature, withTrs);
        List<String> beforeIds = before.stream().map(a -> a.id).toList();
        List<FeatureState.Applied> next = new ArrayList<>();
        String now = engine.clock().iso();
        if (replace) {
            for (Found f : found) {
                FeatureState.Applied old = before.stream().filter(a -> f.id().equals(a.id)).findFirst().orElse(null);
                next.add(applied(f, old == null ? now : old.at, old == null ? f.sha256() : old.sha256));
            }
        } else {
            next.addAll(before);
            for (Found f : found) {
                if (!beforeIds.contains(f.id())) {
                    next.add(applied(f, now, f.sha256()));
                }
            }
        }
        List<String> added = next.stream().map(a -> a.id).filter(id -> !beforeIds.contains(id)).toList();
        boolean same = sameMatches(before, next);
        if (same || (s.knowledge == null && next.isEmpty())) {
            return before;
        }
        boolean late = afterClarifications(s);
        FeatureState written = engine.store().update(feature, st -> {
            FeatureState.Knowledge k = st.knowledgeOrNew();
            k.applied = new ArrayList<>(next);
            if (late) {
                for (String id : added) {
                    if (!k.newSinceClarifications.contains(id)) {
                        k.newSinceClarifications.add(id);
                        FeatureState.Applied a = k.applied(id);
                        k.notices.add("New knowledge since the clarifications: " + id + " (" + a.source + "), " + a.where
                                + ". The briefs of the tasks built from now on carry it. Run /aisdlc:grill again if its "
                                + "questions matter.");
                    }
                }
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("moment", replace ? (withTrs ? "plan" : "grill") : "refresh");
            d.put("skills", next.stream().map(a -> a.id).toList());
            d.put("added", added);
            if (late && !added.isEmpty()) {
                d.put("afterClarifications", true);
            }
            st.record(engine.clock(), EVENT_MATCHED, d);
        });
        return written.knowledge.applied;
    }

    /** The feature's matches as the rules see them now, the TRs included, without storing them ({@code knowledge matches}). */
    public List<FeatureState.Applied> previewFeature(String feature) {
        List<FeatureState.Applied> out = new ArrayList<>();
        for (Found f : match(feature, true)) {
            out.add(applied(f, null, f.sha256()));
        }
        return out;
    }

    private static FeatureState.Applied applied(Found f, String at, String sha) {
        FeatureState.Applied a = new FeatureState.Applied();
        a.id = f.id();
        a.source = f.source();
        a.sha256 = sha;
        a.matchedBy = f.by();
        a.where = f.where();
        a.at = at;
        if (f.drift() != null) {
            FeatureState.Drift d = new FeatureState.Drift();
            d.artifact = f.drift().artifact();
            d.major = f.drift().major();
            d.version = f.drift().version();
            a.drift = d;
        }
        return a;
    }

    private static boolean sameMatches(List<FeatureState.Applied> a, List<FeatureState.Applied> b) {
        if (a.size() != b.size()) {
            return false;
        }
        for (int i = 0; i < a.size(); i++) {
            FeatureState.Applied x = a.get(i);
            FeatureState.Applied y = b.get(i);
            if (!Objects.equals(x.id, y.id) || !Objects.equals(x.matchedBy, y.matchedBy) || !Objects.equals(x.where, y.where)
                    || !Objects.equals(x.source, y.source)) {
                return false;
            }
        }
        return true;
    }

    /**
     * True once the clarifications are behind the feature: full mode from stage 6 (the planner's moment), quick mode
     * once the plan is done (stage 7 on); never in understand mode. A skill first matched then is new knowledge (T-22).
     */
    static boolean afterClarifications(FeatureState s) {
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            return false;
        }
        return FeatureState.MODE_QUICK.equals(s.mode) ? s.stage >= 7 : s.stage >= 6;
    }

    // ---- what the stages read ----

    /**
     * The feature's matches as stored, less those the developer waived for the whole feature. A skill matched only
     * through {@code requires} goes with them when no skill that is kept requires it (a false name match takes its
     * chain along).
     */
    public List<FeatureState.Applied> featureSkills(FeatureState s) {
        if (s.knowledge == null) {
            return List.of();
        }
        Set<String> kept = new LinkedHashSet<>();
        for (FeatureState.Applied a : s.knowledge.applied) {
            if (!featureWaived(s, a.id) && !BY_REQUIRES.equals(a.matchedBy)) {
                kept.add(a.id);
            }
        }
        Catalogue c = catalogue();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (FeatureState.Applied a : s.knowledge.applied) {
                if (kept.contains(a.id) || featureWaived(s, a.id) || !BY_REQUIRES.equals(a.matchedBy)) {
                    continue;
                }
                boolean required = kept.stream().anyMatch(k -> c.get(k).map(e -> e.requires().stream().map(c::resolve)
                        .anyMatch(a.id::equals)).orElse(a.where != null && a.where.equals("required by " + k)));
                if (required) {
                    kept.add(a.id);
                    grew = true;
                }
            }
        }
        List<FeatureState.Applied> out = new ArrayList<>();
        for (FeatureState.Applied a : s.knowledge.applied) {
            if (kept.contains(a.id)) {
                out.add(a);
            }
        }
        return out;
    }

    /** The feature's matches made before the clarifications, less the feature waivers: what the record must list. */
    public List<FeatureState.Applied> recordSkills(FeatureState s) {
        List<FeatureState.Applied> out = new ArrayList<>();
        for (FeatureState.Applied a : featureSkills(s)) {
            if (!s.knowledge.newSinceClarifications.contains(a.id)) {
                out.add(a);
            }
        }
        return out;
    }

    static boolean featureWaived(FeatureState s, String id) {
        return s.knowledge != null && s.knowledge.waivers.stream().anyMatch(w -> w.coversSkill(id, null) && w.task == null);
    }

    static boolean taskWaived(FeatureState s, String id, String task) {
        return s.knowledge != null && s.knowledge.waivers.stream().anyMatch(w -> w.coversSkill(id, task));
    }

    /**
     * The technical track's sources with the feature's matches (DD-27: a matched skill is a technical source). With
     * {@code beforeClarificationsOnly}, a skill first matched after the clarifications is left out (the record's check).
     */
    public TechnicalSources technicalSources(String feature, boolean beforeClarificationsOnly) {
        TechnicalSources t = TechnicalSources.read(engine.root(), feature);
        FeatureState s = engine.store().exists(feature) ? engine.store().read(feature) : null;
        if (s == null || s.knowledge == null) {
            return t;
        }
        List<FeatureState.Applied> list = beforeClarificationsOnly ? recordSkills(s) : featureSkills(s);
        if (list.isEmpty()) {
            return t;
        }
        Set<String> ids = new LinkedHashSet<>();
        list.forEach(a -> ids.add(a.id));
        return t.withKnowledge(ids);
    }

    /** One line of {@code ## Knowledge applied}: {@code <id> (<source>): <where it matched>}. */
    static String appliedLine(FeatureState.Applied a) {
        return a.id + " (" + a.source + "): " + a.where;
    }

    // ---- task matches (layer 1 for tasks, and the planner's Uses) ----

    /** One task's knowledge: its rule matches, its {@code Uses}, and the skills its brief carries. */
    public record TaskSkills(String task, List<FeatureState.Match> rules, List<String> uses,
                             List<FeatureState.BriefSkill> brief) {

        public boolean isEmpty() {
            return rules.isEmpty() && uses.isEmpty() && brief.isEmpty();
        }

        public List<String> briefIds() {
            return brief.stream().map(b -> b.id).toList();
        }
    }

    /** A task's rule matches (TR sources, operations, plain paths, and new knowledge since the clarifications). */
    List<FeatureState.Match> rules(PlanDoc.Task t, ClarificationsDoc clar, FeatureState s) {
        Catalogue c = catalogue();
        Map<String, FeatureState.Match> out = new LinkedHashMap<>();
        if (clar != null) {
            for (String req : t.requirements()) {
                if (!req.startsWith("TR-")) {
                    continue;
                }
                for (ClarificationsDoc.Item tr : clar.technical()) {
                    if (!tr.id().equals(req)) {
                        continue;
                    }
                    java.util.regex.Matcher m = SKILL_SOURCE.matcher(tr.key("Source"));
                    while (m.find()) {
                        String id = c.resolve(m.group(1));
                        if (c.contains(id) && !out.containsKey(id)) {
                            out.put(id, match(id, c.get(id).get().source(), BY_TR, tr.id() + " (Source: skill " + m.group(1)
                                    + ")"));
                        }
                    }
                }
            }
        }
        for (Matcher.Match m : Matcher.task(c, !t.operations().isEmpty(), t.files())) {
            String where = Matcher.BY_OPERATIONS.equals(m.by()) ? "the task names operations ("
                    + String.join(", ", t.operations()) + ")" : "Files " + m.where() + " matches " + m.what();
            out.putIfAbsent(m.id(), match(m.id(), m.source(), m.by(), where));
        }
        if (s != null && s.knowledge != null) {
            for (String id : s.knowledge.newSinceClarifications) {
                FeatureState.Applied a = s.knowledge.applied(id);
                if (a != null && c.contains(id)) {
                    out.putIfAbsent(id, match(id, a.source, BY_LATE, "new knowledge since the clarifications: " + a.where));
                }
            }
        }
        return new ArrayList<>(out.values());
    }

    private static FeatureState.Match match(String id, String source, String by, String where) {
        FeatureState.Match m = new FeatureState.Match();
        m.id = id;
        m.source = source;
        m.matchedBy = by;
        m.where = where;
        return m;
    }

    /**
     * What a task's brief carries: its rule matches and the planner's {@code Uses} (resolved through
     * {@code knowledge.replace}; an ID the catalogue does not hold is dropped), less the skills waived for the task,
     * then the {@code requires} chain of what is left, less the waived ones again. Each skill's origin is {@code rule},
     * {@code planner} or {@code requires}, in that order of precedence.
     */
    public TaskSkills task(PlanDoc.Task t, ClarificationsDoc clar, FeatureState s) {
        Catalogue c = catalogue();
        if (c.skills().isEmpty()) {
            return new TaskSkills(t.id(), List.of(), List.of(), List.of());
        }
        List<FeatureState.Match> rules = rules(t, clar, s);
        List<String> uses = new ArrayList<>();
        for (String id : t.uses()) {
            String r = c.resolve(id);
            if (c.contains(r) && !uses.contains(r)) {
                uses.add(r);
            }
        }
        Set<String> ruleIds = new LinkedHashSet<>();
        rules.forEach(m -> ruleIds.add(m.id));
        Set<String> start = new LinkedHashSet<>();
        for (String id : ruleIds) {
            if (!taskWaived(s, id, t.id())) {
                start.add(id);
            }
        }
        for (String id : uses) {
            if (!taskWaived(s, id, t.id())) {
                start.add(id);
            }
        }
        List<FeatureState.BriefSkill> brief = new ArrayList<>();
        for (String id : c.requiresChain(start)) {
            if (taskWaived(s, id, t.id())) {
                continue;
            }
            Catalogue.Entry e = c.get(id).orElseThrow();
            FeatureState.BriefSkill b = new FeatureState.BriefSkill();
            b.id = id;
            b.source = e.source();
            b.sha256 = e.sha256();
            b.origin = ruleIds.contains(id) ? ORIGIN_RULE : uses.contains(id) ? ORIGIN_PLANNER : ORIGIN_REQUIRES;
            brief.add(b);
        }
        return new TaskSkills(t.id(), rules, uses, brief);
    }

    /** Stores a task's knowledge ({@code knowledge.tasks}); nothing when the task has none and the feature none either. */
    public void recordTask(String feature, TaskSkills ts) {
        FeatureState s = engine.store().read(feature);
        if (ts.isEmpty() && (s.knowledge == null || !s.knowledge.tasks.containsKey(ts.task()))) {
            return;
        }
        Map<String, String> commits = commits(ts.briefIds());
        engine.store().update(feature, st -> {
            FeatureState.TaskKnowledge k = new FeatureState.TaskKnowledge();
            k.rules = new ArrayList<>(ts.rules());
            k.uses = new ArrayList<>(ts.uses());
            k.brief = new ArrayList<>(ts.brief());
            k.commits = new LinkedHashMap<>(commits);
            k.at = engine.clock().iso();
            st.knowledgeOrNew().tasks.put(ts.task(), k);
        });
    }

    /**
     * Once the plan passes its check (the plan PR's audit report lists what each brief will carry): every live task's
     * knowledge is stored.
     */
    public void recordPlan(String feature) {
        if (!any()) {
            return;
        }
        PlanDoc plan = plan(feature);
        if (plan == null) {
            return;
        }
        ClarificationsDoc clar = clarifications(feature);
        FeatureState s = engine.store().read(feature);
        for (PlanDoc.Task t : plan.tasks()) {
            if (t.isSuperseded() || t.ticked()) {
                continue;
            }
            recordTask(feature, task(t, clar, s));
        }
    }

    /** What {@code check plan} needs for its knowledge warnings (O-109); null without a catalogue. */
    public PlanKnowledge planKnowledge(String feature) {
        Catalogue c = catalogue();
        if (c.skills().isEmpty()) {
            return null;
        }
        Set<String> known = new LinkedHashSet<>();
        c.skills().forEach(e -> known.add(e.id()));
        known.addAll(c.replaced().keySet());
        FeatureState s = engine.store().exists(feature) ? engine.store().read(feature) : null;
        ClarificationsDoc clar = clarifications(feature);
        List<String> applied = new ArrayList<>();
        Set<String> chained = new LinkedHashSet<>();
        if (s != null) {
            for (FeatureState.Applied a : featureSkills(s)) {
                applied.add(a.id);
                if (BY_REQUIRES.equals(a.matchedBy)) {
                    chained.add(a.id);
                }
            }
        }
        return new PlanKnowledge(known, c::resolve, t -> rules(t, clar, s).stream().map(m -> m.id).toList(),
                (Collection<String> ids) -> c.requiresChain(ids), applied, chained,
                (id, task) -> s != null && (task == null ? featureWaived(s, id) : taskWaived(s, id, task)));
    }

    // ---- sources and their commits ----

    /** Each source of the given skills, in the catalogue's order, to its commit (null when it is not a git repo). */
    public Map<String, String> commits(Collection<String> skillIds) {
        Catalogue c = catalogue();
        Set<String> names = new LinkedHashSet<>();
        for (String id : skillIds) {
            c.get(id).ifPresent(e -> names.add(e.source()));
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Catalogue.Source src : c.sources()) {
            if (names.contains(src.name())) {
                out.put(src.name(), src.commit());
            }
        }
        for (String n : names) {
            out.putIfAbsent(n, null);
        }
        return out;
    }

    /**
     * The kit-commit lines a brief that carries knowledge ends with: one per source it drew from,
     * {@code <source> at <commit>} ({@code at no commit} when the source is not a git repo). Empty for no skill.
     */
    public String sourcesBlock(Collection<String> skillIds) {
        Map<String, String> commits = commits(skillIds);
        if (commits.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("\n\nThe knowledge in this brief comes from these sources:\n");
        for (Map.Entry<String, String> e : commits.entrySet()) {
            sb.append("\n- ").append(sourceLine(e.getKey(), e.getValue()));
        }
        return sb.toString();
    }

    /** {@code <source> at <commit>}, or {@code <source> at no commit}. */
    public static String sourceLine(String source, String commit) {
        return source + " at " + (commit == null || commit.isBlank() ? "no commit" : commit);
    }

    /** The skill read from its folder now; empty when the catalogue does not hold it or it cannot be read. */
    java.util.Optional<Microskill> skill(String id) {
        try {
            return catalogue().skill(id);
        } catch (RuntimeException e) {
            return java.util.Optional.empty();
        }
    }

    // ---- the service's POM and the dependency map ----

    /**
     * The coordinates in a POM, as {@code group:artifact:version} (or {@code group:artifact} when the version is not
     * written or not resolved): its parent and every {@code dependency} outside a plugin. A version {@code ${x}} is read
     * from {@code <properties>}. Empty when the file is missing or not XML. No DTD and no entity is read.
     */
    static List<String> pomCoordinates(Path pom) {
        List<String> out = new ArrayList<>();
        if (pom == null || !Files.isRegularFile(pom)) {
            return out;
        }
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            f.setFeature("http://xml.org/sax/features/external-general-entities", false);
            f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            f.setXIncludeAware(false);
            f.setExpandEntityReferences(false);
            DocumentBuilder b = f.newDocumentBuilder();
            b.setErrorHandler(null);
            Document doc = b.parse(pom.toFile());
            Element project = doc.getDocumentElement();
            Map<String, String> props = new LinkedHashMap<>();
            Element properties = child(project, "properties");
            if (properties != null) {
                NodeList pl = properties.getChildNodes();
                for (int i = 0; i < pl.getLength(); i++) {
                    if (pl.item(i) instanceof Element p) {
                        props.put(p.getTagName(), p.getTextContent().strip());
                    }
                }
            }
            props.put("project.version", text(project, "version"));
            Element parent = child(project, "parent");
            if (parent != null) {
                add(out, parent, props);
            }
            NodeList deps = doc.getElementsByTagName("dependency");
            for (int i = 0; i < deps.getLength(); i++) {
                Element d = (Element) deps.item(i);
                if (!insidePlugin(d)) {
                    add(out, d, props);
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return out;
    }

    private static void add(List<String> out, Element e, Map<String, String> props) {
        String g = text(e, "groupId");
        String a = text(e, "artifactId");
        if (g == null || a == null || g.isBlank() || a.isBlank()) {
            return;
        }
        String v = text(e, "version");
        if (v != null && v.startsWith("${") && v.endsWith("}")) {
            v = props.get(v.substring(2, v.length() - 1));
        }
        String c = g + ":" + a + (v == null || v.isBlank() || v.contains("${") ? "" : ":" + v);
        if (!out.contains(c)) {
            out.add(c);
        }
    }

    private static boolean insidePlugin(Node n) {
        for (Node p = n.getParentNode(); p != null; p = p.getParentNode()) {
            if (p instanceof Element e && ("plugin".equals(e.getTagName()) || "plugins".equals(e.getTagName()))) {
                return true;
            }
        }
        return false;
    }

    private static Element child(Element e, String name) {
        NodeList l = e.getChildNodes();
        for (int i = 0; i < l.getLength(); i++) {
            if (l.item(i) instanceof Element c && name.equals(c.getTagName())) {
                return c;
            }
        }
        return null;
    }

    private static String text(Element e, String name) {
        Element c = child(e, name);
        return c == null ? null : c.getTextContent().strip();
    }

    /**
     * The coordinates in the dependency map ({@code .aisdlc/local/deps.json}, step 4), read leniently: every object
     * with {@code groupId} (or {@code group}) and {@code artifactId} (or {@code artifact}), with its {@code version};
     * and every text that has the form {@code group:artifact[:...:version]}. Empty when the file is missing or not JSON.
     */
    static List<String> depsCoordinates(Path depsJson) {
        List<String> out = new ArrayList<>();
        if (depsJson == null || !Files.isRegularFile(depsJson)) {
            return out;
        }
        try {
            walk(Json.readTree(depsJson), out);
        } catch (RuntimeException e) {
            return List.of();
        }
        return out;
    }

    private static void walk(JsonNode n, List<String> out) {
        if (n == null) {
            return;
        }
        if (n.isObject()) {
            String g = n.hasNonNull("groupId") ? n.get("groupId").asText() : n.hasNonNull("group") ? n.get("group").asText() : null;
            String a = n.hasNonNull("artifactId") ? n.get("artifactId").asText()
                    : n.hasNonNull("artifact") ? n.get("artifact").asText() : null;
            if (g != null && a != null && !g.isBlank() && !a.isBlank() && !a.contains(":")) {
                String v = n.hasNonNull("version") ? n.get("version").asText() : null;
                String c = g + ":" + a + (v == null || v.isBlank() ? "" : ":" + v);
                if (!out.contains(c)) {
                    out.add(c);
                }
            }
            n.fields().forEachRemaining(e -> walk(e.getValue(), out));
        } else if (n.isArray()) {
            n.forEach(x -> walk(x, out));
        } else if (n.isTextual()) {
            String t = n.asText().strip();
            if (COORDINATE.matcher(t).matches()) {
                String[] p = t.split(":");
                String c = p.length >= 3 ? p[0] + ":" + p[1] + ":" + p[p.length - 1] : t;
                if (!out.contains(c)) {
                    out.add(c);
                }
            }
        }
    }

    // ---- files ----

    ClarificationsDoc clarifications(String feature) {
        Path f = engine.paths().clarificationsMd(feature);
        return Files.isRegularFile(f) ? ClarificationsDoc.parse(TextFiles.read(f)) : null;
    }

    PlanDoc plan(String feature) {
        Path f = engine.paths().planMd(feature);
        return Files.isRegularFile(f) ? PlanDoc.read(f) : null;
    }
}
