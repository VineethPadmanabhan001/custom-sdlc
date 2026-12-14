package aisdlc.engine;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.knowledge.Microskill;
import aisdlc.knowledge.SkillIds;
import aisdlc.plan.PlanDoc;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * {@code aisdlc knowledge waive <id> --reason <text> [--task <task>] [--rule <Mn>]} (DD-28, human-only, DD-5): only the
 * developer can remove a rule match (design 14.4.4, layer 2). A waiver covers the whole feature (a false name match), one
 * task ({@code --task}), or one rule of the skill ({@code --rule}). It is recorded in {@code knowledge.waivers} and the
 * history (the retro reads it).
 *
 * <p>A waiver of a rule closes the open review findings that cite it (D-073), in every phase's findings file, as the
 * developer's resolution. A waiver that covers more (the whole skill, or every task) closes those findings too.
 *
 * <p>Refused (exit 3) while an agent step is open: an agent never reaches this command (the guard asks the developer for
 * every human-only command), and the jar does not change the knowledge of a step that runs.
 */
public final class KnowledgeWaivers {

    /** History event of a waiver. */
    public static final String EVENT = "knowledge.waived";

    private static final Pattern RULE = Pattern.compile("^M\\d+$");

    private final Engine engine;

    public KnowledgeWaivers(Engine engine) {
        this.engine = engine;
    }

    /** What a waiver did. */
    public record Waived(String id, String task, String rule, String reason, List<String> closedFindings, String message) {
    }

    /** Records the waiver; closes the findings it covers. */
    public Waived waive(String feature, String id, String reason, String task, String rule) {
        if (id == null || id.isBlank()) {
            throw AisdlcException.usage("knowledge waive needs the skill's ID");
        }
        String skillId = id.strip();
        if (!SkillIds.isValid(skillId)) {
            throw AisdlcException.usage("'" + id + "' is not a microskill ID (" + SkillIds.rule() + ")");
        }
        if (reason == null || reason.isBlank()) {
            throw AisdlcException.usage("knowledge waive needs --reason <text>: the reason is recorded");
        }
        FeatureState s = engine.store().read(feature);
        if (s.openStep != null && "agent".equals(s.openStep.kind) && !engine.clock().isExpired(s.openStep.leaseUntil)) {
            throw AisdlcException.refused("an agent step is open (" + s.openStep.id + "); knowledge waive is the developer's "
                    + "own command (human-only). Wait until the step is reported, or end it with `aisdlc step --abandon`");
        }
        KnowledgeLayers layers = new KnowledgeLayers(engine);
        String resolved = layers.catalogue().resolve(skillId);
        boolean known = layers.catalogue().contains(resolved) || knownInState(s, skillId);
        if (!known) {
            throw AisdlcException.usage("no skill " + skillId + " is in the knowledge catalogue or in the feature's matches "
                    + "(aisdlc knowledge list shows the IDs)");
        }
        String t = task == null || task.isBlank() ? null : task.strip();
        if (t != null) {
            PlanDoc plan = layers.plan(feature);
            if (plan == null || plan.task(t).isEmpty()) {
                throw AisdlcException.usage("--task " + t + ": plan.md has no such task");
            }
        }
        String r = rule == null || rule.isBlank() ? null : rule.strip().toUpperCase(java.util.Locale.ROOT);
        if (r != null) {
            if (!RULE.matcher(r).matches()) {
                throw AisdlcException.usage("--rule must be a rule of the skill's Must section, such as M2, not '" + rule + "'");
            }
            Optional<Microskill> skill = layers.skill(resolved);
            if (skill.isPresent() && skill.get().must().stream().noneMatch(m -> r.equals(m.id()))) {
                throw AisdlcException.usage(resolved + " has no rule " + r + " (its rules: " + String.join(", ",
                        skill.get().must().stream().map(Microskill.Rule::id).toList()) + ")");
            }
        }
        String waivedId = layers.catalogue().contains(resolved) ? resolved : skillId;
        String now = engine.clock().iso();
        String why = reason.strip();
        engine.store().update(feature, st -> {
            FeatureState.Waiver w = new FeatureState.Waiver();
            w.id = waivedId;
            w.reason = why;
            w.task = t;
            w.rule = r;
            w.at = now;
            st.knowledgeOrNew().waivers.add(w);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("id", waivedId);
            d.put("task", t);
            d.put("rule", r);
            d.put("reason", why);
            st.record(engine.clock(), EVENT, d);
        });
        List<String> closed = closeFindings(feature, waivedId, t, r, why);
        String scope = r != null ? "rule " + r + " of " + waivedId : waivedId;
        String where = t != null ? " for task " + t : " for the whole feature";
        String message = "Waived " + scope + where + ": " + why + "." + (closed.isEmpty() ? ""
                : " Closed the review finding(s) that cite it: " + String.join(", ", closed) + ".");
        return new Waived(waivedId, t, r, why, closed, message);
    }

