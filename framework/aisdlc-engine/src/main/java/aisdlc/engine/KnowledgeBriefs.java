package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.Microskill;
import aisdlc.knowledge.SectionCutter;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What the briefs carry of the knowledge base (DD-28; design 14.4.3 and 14.4.9): each brief gets only the sections its
 * agent's job needs. Every value is empty for a feature with no knowledge, so its briefs render as before; a brief that
 * carries knowledge ends with one line per source it drew from ({@code knowledgeSources}).
 *
 * <ul>
 *   <li>the technical run and quick mode's technical run: the {@code Questions} of the feature's matches;</li>
 *   <li>the clarifications record: the list for {@code ## Knowledge applied};</li>
 *   <li>the planner: {@code ## Knowledge applied} and the cards (level 1) of the feature's matches;</li>
 *   <li>the builder: {@code Must} and {@code How} of its task's skills, the reference files by name;</li>
 *   <li>the reviewer: {@code Must} and {@code Check} of the phase's skills and of its gap skills;</li>
 *   <li>a review fix: {@code Must} and {@code How} of each skill a finding cites.</li>
 * </ul>
 */
final class KnowledgeBriefs {

    static final String QUESTIONS = "knowledgeQuestions";
    static final String RECORD = "knowledgeRecord";
    static final String INPUTS = "knowledgeInputs";
    static final String KNOWLEDGE = "knowledge";
    static final String SOURCES = "knowledgeSources";

    private final Engine engine;
    private final KnowledgeLayers layers;

    KnowledgeBriefs(Engine engine) {
        this(engine, new KnowledgeLayers(engine));
    }

    KnowledgeBriefs(Engine engine, KnowledgeLayers layers) {
        this.engine = engine;
        this.layers = layers;
    }

    KnowledgeLayers layers() {
        return layers;
    }

    private FeatureState state(String feature) {
        return engine.store().read(feature);
    }

    // ---- the technical runs ----

    /** {@code knowledgeQuestions} ({@code (none)} without a match, as before) and {@code knowledgeSources}. */
    Map<String, String> technical(String feature) {
        Map<String, String> v = new LinkedHashMap<>();
        List<String> blocks = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (FeatureState.Applied a : layers.featureSkills(state(feature))) {
            Optional<Microskill> skill = layers.skill(a.id);
            String q = skill.map(x -> x.section("questions")).orElse("").strip();
            if (q.isEmpty()) {
                continue;
            }
            ids.add(a.id);
            blocks.add("### " + a.id + " (" + a.source + ")\n\nMatched: " + a.where + ".\n\n" + q);
        }
        v.put(QUESTIONS, blocks.isEmpty() ? "(none)" : String.join("\n\n", blocks));
        v.put(SOURCES, layers.sourcesBlock(ids));
        return v;
    }

    // ---- the clarifications record ----

    /** {@code knowledgeRecord}, {@code knowledgeInputs} and {@code knowledgeSources}: empty without a match. */
    Map<String, String> clarify(String feature) {
        Map<String, String> v = new LinkedHashMap<>();
        List<FeatureState.Applied> skills = layers.recordSkills(state(feature));
        if (skills.isEmpty()) {
            v.put(RECORD, "");
            v.put(INPUTS, "");
            v.put(SOURCES, "");
            return v;
        }
        v.put(RECORD, "\n- `## " + ClarificationsDoc.KNOWLEDGE + "`: one line for each skill the jar matched, as `- <id> "
                + "(<source>): <where it matched>`. Copy the lines given below. Do not add a skill, and do not leave one out.");
        List<String> lines = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        for (FeatureState.Applied a : skills) {
            lines.add(KnowledgeLayers.appliedLine(a));
            ids.add(a.id);
        }
        v.put(INPUTS, "\n\nThe skills the jar matched for the feature. Copy each line to `## " + ClarificationsDoc.KNOWLEDGE
                + "`:\n\n" + Briefs.bullets(lines));
        v.put(SOURCES, layers.sourcesBlock(ids));
        return v;
    }

    // ---- the planner ----

    /** {@code knowledge} and {@code knowledgeSources} of the planner's brief: empty without a match. */
    Map<String, String> planner(String feature) {
        Map<String, String> v = new LinkedHashMap<>();
        FeatureState s = state(feature);
        List<FeatureState.Applied> skills = layers.featureSkills(s);
        if (skills.isEmpty()) {
            v.put(KNOWLEDGE, "");
            v.put(SOURCES, "");
            return v;
        }
        List<String> applied = new ArrayList<>();
        List<String> cards = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        Catalogue c = layers.catalogue();
        for (FeatureState.Applied a : skills) {
            applied.add(KnowledgeLayers.appliedLine(a));
            Optional<Catalogue.Entry> e = c.get(a.id);
            if (e.isPresent()) {
                cards.add(SectionCutter.card(e.get()).text().stripTrailing());
                ids.add(a.id);
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("\n\nThe knowledge applied to the feature (`## ").append(ClarificationsDoc.KNOWLEDGE)
                .append("`). The jar matched these skills by its rules:\n\n").append(Briefs.bullets(applied));
        sb.append("\n\nThe card of each skill. Give a task the key `Uses: <id> (<reason>)` for each skill it uses, with a "
                + "reason for each. The jar adds a rule match to the task's brief even when `Uses` leaves it out. Only the "
                + "developer can remove one. Run `aisdlc knowledge find <words>` for a skill that no rule can see:\n\n");
        sb.append("```text\n").append(String.join("\n", cards)).append("\n```");
        List<String> waived = waiverLines(s, null);
        if (!waived.isEmpty()) {
            sb.append("\n\nWaived by the developer:\n\n").append(Briefs.bullets(waived));
        }
        v.put(KNOWLEDGE, sb.toString());
        v.put(SOURCES, layers.sourcesBlock(ids));
        return v;
    }

    // ---- the builder ----

    /**
     * {@code knowledge} and {@code knowledgeSources} of a task's build brief, from the jar's own result (rule matches,
     * {@code Uses}, their chain, less the waivers); the task's knowledge is stored with them. Empty without a skill.
     */
    Map<String, String> build(String feature, PlanDoc.Task task) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put(KNOWLEDGE, "");
        v.put(SOURCES, "");
        if (!layers.any()) {
            return v;
        }
        layers.refresh(feature, false, true); // new knowledge since the clarifications reaches the brief at once (T-22)
        FeatureState s = state(feature);
        KnowledgeLayers.TaskSkills ts = layers.task(task, layers.clarifications(feature), s);
        layers.recordTask(feature, ts);
        if (ts.brief().isEmpty()) {
            return v;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("\n\nThe microskills of this task. The jar chose them: its rule matches, the plan's `Uses` and what "
                + "they require, less the developer's waivers. Follow every `Must` rule of each skill. The `How` says how. "
                + "Read a reference file with `aisdlc knowledge show <id> --ref <file>`. For more, run "
                + "`aisdlc knowledge find <words>` or `aisdlc knowledge show <id>`.");
        for (FeatureState.BriefSkill b : ts.brief()) {
            Optional<Microskill> skill = layers.skill(b.id);
            sb.append("\n\n### ").append(b.id).append(" (").append(b.source).append("; ").append(origin(b, ts)).append(")");
            if (skill.isEmpty()) {
                sb.append("\n\n(The skill cannot be read now. Run `aisdlc knowledge show ").append(b.id).append("`.)");
                continue;
            }
            sb.append(sections(skill.get(), List.of("must", "how")));
            references(sb, b.id, skill.get());
            List<String> rules = ruleWaivers(s, b.id, task.id());
            if (!rules.isEmpty()) {
                sb.append("\n\nWaived for this task by the developer, so you need not follow them: ")
                        .append(String.join("; ", rules)).append(".");
            }
        }
        v.put(KNOWLEDGE, sb.toString());
        v.put(SOURCES, layers.sourcesBlock(ts.briefIds()));
        return v;
    }

    private static String origin(FeatureState.BriefSkill b, KnowledgeLayers.TaskSkills ts) {
        if (KnowledgeLayers.ORIGIN_RULE.equals(b.origin)) {
            for (FeatureState.Match m : ts.rules()) {
                if (m.id.equals(b.id)) {
                    return "rule: " + m.where;
                }
            }
            return "rule";
        }
        if (KnowledgeLayers.ORIGIN_PLANNER.equals(b.origin)) {
            return "the plan's Uses";
        }
        return "required by another skill of this task";
    }

    // ---- the reviewer ----

    /**
     * {@code knowledge} and {@code knowledgeSources} of a review brief: the {@code Must} and {@code Check} of each skill
     * the phase's task briefs carried and of each gap skill, a rule whose skill changed since the build marked so
     * (T-12), the rule waivers, and the builders' knowledge reads. The review's knowledge is stored. Empty without one.
     */
    Map<String, String> review(String feature, String pid, int round, PlanDoc plan) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put(KNOWLEDGE, "");
        v.put(SOURCES, "");
        FeatureState s = state(feature);
        if (s.knowledge == null || plan == null) {
            return v;
        }
        Set<String> phaseTasks = new LinkedHashSet<>();
        plan.phase(ReviewFindings.phaseNumber(pid)).ifPresent(p -> p.tasks().forEach(t -> phaseTasks.add(t.id())));
        Map<String, Used> used = new LinkedHashMap<>();
        for (String t : phaseTasks) {
            FeatureState.TaskKnowledge tk = s.knowledge.tasks.get(t);
            if (tk == null) {
                continue;
            }
            for (FeatureState.BriefSkill b : tk.brief) {
                Used u = used.computeIfAbsent(b.id, k -> new Used(b.id, b.source));
                u.tasks.add(t);
                if (b.sha256 != null) {
                    u.builtSha.add(b.sha256);
                }
            }
        }
        for (FeatureState.Gap g : s.knowledge.gaps) {
            if (phaseTasks.contains(g.task)) {
                Used u = used.computeIfAbsent(g.id, k -> new Used(g.id, g.source));
                u.gaps.add(g.task + ": " + g.where);
            }
        }
        if (used.isEmpty()) {
            return v;
        }
        Catalogue c = layers.catalogue();
        List<String> changed = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        sb.append("\n\nThe microskills of this phase: the skills its task briefs carried, and each knowledge gap (a skill "
                + "the task's diff matched that its brief did not carry). Check every `Must` rule of each skill against "
                + "the diff. The `Check` says how. Record a breach as a finding that cites the rule with "
                + "`--rule <id>:<Mn>`, proven by a reference:\n\n```text\naisdlc review record --severity <blocking|"
                + "non-blocking> --title \"<short title>\" --detail \"<what is wrong>\" --task <task id> --ref <file>:<line> "
                + "--rule <id>:<Mn>\n```");
        for (Used u : used.values()) {
            Optional<Microskill> skill = layers.skill(u.id);
            String now = c.get(u.id).map(Catalogue.Entry::sha256).orElse(null);
            boolean moved = now != null && !u.builtSha.isEmpty() && !u.builtSha.contains(now);
            if (moved) {
                changed.add(u.id);
            }
            sb.append("\n\n### ").append(u.id).append(" (").append(u.source).append("; ");
            List<String> why = new ArrayList<>();
            if (!u.tasks.isEmpty()) {
                why.add("used by " + String.join(", ", u.tasks));
            }
            for (String g : u.gaps) {
                why.add("knowledge gap in " + g);
            }
            sb.append(String.join("; ", why)).append(")");
            if (moved) {
                sb.append("\n\nChanged since the build: the skill's text changed after its tasks were built. The builder "
                        + "may not have seen these rules. Each finding on one of them says so.");
            }
            if (skill.isEmpty()) {
                sb.append("\n\n(The skill cannot be read now. Run `aisdlc knowledge show ").append(u.id).append("`.)");
                continue;
            }
            sb.append(sections(skill.get(), List.of("must", "check")));
            List<String> rules = new ArrayList<>();
            for (String t : u.tasks) {
                for (String r : ruleWaivers(s, u.id, t)) {
                    rules.add(r + " in " + t);
                }
            }
            if (!rules.isEmpty()) {
                sb.append("\n\nWaived by the developer, so record no finding on them: ").append(String.join("; ",
                        new LinkedHashSet<>(rules))).append(".");
            }
        }
        List<String> reads = reads(feature, s, phaseTasks);
        if (!reads.isEmpty()) {
            sb.append("\n\nThe knowledge the builders read while they built this phase:\n\n").append(Briefs.bullets(reads));
        }
        v.put(KNOWLEDGE, sb.toString());
        v.put(SOURCES, layers.sourcesBlock(used.keySet()));
        Map<String, String> commits = layers.commits(used.keySet());
        engine.store().update(feature, st -> {
            FeatureState.ReviewKnowledge rk = new FeatureState.ReviewKnowledge();
            rk.round = round;
            for (Used u : used.values()) {
                FeatureState.BriefSkill b = new FeatureState.BriefSkill();
                b.id = u.id;
                b.source = u.source;
                b.sha256 = c.get(u.id).map(Catalogue.Entry::sha256).orElse(null);
                b.origin = u.tasks.isEmpty() ? "gap" : "used";
                rk.skills.add(b);
            }
            rk.changed = new ArrayList<>(changed);
            rk.commits = new LinkedHashMap<>(commits);
            rk.at = engine.clock().iso();
            st.knowledgeOrNew().reviews.put(pid, rk);
        });
        return v;
    }

    /** A skill of the phase: the tasks that used it, the SHA-256 their briefs saw, and its gaps. */
    private static final class Used {
        final String id;
        final String source;
        final List<String> tasks = new ArrayList<>();
        final Set<String> builtSha = new LinkedHashSet<>();
        final List<String> gaps = new ArrayList<>();

        Used(String id, String source) {
            this.id = id;
            this.source = source;
        }
    }

    /** The reads of the phase's build steps: {@code <task>: knowledge show <id> --section how}. */
    private List<String> reads(String feature, FeatureState s, Set<String> tasks) {
        Map<String, String> stepTask = new LinkedHashMap<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if ("step.issued".equals(h.event) && h.detail != null && h.detail.get("work") instanceof String w
                    && tasks.contains(w) && h.detail.get("id") != null) {
                stepTask.put(String.valueOf(h.detail.get("id")), w);
            }
        }
        List<String> out = new ArrayList<>();
        for (KnowledgeReads.Read r : new KnowledgeReads(engine).read(feature)) {
            String task = r.step() == null ? null : stepTask.get(r.step());
            if (task == null) {
                continue;
            }
            String what = KnowledgeReads.FIND.equals(r.kind()) ? "knowledge find " + r.words() + " (" + r.hits() + " found)"
                    : "knowledge show " + r.id() + (r.section() == null ? "" : " --section " + r.section())
                    + (r.ref() == null ? "" : " --ref " + r.ref());
            out.add(task + ": " + what);
        }
        return out;
    }

    // ---- a review fix ----

    /** {@code knowledge} and {@code knowledgeSources} of a review fix: {@code Must} and {@code How} of each cited skill. */
    Map<String, String> reviewFix(String feature, ReviewFindings f) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put(KNOWLEDGE, "");
        v.put(SOURCES, "");
        Map<String, List<String>> cited = new LinkedHashMap<>();
        for (ReviewFindings.Finding x : f.openBlocking()) {
            if (x.rule == null) {
                continue;
            }
            String id = ReviewRecorder.ruleSkill(x.rule);
            if (id != null) {
                cited.computeIfAbsent(id, k -> new ArrayList<>()).add(x.id + " (" + x.rule + ")");
            }
        }
        if (cited.isEmpty() || !layers.any()) {
            return v;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("\n\nThe microskills the findings cite. Each finding breaks one `Must` rule. Follow every `Must` rule. "
                + "The `How` says how. Read a reference file with `aisdlc knowledge show <id> --ref <file>`.");
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : cited.entrySet()) {
            Optional<Microskill> skill = layers.skill(e.getKey());
            if (skill.isEmpty()) {
                continue;
            }
            ids.add(e.getKey());
            String source = layers.catalogue().get(e.getKey()).map(Catalogue.Entry::source).orElse("?");
            sb.append("\n\n### ").append(e.getKey()).append(" (").append(source).append("; cited by ")
                    .append(String.join(", ", e.getValue())).append(")");
            sb.append(sections(skill.get(), List.of("must", "how")));
            references(sb, e.getKey(), skill.get());
        }
        if (ids.isEmpty()) {
            return v;
        }
        v.put(KNOWLEDGE, sb.toString());
        v.put(SOURCES, layers.sourcesBlock(ids));
        return v;
    }

    // ---- shared ----

    /** The skill's sections, each under a level 4 heading. */
    static String sections(Microskill skill, List<String> keys) {
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            String body = skill.section(key).strip();
            if (!body.isEmpty()) {
                sb.append("\n\n#### ").append(SectionCutter.heading(key)).append("\n\n").append(body);
            }
        }
        return sb.toString();
    }

    private static void references(StringBuilder sb, String id, Microskill skill) {
        if (!skill.references().isEmpty()) {
            sb.append("\n\nReference files of ").append(id).append(" (read one with `aisdlc knowledge show ").append(id)
                    .append(" --ref <file>`): ").append(String.join(", ", skill.references().stream().map(r -> "`" + r + "`")
                    .toList())).append(".");
        }
    }

    /** The rules of a skill the developer waived for the task (or the feature): {@code M2 (reason)}. */
    static List<String> ruleWaivers(FeatureState s, String id, String task) {
        List<String> out = new ArrayList<>();
        if (s.knowledge == null) {
            return out;
        }
        for (FeatureState.Waiver w : s.knowledge.waivers) {
            if (w.rule != null && id.equals(w.id) && (w.task == null || w.task.equals(task))) {
                out.add(w.rule + " (" + Briefs.oneLine(w.reason) + ")");
            }
        }
        return out;
    }

    /** The whole-skill waivers for the feature ({@code task} null) or one task, as lines. */
    static List<String> waiverLines(FeatureState s, String task) {
        List<String> out = new ArrayList<>();
        if (s.knowledge == null) {
            return out;
        }
        for (FeatureState.Waiver w : s.knowledge.waivers) {
            if (w.rule == null && java.util.Objects.equals(w.task, task)) {
                out.add(w.id + (task == null ? " for the feature" : " for " + task) + ": " + Briefs.oneLine(w.reason));
            }
        }
        return out;
    }
}
