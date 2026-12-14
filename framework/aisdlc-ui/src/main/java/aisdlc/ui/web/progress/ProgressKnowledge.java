package aisdlc.ui.web.progress;

import aisdlc.core.FeatureState;
import aisdlc.engine.ReviewFindings;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The knowledge of the progress screen (slice 2, 8.7; DD-28, design 14.4.4), per phase, read from the state and the
 * reviewers' findings: each task's skills (what its brief carried, {@code knowledge.tasks.<task>.brief}, with the
 * origin), its knowledge gaps, the waivers for it, and each open review finding that cites a {@code Must} rule, with
 * <b>Waive this rule</b>. A skill or a cited rule is marked "changed since the build" when the phase's last review brief
 * names its skill in {@code knowledge.reviews.<phase>.changed} (T-12). Plain text only, for {@code th:text}.
 *
 * @param phases each phase with something to show, by its ID
 */
public record ProgressKnowledge(Map<String, PhaseKnowledge> phases) {

    /** A finding's rule, {@code <id>:<Mn>} (or with a space), as the review recorder writes it. */
    private static final Pattern RULE = Pattern.compile("^([a-z0-9]+(?:-[a-z0-9]+)*\\.[a-z0-9]+(?:-[a-z0-9]+)*)[: ]\\s*(M\\d+)$");

    /** A skill a task's brief carried: {@code origin} rule, planner or requires. */
    public record Skill(String id, String source, String origin, boolean changed) {

        /** The origin in words: "a rule", "the planner", "requires". */
        public String from() {
            return "rule".equals(origin) ? "a rule" : "planner".equals(origin) ? "the planner" : String.valueOf(origin);
        }
    }

    /** A skill the task's diff matched that its brief did not carry (layer 4). It only warns. */
    public record Gap(String id, String source, String where) {
    }

    /** A waiver for the task: a skill, or one rule of it. */
    public record Waived(String id, String rule, String reason) {

        /** {@code <id> [Mn]: <reason>}. */
        public String text() {
            return id + (rule == null ? "" : " " + rule) + ": " + reason;
        }
    }

    /**
     * An open review finding that cites a rule.
     *
     * @param phase    its phase
     * @param id       the finding's ID
     * @param severity blocking or non-blocking
     * @param title    its title
     * @param skill    the skill of the rule
     * @param rule     the rule, {@code M2}
     * @param task     the finding's task, or null
     * @param changed  true when the skill changed between the task's build and its review
     */
    public record RuleFinding(String phase, String id, String severity, String title, String skill, String rule,
                              String task, boolean changed) {

        public boolean blocking() {
            return ReviewFindings.BLOCKING.equals(severity);
        }
    }

    /** One task's knowledge. */
    public record TaskKnowledge(String task, List<Skill> skills, List<Gap> gaps, List<Waived> waived,
                                List<RuleFinding> findings) {
    }

    /** One phase's knowledge: its tasks, and the findings citing a rule that name none of its tasks. */
    public record PhaseKnowledge(String phase, List<TaskKnowledge> tasks, List<RuleFinding> otherFindings) {
    }

    /** The knowledge of a phase, or null when it has nothing to show. */
    public PhaseKnowledge phase(String id) {
        return id == null ? null : phases.get(id);
    }

    /**
     * @param s        the feature's state
     * @param phases   the screen's phases, with their tasks
     * @param findings the reviewers' findings of a phase ID, or null for none
     * @return null for a feature with no knowledge (the state's {@code knowledge} is null), and when no phase has a
     *         skill, a gap, a waiver or a finding that cites a rule to show, so the screen is as before
     */
    static ProgressKnowledge of(FeatureState s, List<ProgressPage.PhaseRow> phases,
                                Function<String, ReviewFindings> findings) {
        FeatureState.Knowledge k = s.knowledge;
        if (k == null) {
            return null;
        }
        Map<String, PhaseKnowledge> out = new LinkedHashMap<>();
        for (ProgressPage.PhaseRow p : phases) {
            if (p.id() == null) {
                continue;
            }
            FeatureState.ReviewKnowledge review = k == null ? null : k.reviews.get(p.id());
            Set<String> changed = review == null || review.changed == null ? Set.of() : new LinkedHashSet<>(review.changed);
            List<RuleFinding> cited = ruleFindings(p.id(), findings == null ? null : findings.apply(p.id()), changed);
            Set<String> ids = new LinkedHashSet<>();
            p.tasks().forEach(t -> ids.add(t.id()));
            List<TaskKnowledge> tasks = new ArrayList<>();
            for (String task : ids) {
                TaskKnowledge tk = task(k, task, changed, cited);
                if (tk != null) {
                    tasks.add(tk);
                }
            }
            List<RuleFinding> other = cited.stream().filter(f -> f.task() == null || !ids.contains(f.task())).toList();
            if (!tasks.isEmpty() || !other.isEmpty()) {
                out.put(p.id(), new PhaseKnowledge(p.id(), tasks, other));
            }
        }
        return out.isEmpty() ? null : new ProgressKnowledge(out);
    }

    private static TaskKnowledge task(FeatureState.Knowledge k, String task, Set<String> changed, List<RuleFinding> cited) {
        List<Skill> skills = new ArrayList<>();
        List<Gap> gaps = new ArrayList<>();
        List<Waived> waived = new ArrayList<>();
        if (k != null) {
            FeatureState.TaskKnowledge tk = k.tasks.get(task);
            if (tk != null && tk.brief != null) {
                for (FeatureState.BriefSkill b : tk.brief) {
                    skills.add(new Skill(b.id, b.source, b.origin, changed.contains(b.id)));
                }
            }
            for (FeatureState.Gap g : k.gaps) {
                if (task.equals(g.task)) {
                    gaps.add(new Gap(g.id, g.source, g.where));
                }
            }
            for (FeatureState.Waiver w : k.waivers) {
                if (task.equals(w.task)) {
                    waived.add(new Waived(w.id, w.rule, w.reason));
                }
            }
        }
        List<RuleFinding> mine = cited.stream().filter(f -> task.equals(f.task())).toList();
        if (skills.isEmpty() && gaps.isEmpty() && waived.isEmpty() && mine.isEmpty()) {
            return null;
        }
        return new TaskKnowledge(task, skills, gaps, waived, mine);
    }

    /** The open findings of a phase that cite a rule, in the file's order. */
    private static List<RuleFinding> ruleFindings(String phase, ReviewFindings f, Set<String> changed) {
        List<RuleFinding> out = new ArrayList<>();
        if (f == null) {
            return out;
        }
        for (ReviewFindings.Finding x : f.findings) {
            if (!x.isOpen() || x.rule == null) {
                continue;
            }
            Matcher m = RULE.matcher(x.rule.strip());
            if (!m.matches()) {
                continue;
            }
            out.add(new RuleFinding(phase, x.id, x.severity, x.title, m.group(1), m.group(2),
                    x.task == null || x.task.isBlank() ? null : x.task, changed.contains(m.group(1))));
        }
        return out;
    }
}