    private static boolean knownInState(FeatureState s, String id) {
        if (s.knowledge == null) {
            return false;
        }
        if (s.knowledge.applied(id) != null) {
            return true;
        }
        for (FeatureState.TaskKnowledge tk : s.knowledge.tasks.values()) {
            if (tk.brief.stream().anyMatch(b -> id.equals(b.id)) || tk.rules.stream().anyMatch(m -> id.equals(m.id))) {
                return true;
            }
        }
        return s.knowledge.gaps.stream().anyMatch(g -> id.equals(g.id));
    }

    /**
     * Closes the open findings that cite a rule the waiver covers (D-073): {@code resolved}, by the developer, with the
     * waiver's reason. Returns their IDs.
     */
    List<String> closeFindings(String feature, String id, String task, String rule, String reason) {
        List<String> closed = new ArrayList<>();
        java.nio.file.Path dir = engine.paths().reviewsDir(feature);
        if (!Files.isDirectory(dir)) {
            return closed;
        }
        FeatureState s = engine.store().read(feature);
        List<String> phases = new ArrayList<>();
        for (FeatureState.Phase p : s.phases) {
            if (p.id != null) {
                phases.add(p.id);
            }
        }
        for (int n = 1; n <= 99; n++) {
            if (Files.isRegularFile(engine.paths().reviewFindingsJson(feature, n)) && !phases.contains("P" + n)) {
                phases.add("P" + n);
            }
        }
        for (String pid : phases) {
            if (!Files.isRegularFile(engine.paths().reviewFindingsJson(feature, ReviewFindings.phaseNumber(pid)))) {
                continue;
            }
            engine.store().locked(() -> {
                ReviewFindings f = ReviewFindings.read(engine.paths(), feature, pid);
                boolean changed = false;
                int round = f.rounds.isEmpty() ? 0 : f.lastRound().n;
                for (ReviewFindings.Finding x : f.findings) {
                    if (!x.isOpen() || x.rule == null) {
                        continue;
                    }
                    String skill = ReviewRecorder.ruleSkill(x.rule);
                    String n = ReviewRecorder.ruleNumber(x.rule);
                    boolean covers = id.equals(skill) && (rule == null || rule.equals(n))
                            && (task == null || task.equals(x.task));
                    if (covers) {
                        f.setStatus(x, ReviewFindings.RESOLVED, "developer", "waived with knowledge waive: " + reason,
                                Math.max(round, x.round), engine.clock().iso());
                        closed.add(x.id);
                        changed = true;
                    }
                }
                if (changed) {
                    f.write(engine.paths(), feature);
                }
                return null;
            });
        }
        if (!closed.isEmpty()) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("id", id);
            d.put("task", task);
            d.put("rule", rule);
            d.put("findings", closed);
            engine.store().update(feature, st -> st.record(engine.clock(), "knowledge.waiver-closed", d));
        }
        return closed;
    }
}
