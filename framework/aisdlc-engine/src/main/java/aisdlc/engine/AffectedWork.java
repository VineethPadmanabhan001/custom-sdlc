package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.TextFiles;
import aisdlc.plan.PlanDoc;
import aisdlc.questions.ClarificationsDoc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What was built on a question's answer (DD-11): the clarification items that name the question, the plan tasks whose
 * {@code Relies on} names those items, and the PRs of the branches those tasks sit on. {@code questions answer} and
 * {@code questions import} print it when an answer differs from the assumption ({@code QuestionsImpact}), and the
 * late-answer brief carries it.
 */
public final class AffectedWork {

    private static final Pattern GQ = Pattern.compile("GQ-\\d+");

    /** A plan task that relies on an item. {@code via} lists the items it names. */
    public record TaskRef(String id, String title, boolean done, int phase, String branch, List<String> via) {
    }

    /** A PR of a branch the tasks sit on; {@code number} is null until it is recorded. */
    public record PrRef(String kind, String phase, String branch, Integer number, String target, boolean merged) {
    }

    /** What one question touches. */
    public record Result(String question, List<String> items, List<TaskRef> tasks, List<PrRef> prs) {
        public boolean isEmpty() {
            return tasks.isEmpty();
        }
    }

    private final Engine engine;

    public AffectedWork(Engine engine) {
        this.engine = engine;
    }

    public Result forQuestion(String feature, String questionId) {
        Set<String> items = new LinkedHashSet<>();
        Path clar = engine.paths().clarificationsMd(feature);
        if (Files.isRegularFile(clar)) {
            for (ClarificationsDoc.Item i : ClarificationsDoc.parse(TextFiles.read(clar)).items()) {
                Matcher m = GQ.matcher(i.key("questions") + " " + i.key("question"));
                while (m.find()) {
                    if (m.group().equals(questionId)) {
                        items.add(i.id());
                    }
                }
            }
        }
        List<TaskRef> tasks = new ArrayList<>();
        List<PrRef> prs = new ArrayList<>();
        Path planFile = engine.paths().planMd(feature);
        if (items.isEmpty() || !Files.isRegularFile(planFile)) {
            return new Result(questionId, new ArrayList<>(items), tasks, prs);
        }
        FeatureState s = engine.store().read(feature);
        PlanDoc plan = PlanDoc.read(planFile);
        for (PlanDoc.Task t : plan.tasks()) {
            List<String> via = new ArrayList<>();
            for (String r : t.reliesOn()) {
                if (items.contains(r)) {
                    via.add(r);
                }
            }
            if (!via.isEmpty()) {
                tasks.add(new TaskRef(t.id(), t.title(), t.ticked(), t.phase(), branchOf(s, t.phase()), via));
            }
        }
        Set<String> seen = new LinkedHashSet<>();
        for (TaskRef t : tasks) {
            for (FeatureState.Pr pr : s.prs) {
                boolean mine = ("P" + t.phase()).equals(pr.phase) || (pr.branch != null && pr.branch.equals(t.branch()));
                if (mine && !"plan".equals(pr.kind) && seen.add(pr.branch + "#" + pr.number)) {
                    prs.add(new PrRef(pr.kind, pr.phase, pr.branch, pr.number, pr.target, pr.merged != null));
                }
            }
        }
        return new Result(questionId, new ArrayList<>(items), tasks, prs);
    }

    private static String branchOf(FeatureState s, int phase) {
        if (FeatureState.MODE_QUICK.equals(s.mode)) {
            return s.branches.get("plan");
        }
        FeatureState.Phase p = s.phaseById("P" + phase);
        return p == null ? null : p.branch;
    }

    /** The lines for people. Empty when nothing was built on the question. */
    public List<String> lines(Result r) {
        List<String> out = new ArrayList<>();
        if (r.isEmpty()) {
            return out;
        }
        out.add("Built on " + r.question() + " (" + String.join(", ", r.items()) + "):");
        for (TaskRef t : r.tasks()) {
            out.add("  " + t.id() + " " + t.title() + " (" + (t.done() ? "done" : "not done yet")
                    + (t.branch() == null ? "" : ", branch " + t.branch()) + "; relies on " + String.join(", ", t.via()) + ")");
        }
        for (PrRef p : r.prs()) {
            out.add("  PR " + (p.number() == null ? "(number not recorded)" : "#" + p.number()) + " of " + p.branch()
                    + (p.target() == null ? "" : " into " + p.target()) + (p.merged() ? ", merged" : ""));
        }
        return out;
    }

    /** The same as one block for a brief; {@code (none)} when nothing was built on the question. */
    public String text(Result r) {
        List<String> l = lines(r);
        return l.isEmpty() ? "(none: no task relies on " + r.question() + ")" : String.join("\n", l);
    }
}
