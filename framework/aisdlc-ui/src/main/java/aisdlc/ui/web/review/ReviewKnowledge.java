package aisdlc.ui.web.review;

import aisdlc.core.FeatureState;
import aisdlc.engine.DocBlocks;
import aisdlc.engine.KnowledgeLayers;
import aisdlc.knowledge.Catalogue;
import aisdlc.plan.PlanCheck;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The knowledge a review page shows (slice 2, 8.7; DD-28, design 14.4.4). Plain text only, for {@code th:text}.
 *
 * <ul>
 *   <li><b>{@code clarifications.md}:</b> each skill the jar matched for the feature ({@code knowledge.applied}), with its
 *       source and where it matched. A skill the record's {@code ## Knowledge applied} lists goes beside that line's block
 *       ({@link #byAnchor}); the others are listed apart ({@link #unlisted}).</li>
 *   <li><b>{@code plan.md}:</b> each task's skills and where each came from (a rule, the planner, {@code requires}),
 *       computed as {@code aisdlc knowledge matches} does ({@link KnowledgeLayers#task}), beside the task's block
 *       ({@link #tasks}); and the {@code check plan} warnings with their codes.</li>
 * </ul>
 *
 * Null (nothing shown, the page as before slice 2) for a feature with no knowledge.
 *
 * @param byAnchor the skills the record lists, by the anchor of their line's block
 * @param unlisted the skills the record does not list (or all of them, before the record exists)
 * @param tasks    each task's skills, by the task's ID (its block's anchor); only tasks with something to show
 * @param warnings the {@code check plan} warnings (O-109)
 */
public record ReviewKnowledge(Map<String, Skill> byAnchor, List<Skill> unlisted, Map<String, TaskSkills> tasks,
                              List<Warning> warnings) {

    /** A line of {@code ## Knowledge applied}: {@code - <id> (<source>): <where>}, as the record check reads it. */
    private static final Pattern APPLIED_LINE = Pattern.compile("^`?([a-z0-9][a-z0-9-]*\\.[a-z0-9][a-z0-9-]*)`?(?![\\w.-])");

    /**
     * One skill the jar matched for the feature.
     *
     * @param id        its ID
     * @param source    its source ({@code team}, or a shared repo's name)
     * @param matchedBy name, alias, artifact or requires
     * @param where     where it matched, in plain words
     * @param drift     the artifact's other major version, in words, or null
     * @param late      true when it was first matched after the clarifications (T-22)
     * @param waived    the reason of the developer's waiver for the whole feature, or null
     */
    public record Skill(String id, String source, String matchedBy, String where, String drift, boolean late,
                        String waived) {
    }

    /**
     * A skill a task's brief carries.
     *
     * @param id     its ID
     * @param source its source
     * @param origin {@code rule}, {@code planner} or {@code requires}
     * @param from   the origin in words: "a rule", "the planner", "requires"
     * @param where  where it came from: the rule's match, the planner's reason, or the skill that requires it
     */
    public record TaskSkill(String id, String source, String origin, String from, String where) {
    }

    /** A waiver that covers a task: the skill, its rule (or null), "this task" or "the whole feature", the reason. */
    public record Waived(String id, String rule, String scope, String reason) {

        /** {@code <id> [Mn] for <scope>: <reason>}. */
        public String text() {
            return id + (rule == null ? "" : " " + rule) + " for " + scope + ": " + reason;
        }
    }

    /** One task's skills and the waivers that cover it. */
    public record TaskSkills(String task, List<TaskSkill> skills, List<Waived> waived) {
    }

    /** One {@code check plan} warning: its code, the task or skill it is about, its message. */
    public record Warning(String code, String item, String message) {
    }

    /** The skill whose record line is the block with this anchor, or null. */
    public Skill skill(String anchor) {
        return byAnchor.get(anchor);
    }

    /** The skills of the task whose block has this anchor, or null. */
    public TaskSkills task(String anchor) {
        return tasks.get(anchor);
    }

    // ---- clarifications.md ----

    /**
     * The feature's matches beside the record's lines.
     *
     * @param s      the feature's state
     * @param blocks the record's blocks (empty when it does not exist yet)
     * @return null when the feature has no match
     */
    static ReviewKnowledge clarifications(FeatureState s, List<DocBlocks.Block> blocks) {
        if (s.knowledge == null || s.knowledge.applied.isEmpty()) {
            return null;
        }
        String section = DocBlocks.slug(ClarificationsDoc.KNOWLEDGE);
        Map<String, String> anchorOf = new LinkedHashMap<>();
        for (DocBlocks.Block b : blocks) {
            if (b.kind() == DocBlocks.Kind.LIST_ITEM && section.equals(b.section())) {
                Matcher m = APPLIED_LINE.matcher(b.text().strip());
                if (m.find()) {
                    anchorOf.putIfAbsent(m.group(1), b.anchor());
                }
            }
        }
        Map<String, Skill> byAnchor = new LinkedHashMap<>();
        List<Skill> unlisted = new ArrayList<>();
        for (FeatureState.Applied a : s.knowledge.applied) {
            if (a.id == null) {
                continue;
            }
            Skill k = new Skill(a.id, a.source, a.matchedBy, a.where, drift(a.drift),
                    s.knowledge.newSinceClarifications.contains(a.id), featureWaiver(s, a.id));
            String anchor = anchorOf.get(a.id);
            if (anchor != null && !byAnchor.containsKey(anchor)) {
                byAnchor.put(anchor, k);
            } else {
                unlisted.add(k);
            }
        }
        return new ReviewKnowledge(byAnchor, unlisted, Map.of(), List.of());
    }

    private static String drift(FeatureState.Drift d) {
        return d == null ? null : d.artifact + " is at " + d.version + "; the skill is written for major version " + d.major;
    }

    /** The reason of a waiver of the whole skill for the whole feature, or null. */
    private static String featureWaiver(FeatureState s, String id) {
        for (FeatureState.Waiver w : s.knowledge.waivers) {
            if (w.task == null && w.coversSkill(id, null)) {
                return w.reason;
            }
        }
        return null;
    }

    // ---- plan.md ----

    /**
     * Each live task's skills, as {@code aisdlc knowledge matches} computes them, and the {@code check plan} warnings.
     *
     * @param s        the feature's state
     * @param plan     {@code plan.md}
     * @param clar     {@code clarifications.md}, or null
     * @param layers   the jar's knowledge rules, on the repo's catalogue
     * @param warnings the warnings of {@code check plan}
     * @return null when no task has a skill or a waiver and nothing warns
     */
    static ReviewKnowledge plan(FeatureState s, PlanDoc plan, ClarificationsDoc clar, KnowledgeLayers layers,
                                List<PlanCheck.Failure> warnings) {
        Catalogue c = layers.catalogue();
        Map<String, TaskSkills> tasks = new LinkedHashMap<>();
        for (PlanDoc.Task t : plan.tasks()) {
            if (t.isSuperseded()) {
                continue;
            }
            KnowledgeLayers.TaskSkills ts = layers.task(t, clar, s);
            List<TaskSkill> skills = new ArrayList<>();
            for (FeatureState.BriefSkill b : ts.brief()) {
                skills.add(new TaskSkill(b.id, b.source, b.origin, from(b.origin), where(b, ts, t, c)));
            }
            List<Waived> waived = waived(s, t.id(), ts);
            if (!skills.isEmpty() || !waived.isEmpty()) {
                tasks.put(t.id(), new TaskSkills(t.id(), skills, waived));
            }
        }
        List<Warning> list = new ArrayList<>();
        for (PlanCheck.Failure f : warnings) {
            list.add(new Warning(f.code(), f.item(), f.message()));
        }
        if (tasks.isEmpty() && list.isEmpty()) {
            return null;
        }
        return new ReviewKnowledge(Map.of(), List.of(), tasks, list);
    }

    private static String from(String origin) {
        return switch (origin == null ? "" : origin) {
            case KnowledgeLayers.ORIGIN_RULE -> "a rule";
            case KnowledgeLayers.ORIGIN_PLANNER -> "the planner";
            case KnowledgeLayers.ORIGIN_REQUIRES -> "requires";
            default -> String.valueOf(origin);
        };
    }

    /** Where a brief's skill came from: the rule's match, the planner's reason, or the skills that require it. */
    private static String where(FeatureState.BriefSkill b, KnowledgeLayers.TaskSkills ts, PlanDoc.Task t, Catalogue c) {
        if (KnowledgeLayers.ORIGIN_RULE.equals(b.origin)) {
            for (FeatureState.Match m : ts.rules()) {
                if (b.id.equals(m.id)) {
                    return m.where;
                }
            }
            return "a rule match";
        }
        if (KnowledgeLayers.ORIGIN_PLANNER.equals(b.origin)) {
            for (PlanDoc.Use u : t.usesWithReasons()) {
                if (b.id.equals(c.resolve(u.id())) && !u.reason().isBlank()) {
                    return u.reason();
                }
            }
            return "named in the task's Uses";
        }
        List<String> by = new ArrayList<>();
        for (FeatureState.BriefSkill other : ts.brief()) {
            if (!other.id.equals(b.id) && c.get(other.id).map(e -> e.requires().stream().map(c::resolve)
                    .anyMatch(b.id::equals)).orElse(false)) {
                by.add(other.id);
            }
        }
        return by.isEmpty() ? "required by a skill of the brief" : "required by " + String.join(", ", by);
    }

    /**
     * The waivers that cover a task: those for the task itself (a skill or one rule), and those for the whole feature of
     * a skill the task's rules or {@code Uses} name.
     */
    private static List<Waived> waived(FeatureState s, String task, KnowledgeLayers.TaskSkills ts) {
        List<Waived> out = new ArrayList<>();
        if (s == null || s.knowledge == null) {
            return out;
        }
        List<String> named = new ArrayList<>(ts.uses());
        ts.rules().forEach(m -> named.add(m.id));
        for (FeatureState.Waiver w : s.knowledge.waivers) {
            if (task.equals(w.task)) {
                out.add(new Waived(w.id, w.rule, "this task", w.reason));
            } else if (w.task == null && w.rule == null && named.contains(w.id)) {
                out.add(new Waived(w.id, null, "the whole feature", w.reason));
            }
        }
        return out;
    }
}
