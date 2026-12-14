package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.Microskill;
import aisdlc.knowledge.SectionCutter;
import aisdlc.knowledge.SkillIds;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The retro (slice 2, DD-32; spec 10): "no evidence, no run", the agent run, and its suggestions. The only writer of
 * {@code .aisdlc/local/retro/<f>.md} and {@code <f>.json}, and of the state's {@code retro}.
 *
 * <ul>
 *   <li><b>Decide</b> (stage 12, and {@code aisdlc retro} at any time after it): the jar gathers the evidence
 *       ({@link RetroEvidence}). With no signal: {@code done}, "nothing to review", and no model is called. With no signal
 *       that a reported run has not seen: {@code done}, "nothing new to review". Otherwise an {@code agent} answer,
 *       {@code aisdlc:retro} on brief {@code retro}, which carries every signal (each marked new or seen), the context,
 *       and the card, {@code Must} and {@code How} of each skill they concern.</li>
 *   <li><b>The agent</b> writes {@code retro-suggestions.json} in the feature folder and runs
 *       {@code aisdlc retro suggest --from <file>} ({@link #suggest}): the jar validates it, adds each skill's source and
 *       owner, writes the report (suggestions that rest only on the model's memory last), and deletes the file.</li>
 *   <li><b>After the agent</b> ({@link #afterAgent}): a file left behind is recorded now; a run that recorded nothing is
 *       an invalid result. Once reported, the run's signal keys go into {@code retro.seen}.</li>
 *   <li><b>A complete feature</b> (a retro run again): the repo's guards are installed for the run, as for a fix on a
 *       complete feature (O-20), and removed again once it ends when no feature is open.</li>
 * </ul>
 * The retro works on the branch the developer is on: it changes no tracked file, and its suggestions file is deleted
 * once read.
 */
public final class RetroService {

    /** The brief template (spec 10.3). */
    public static final String BRIEF = "retro";
    /** The open step's data key: the signal keys the run is given. */
    static final String D_SIGNALS = "signals";

    public static final List<String> KINDS = List.of("out-of-date", "better-option", "rule-unclear", "rule-wrong",
            "skill-missing");
    public static final List<String> CONFIDENCE = List.of("high", "medium", "low");
    /** The fields a suggestion may have. */
    static final Set<String> FIELDS = Set.of("skill", "kind", "evidence", "proposed", "confidence", "fromMemory");
    /** The prefix of a missing skill's ID. */
    public static final String NEW = "new:";
    /** The longest proposed text. */
    static final int MAX_PROPOSED = 4000;
    /** The mark of a suggestion that rests only on the model's memory (design 14.8). */
    public static final String MEMORY_MARK = "from model memory, check it";

    private final Engine engine;
    private final KnowledgeLayers layers;
    private final RetroEvidence evidence;

    public RetroService(Engine engine) {
        this(engine, new KnowledgeLayers(engine));
    }

    RetroService(Engine engine, KnowledgeLayers layers) {
        this.engine = engine;
        this.layers = layers;
        this.evidence = new RetroEvidence(engine, layers);
    }

    public RetroEvidence evidence() {
        return evidence;
    }

    /**
     * True when the retro may run for the feature: modes full and quick from stage 12 on; mode understand once complete
     * (after stage 5, on request only: O-115).
     */
    public static boolean reachable(FeatureState s) {
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            return Engine.isComplete(s);
        }
        return s.stage >= Stages.RETRO;
    }

    /** Why the retro cannot run yet; null when it can. */
    static String notYet(String feature, FeatureState s) {
        if (reachable(s)) {
            return null;
        }
        if (FeatureState.MODE_UNDERSTAND.equals(s.mode)) {
            return "feature " + feature + " is in mode understand at stage " + s.stage + "; its retro runs on request once "
                    + "stage 5 is done";
        }
        return "the retro comes at stage 12, after finish; feature " + feature + " is at stage " + s.stage;
    }

    // ---- deciding ----

    /**
     * The retro's answer. {@code again} is false at stage 12 (through {@code step}) and true for {@code aisdlc retro} on
     * a complete feature.
     */
    Answer decide(StepContext ctx, boolean again) {
        String feature = ctx.feature();
        FeatureState s = ctx.state();
        RetroEvidence.Gathered g = evidence.gather(feature);
        List<String> seen = s.retro == null ? List.of() : s.retro.seen;
        List<RetroEvidence.Item> fresh = g.newSignals(seen);
        String head = again ? "" : "Stage 12 (retro): ";
        String tail = again ? "" : " " + StepContext.nextHint(s);
        if (g.signals().isEmpty()) {
            return ctx.done(head + (again ? "Nothing new to review" : "nothing to review") + ": the evidence holds no "
                    + "signal (no knowledge gap, waiver, skill looked up outside its brief, empty find, finding on a Must "
                    + "rule, fix after PR comments, version drift or knowledge flag). No model was called."
                    + contextLine(g) + tail);
        }
        if (fresh.isEmpty()) {
            return ctx.done((again ? "Nothing new to review: the retro runs so far saw each signal. No model was called."
                    : head + "the retro has reviewed each signal.") + runLine(s) + "\n" + summary(g, seen) + reportLine(s)
                    + tail);
        }
        String branch = engine.git().currentBranch();
        Optional<Answer> pre = ctx.checkBeforeAgent(branch);
        if (pre.isPresent()) {
            return pre.get();
        }
        try {
            Files.createDirectories(engine.paths().featureDir(feature)); // the agent's file tools do not make folders
        } catch (IOException e) {
            throw AisdlcException.internal("cannot create " + engine.featureRel(feature) + ": " + e.getMessage(), e);
        }
        String brief = ctx.briefs().write(BRIEF, feature, values(feature, s, g, seen));
        if (Engine.isComplete(s)) {
            new Guards(engine).install(); // a complete feature's guards may be gone (O-20); removed again after the run
        }
        String agent = engine.config().getString("agents.retro", "aisdlc:retro");
        List<String> keys = g.signalKeys();
        int total = g.signals().size();
        int fresh0 = fresh.size();
        StepContext.AgentCall call = new StepContext.AgentCall(agent, "retro", brief, "Run the " + agent + " agent on the "
                + "brief: the retro of " + feature + ", " + fresh0 + " new signal" + (fresh0 == 1 ? "" : "s") + " of "
                + total + ".")
                .branch(branch)
                .data(D_SIGNALS, new ArrayList<>(keys))
                .onIssue((st, a) -> {
                    FeatureState.RetroRun run = new FeatureState.RetroRun();
                    run.step = a.id;
                    run.issuedAt = engine.clock().iso();
                    run.signals = total;
                    run.newSignals = fresh0;
                    run.keys = new ArrayList<>(keys);
                    st.retroOrNew().runs.add(run);
                });
        return ctx.agent(call);
    }

    private static String contextLine(RetroEvidence.Gathered g) {
        return g.context().isEmpty() ? "" : " The context holds " + g.context().size() + " item"
                + (g.context().size() == 1 ? "" : "s") + ", which never start a run.";
    }

    /** The last reported run: when, and how many suggestions it recorded. */
    private static String runLine(FeatureState s) {
        FeatureState.RetroRun last = null;
        for (FeatureState.RetroRun r : s.retro == null ? List.<FeatureState.RetroRun>of() : s.retro.runs) {
            if (r.reportedAt != null) {
                last = r;
            }
        }
        if (last == null) {
            return "";
        }
        int n = last.suggestions == null ? 0 : last.suggestions;
        return " The last run (reported " + last.reportedAt + ") recorded " + n + " suggestion" + (n == 1 ? "" : "s") + ".";
    }

    private String reportLine(FeatureState s) {
        return s.retro != null && s.retro.report != null ? "\nThe suggestions are in " + s.retro.report + "." : "";
    }

    /** The evidence in a few lines: the counts, then each signal's key. */
    static String summary(RetroEvidence.Gathered g, List<String> seen) {
        StringBuilder sb = new StringBuilder("Evidence: ").append(g.summary(seen)).append('.');
        if (!g.signals().isEmpty()) {
            sb.append("\nSignals: ").append(String.join(", ", g.signalKeys())).append('.');
        }
        return sb.toString();
    }

    // ---- the brief ----

    private Map<String, String> values(String feature, FeatureState s, RetroEvidence.Gathered g, List<String> seen) {
        Set<String> was = new LinkedHashSet<>(seen);
        List<String> signals = new ArrayList<>();
        for (RetroEvidence.Item i : g.signals()) {
            signals.add("`" + i.key() + "` (" + (was.contains(i.key()) ? "seen by an earlier run" : "new") + "): " + i.text());
        }
        List<String> context = new ArrayList<>();
        for (RetroEvidence.Item i : g.context()) {
            context.add("`" + i.key() + "`: " + i.text());
        }
        Map<String, String> v = new LinkedHashMap<>();
        v.put("signals", Briefs.bullets(signals));
        v.put("context", Briefs.bullets(context));
        v.put("skills", skills(g.skills()));
        v.put("earlierSuggestions", earlier(feature));
        v.put("suggestionsFile", engine.paths().rel(engine.paths().retroSuggestions(feature)));
        v.put("knowledgeSources", layers.sourcesBlock(g.skills()));
        return v;
    }

    /** The card, {@code Must} and {@code How} of each skill the evidence concerns. */
    private String skills(List<String> ids) {
        if (ids.isEmpty()) {
            return "(none)";
        }
        Catalogue c = layers.catalogue();
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            Optional<Catalogue.Entry> e = c.get(c.resolve(id));
            if (e.isEmpty()) {
                sb.append("### ").append(id).append("\n\n(This skill is not in the knowledge catalogue now.)");
                continue;
            }
            Catalogue.Entry entry = e.get();
            sb.append("### ").append(entry.id()).append(" (source ").append(entry.source()).append(", owner ")
                    .append(entry.owner() == null ? "not named" : entry.owner()).append(")\n\n");
            try {
                sb.append("```text\n").append(SectionCutter.card(entry).text()).append("```");
            } catch (RuntimeException x) {
                sb.append("(The card cannot be read now.)");
            }
            Optional<Microskill> skill = layers.skill(entry.id());
            skill.ifPresent(m -> sb.append(KnowledgeBriefs.sections(m, List.of("must", "how"))));
        }
        return sb.toString();
    }

    /** The suggestions recorded so far, one line each; {@code (none)} before the first. */
    private String earlier(String feature) {
        ReportFile r = readReport(feature);
        List<String> lines = new ArrayList<>();
        for (Suggestion x : r.suggestions) {
            lines.add(x.id + ": " + x.skill + " (" + x.kind + ", confidence " + x.confidence + (x.fromMemory ? ", " + MEMORY_MARK
                    : "") + "): " + cut(Briefs.oneLine(x.proposed), 160));
        }
        return Briefs.bullets(lines);
    }

    // ---- after the agent ----

    /** The run's report: a suggestions file left behind is recorded now; then the run's signals are seen. */
    String afterAgent(StepContext ctx, OpenStepView step) {
        String feature = ctx.feature();
        Path file = engine.paths().retroSuggestions(feature);
        String rel = engine.paths().rel(file);
        if (Files.isRegularFile(file)) {
            try {
                suggest(feature, file);
            } catch (AisdlcException e) {
                return rel + " is not valid: " + e.getMessage();
            }
        }
        FeatureState s = ctx.state();
        FeatureState.RetroRun run = s.retro == null ? null : s.retro.run(step.id());
        if (run == null || run.suggestions == null) {
            return "the retro agent recorded no suggestions. It writes " + rel + " and runs `aisdlc retro suggest --from "
                    + rel + "`, with an empty array [] when it has none";
        }
        String now = engine.clock().iso();
        ctx.update(st -> {
            FeatureState.Retro r = st.retroOrNew();
            FeatureState.RetroRun x = r.run(step.id());
            if (x == null) {
                return;
            }
            x.reportedAt = now;
            for (String key : x.keys) {
                if (!r.seen.contains(key)) {
                    r.seen.add(key);
                }
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("step", step.id());
            d.put("signals", x.signals);
            d.put("newSignals", x.newSignals);
            d.put("suggestions", x.suggestions);
            st.record(engine.clock(), "retro.reported", d);
        });
        return null;
    }

    /** An abandoned or expired run is forgotten: its signals stay new. With {@code adopt}, {@link #afterAgent} ran. */
    void onAbandon(StepContext ctx, OpenStepView step, boolean adopt) {
        if (adopt || !step.isAgent()) {
            return;
        }
        ctx.update(st -> {
            if (st.retro != null) {
                st.retro.runs.removeIf(r -> step.id().equals(r.step) && r.reportedAt == null);
            }
        });
    }

    // ---- retro suggest --from <file> ----

    /** What {@link #suggest} recorded. */
    public record Suggested(String feature, int added, int fromMemory, int total, String report, String json, String step) {
    }

    /**
     * {@code aisdlc retro suggest --from <file>} (spec 10.3): reads the agent's suggestions (a JSON array; an empty one
     * means "no suggestion"), refuses the whole file with every reason when one item is wrong (exit 2, the file stays),
     * adds each skill's source and owner, appends the suggestions to the report files, and deletes the file. During a
     * retro step the count is kept with its run.
     */
    public Suggested suggest(String feature, Path from) {
        Feature.require(feature);
        FeatureState s = engine.store().read(feature);
        String why = notYet(feature, s);
        if (why != null) {
            throw AisdlcException.refused(why);
        }
        Path file = inFeatureFolder(feature, from);
        JsonNode root;
        try {
            root = Json.parse(TextFiles.read(file));
        } catch (RuntimeException e) {
            throw AisdlcException.usage(engine.paths().rel(file) + " is not valid JSON: " + e.getMessage());
        }
        JsonNode array = root != null && root.isObject() ? Json.mapper().createArrayNode().add(root) : root;
        if (array == null || !array.isArray()) {
            throw AisdlcException.usage(engine.paths().rel(file) + " must hold a JSON array of suggestions ([] for none)");
        }
        RetroEvidence.Gathered g = evidence.gather(feature);
        Set<String> signalKeys = new LinkedHashSet<>(g.signalKeys());
        Set<String> allKeys = new LinkedHashSet<>(g.keys());
        Catalogue c = layers.catalogue();
        List<String> problems = new ArrayList<>();
        List<Suggestion> items = new ArrayList<>();
        int n = 0;
        for (JsonNode node : array) {
            n++;
            Suggestion x = validate(node, "item " + n, c, signalKeys, allKeys, problems);
            if (x != null) {
                items.add(x);
            }
        }
        if (!problems.isEmpty()) {
            throw AisdlcException.usage("the suggestions are refused, and nothing was recorded: " + String.join("; ", problems)
                    + ". Fix " + engine.paths().rel(file) + " and run the command again");
        }
        String step = s.openStep != null && RetroStage.KEY.equals(OpenStepView.of(s.openStep).owner())
                && !engine.clock().isExpired(s.openStep.leaseUntil) ? s.openStep.id : null;
        String now = engine.clock().iso();
        ReportFile r = readReport(feature);
        int next = r.suggestions.size();
        for (Suggestion x : items) {
            next++;
            x.id = "RS-" + next;
            x.step = step;
            x.at = now;
        }
        r.feature = feature;
        r.updatedAt = now;
        r.suggestions.addAll(items);
        r.evidence = g.toMap(seenAfter(s, step));
        writeReport(feature, r);
        String md = engine.paths().rel(engine.paths().retroReport(feature));
        String json = engine.paths().rel(engine.paths().retroJson(feature));
        int memory = (int) items.stream().filter(x -> x.fromMemory).count();
        engine.store().update(feature, st -> {
            FeatureState.Retro rr = st.retroOrNew();
            rr.report = md;
            rr.json = json;
            if (step != null) {
                FeatureState.RetroRun run = rr.run(step);
                if (run != null) {
                    run.suggestions = (run.suggestions == null ? 0 : run.suggestions) + items.size();
                }
            }
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("added", items.size());
            d.put("fromMemory", memory);
            if (step != null) {
                d.put("step", step);
            }
            st.record(engine.clock(), "retro.suggested", d);
        });
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            // recorded; a file left behind is read again by the next retro report, which refuses nothing twice
        }
        return new Suggested(feature, items.size(), memory, r.suggestions.size(), md, json, step);
    }

    /** The keys seen once the open run reports: those seen so far and the open run's own. */
    private static List<String> seenAfter(FeatureState s, String step) {
        List<String> out = new ArrayList<>(s.retro == null ? List.of() : s.retro.seen);
        FeatureState.RetroRun run = s.retro == null || step == null ? null : s.retro.run(step);
        if (run != null) {
            run.keys.stream().filter(k -> !out.contains(k)).forEach(out::add);
        }
        return out;
    }

    private static Suggestion validate(JsonNode node, String label, Catalogue c, Set<String> signalKeys, Set<String> allKeys,
                                       List<String> problems) {
        if (node == null || !node.isObject()) {
            problems.add(label + " is not an object");
            return null;
        }
        int before = problems.size();
        node.fieldNames().forEachRemaining(f -> {
            if (!FIELDS.contains(f)) {
                problems.add(label + ": the field '" + f + "' is not allowed (allowed: " + String.join(", ",
                        new java.util.TreeSet<>(FIELDS)) + ")");
            }
        });
        String skill = text(node, "skill");
        String kind = text(node, "kind");
        String confidence = text(node, "confidence");
        String proposed = node.hasNonNull("proposed") && node.get("proposed").isTextual() ? node.get("proposed").asText().strip()
                : "";
        Suggestion x = new Suggestion();
        if (!KINDS.contains(kind)) {
            problems.add(label + ": kind '" + kind + "' is not one of " + String.join(", ", KINDS));
        }
        if (skill.isEmpty()) {
            problems.add(label + ": skill is missing (a skill ID, or new:<id> for a missing skill)");
        } else if (skill.startsWith(NEW)) {
            String id = skill.substring(NEW.length()).strip();
            if (!SkillIds.isValid(id)) {
                problems.add(label + ": '" + skill + "' does not name a skill ID (" + SkillIds.rule() + ")");
            } else if (c.contains(c.resolve(id))) {
                problems.add(label + ": skill " + id + " is in the catalogue already; name it without " + NEW);
            } else if (!"skill-missing".equals(kind)) {
                problems.add(label + ": a new skill (" + skill + ") goes with kind skill-missing");
            }
            x.skill = NEW + id;
        } else {
            String id = c.resolve(skill);
            Optional<Catalogue.Entry> e = c.get(id);
            if (e.isEmpty()) {
                problems.add(label + ": unknown skill " + skill + " (name a skill of the catalogue, or new:<id> for a skill "
                        + "that is missing)");
            } else {
                x.skill = id;
                x.source = e.get().source();
                x.owner = e.get().owner();
                if ("skill-missing".equals(kind)) {
                    problems.add(label + ": kind skill-missing goes with a new skill (new:<id>), not with " + id);
                }
            }
        }
        JsonNode ev = node.get("evidence");
        List<String> keys = new ArrayList<>();
        if (ev == null || !ev.isArray() || ev.isEmpty()) {
            problems.add(label + ": evidence must be a list of one or more signal keys (no evidence, no suggestion)");
        } else {
            boolean signal = false;
            for (JsonNode k : ev) {
                String key = k.asText().strip();
                if (!allKeys.contains(key)) {
                    problems.add(label + ": unknown signal key '" + key + "'");
                } else {
                    keys.add(key);
                    signal |= signalKeys.contains(key);
                }
            }
            if (!keys.isEmpty() && !signal) {
                problems.add(label + ": evidence names only context; name at least one signal key");
            }
        }
        if (proposed.isEmpty()) {
            problems.add(label + ": proposed is missing (the text you propose)");
        } else if (proposed.length() > MAX_PROPOSED) {
            problems.add(label + ": proposed is " + proposed.length() + " characters, over " + MAX_PROPOSED);
        }
        if (!CONFIDENCE.contains(confidence)) {
            problems.add(label + ": confidence '" + confidence + "' is not one of " + String.join(", ", CONFIDENCE));
        }
        JsonNode mem = node.get("fromMemory");
        if (mem != null && !mem.isNull() && !mem.isBoolean()) {
            problems.add(label + ": fromMemory must be true or false");
        }
        if (problems.size() > before) {
            return null;
        }
        x.kind = kind;
        x.evidence = keys;
        x.proposed = proposed;
        x.confidence = confidence;
        x.fromMemory = mem != null && mem.isBoolean() && mem.asBoolean();
        return x;
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n.get(field);
        return v == null || v.isNull() ? "" : v.asText().strip();
    }

    /** The {@code --from} file: inside the feature folder, as other {@code --from} files. */
    private Path inFeatureFolder(String feature, Path given) {
        Path file = given.isAbsolute() ? given : (Files.exists(given.toAbsolutePath()) ? given.toAbsolutePath()
                : engine.root().resolve(given));
        Path real;
        Path dir;
        try {
            if (!Files.isRegularFile(file)) {
                throw AisdlcException.usage("no such file: " + given);
            }
            real = file.toRealPath();
            Path featureDir = engine.paths().featureDir(feature);
            dir = Files.isDirectory(featureDir) ? featureDir.toRealPath() : featureDir.toAbsolutePath().normalize();
        } catch (IOException e) {
            throw AisdlcException.usage("cannot read " + given + ": " + e.getMessage());
        }
        if (!real.startsWith(dir)) {
            throw AisdlcException.usage("--from file must be inside the feature folder (" + engine.featureRel(feature) + ")");
        }
        return real;
    }

    // ---- the report files ----

    /** {@code .aisdlc/local/retro/<f>.json}. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"schema", "feature", "updatedAt", "suggestions", "evidence"})
    public static class ReportFile {
        public static final int SCHEMA = 1;
        public int schema = SCHEMA;
        public String feature;
        public String updatedAt;
        public List<Suggestion> suggestions = new ArrayList<>();
        /** The evidence when the report was last written: {@code signals} (each with {@code new}) and {@code context}. */
        public Map<String, Object> evidence = new LinkedHashMap<>();
    }

    /** One suggestion as the report keeps it: the agent's fields, with the skill's source and owner the jar adds. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonPropertyOrder({"id", "step", "at", "skill", "source", "owner", "kind", "evidence", "proposed", "confidence",
        "fromMemory"})
    public static class Suggestion {
        public String id;
        public String step;
        public String at;
        public String skill;
        public String source;
        public String owner;
        public String kind;
        public List<String> evidence = new ArrayList<>();
        public String proposed;
        public String confidence;
        public boolean fromMemory;
    }

    /** The report of a feature; empty when there is none yet or it cannot be read. */
    public ReportFile readReport(String feature) {
        Path f = engine.paths().retroJson(feature);
        if (Files.isRegularFile(f)) {
            try {
                ReportFile r = Json.read(f, ReportFile.class);
                if (r.suggestions == null) {
                    r.suggestions = new ArrayList<>();
                }
                if (r.evidence == null) {
                    r.evidence = new LinkedHashMap<>();
                }
                return r;
            } catch (RuntimeException e) {
                // a damaged report starts again; the state keeps the runs
            }
        }
        ReportFile r = new ReportFile();
        r.feature = feature;
        return r;
    }

    private void writeReport(String feature, ReportFile r) {
        TextFiles.writeAtomic(engine.paths().retroJson(feature), Json.pretty(r) + "\n");
        TextFiles.writeAtomic(engine.paths().retroReport(feature), markdown(r));
    }

    /** The report for people: the suggestions (those from model memory last, marked), then the evidence. */
    @SuppressWarnings("unchecked")
    static String markdown(ReportFile r) {
        StringBuilder sb = new StringBuilder();
        long memory = r.suggestions.stream().filter(x -> x.fromMemory).count();
        sb.append("# Retro: ").append(r.feature).append("\n\n");
        sb.append("Suggestions for the microskills, from the evidence of this feature. The retro changes nothing itself. ")
                .append("The owner of each skill's source decides. Take an accepted suggestion to the repo of its source as ")
                .append("a PR, by hand. A suggestion marked \"").append(MEMORY_MARK).append("\" rests only on the model's ")
                .append("memory, which can be old or wrong.\n\n");
        sb.append("Updated ").append(r.updatedAt).append(". Suggestions: ").append(r.suggestions.size()).append(" (")
                .append(memory).append(" from model memory).\n\n## Suggestions\n");
        List<Suggestion> ordered = new ArrayList<>();
        r.suggestions.stream().filter(x -> !x.fromMemory).forEach(ordered::add);
        r.suggestions.stream().filter(x -> x.fromMemory).forEach(ordered::add);
        if (ordered.isEmpty()) {
            sb.append("\nNone. The retro found nothing to change in the skills.\n");
        }
        for (Suggestion x : ordered) {
            sb.append("\n### ").append(x.id).append(": ").append(x.skill).append(" (").append(x.kind).append(")");
            if (x.fromMemory) {
                sb.append(", ").append(MEMORY_MARK);
            }
            sb.append("\n\n");
            if (x.skill != null && x.skill.startsWith(NEW)) {
                sb.append("- Source: a new skill; the team kit's owner decides where it goes\n");
            } else {
                sb.append("- Source: ").append(x.source).append(" (owner: ").append(x.owner == null ? "not named" : x.owner)
                        .append(")\n");
            }
            sb.append("- Confidence: ").append(x.confidence).append('\n');
            sb.append("- Evidence: ").append(String.join(", ", x.evidence.stream().map(k -> "`" + k + "`").toList()))
                    .append('\n');
            sb.append("- Recorded: ").append(x.at).append(x.step == null ? "" : " (step " + x.step + ")").append('\n');
            String fence = fence(x.proposed);
            sb.append("\nProposed:\n\n").append(fence).append("text\n").append(x.proposed).append('\n').append(fence)
                    .append('\n');
        }
        sb.append("\n## Evidence\n\n### Signals\n\n");
        Object sig = r.evidence.get("signals");
        List<Map<String, Object>> signals = sig instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
        if (signals.isEmpty()) {
            sb.append("None.\n");
        }
        for (Map<String, Object> m : signals) {
            sb.append("- `").append(m.get("key")).append("`: ").append(m.get("text")).append('\n');
        }
        sb.append("\n### Context\n\n");
        Object ctx = r.evidence.get("context");
        List<Map<String, Object>> context = ctx instanceof List<?> l ? (List<Map<String, Object>>) l : List.of();
        if (context.isEmpty()) {
            sb.append("None.\n");
        }
        for (Map<String, Object> m : context) {
            sb.append("- `").append(m.get("key")).append("`: ").append(m.get("text")).append('\n');
        }
        return sb.toString();
    }

    /** A code fence longer than any run of backticks in the text. */
    private static String fence(String text) {
        int longest = 0;
        int run = 0;
        for (char ch : (text == null ? "" : text).toCharArray()) {
            run = ch == '`' ? run + 1 : 0;
            longest = Math.max(longest, run);
        }
        return "`".repeat(Math.max(3, longest + 1));
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 3) + "...";
    }
}
