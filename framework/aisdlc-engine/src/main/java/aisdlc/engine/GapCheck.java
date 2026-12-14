package aisdlc.engine;

import aisdlc.core.FeatureState;
import aisdlc.core.Git;
import aisdlc.core.Paths;
import aisdlc.knowledge.Catalogue;
import aisdlc.knowledge.Matcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Layer 4 of design 14.4.4, checked afterwards: when a build task's green attempt is committed, the jar matches the
 * skills' {@code aisdlc-when-files} against the task's changed paths and {@code aisdlc-when-code} against its added
 * lines. A matching skill that the task's brief did not carry, and that is not waived for the task, is a knowledge gap:
 * recorded in {@code knowledge.gaps}, named in the next answer's message, carried into the review brief (its
 * {@code Must} and {@code Check}) and listed in the audit report. It only warns: no setting makes it block.
 *
 * <p>The diff is the task's commit against the attempt's start, outside {@code docs/aisdlc/} and {@code .aisdlc/}: the
 * code that landed. A failed attempt is restored, so its diff is not checked.
 */
public final class GapCheck {

    /** History event of a gap. */
    public static final String EVENT = "knowledge.gap";

    private final Engine engine;
    private final KnowledgeLayers layers;

    public GapCheck(Engine engine) {
        this(engine, new KnowledgeLayers(engine));
    }

    GapCheck(Engine engine, KnowledgeLayers layers) {
        this.engine = engine;
        this.layers = layers;
    }

    /** The changed paths and the added lines of a diff. */
    public record Diff(List<String> paths, List<String> added) {
    }

    /** The diff between two commits, outside {@code docs/aisdlc/} (the feature and contract folders) and {@code .aisdlc/}. */
    public Diff diff(String feature, String from, String to) {
        Git git = engine.git();
        List<String> paths = new ArrayList<>();
        List<String> added = new ArrayList<>();
        if (from == null || to == null) {
            return new Diff(paths, added);
        }
        String[] exclude = {":(exclude)" + Paths.DOCS_REL, ":(exclude).aisdlc"}; // a task never edits these
        Git.Result names = git.exec("diff", "--name-only", "--no-renames", from, to, "--", ".", exclude[0], exclude[1]);
        if (names.exitCode() == 0) {
            for (String l : names.out().split("\n")) {
                String p = l.strip().replace('\\', '/');
                if (!p.isEmpty()) {
                    paths.add(p);
                }
            }
        }
        Git.Result body = git.exec("diff", "-U0", "--no-color", "--no-renames", from, to, "--", ".", exclude[0], exclude[1]);
        if (body.exitCode() == 0) {
            for (String l : body.out().split("\n")) {
                if (l.startsWith("+") && !l.startsWith("+++")) {
                    added.add(l.substring(1));
                }
            }
        }
        return new Diff(paths, added);
    }

    /**
     * Checks a task's committed diff, records each new gap, and returns them. Nothing is written when the catalogue is
     * empty or nothing matches outside the brief.
     */
    public List<FeatureState.Gap> check(String feature, String task, String from, String to) {
        if (!layers.any()) {
            return List.of();
        }
        Diff d = diff(feature, from, to);
        if (d.paths().isEmpty() && d.added().isEmpty()) {
            return List.of();
        }
        Catalogue c = layers.catalogue();
        FeatureState s = engine.store().read(feature);
        List<String> carried = new ArrayList<>();
        if (s.knowledge != null && s.knowledge.tasks.get(task) != null) {
            s.knowledge.tasks.get(task).brief.forEach(b -> carried.add(b.id));
        }
        List<FeatureState.Gap> gaps = new ArrayList<>();
        String now = engine.clock().iso();
        for (Matcher.Match m : Matcher.diff(c, d.paths(), d.added())) {
            if (carried.contains(m.id()) || KnowledgeLayers.taskWaived(s, m.id(), task)) {
                continue;
            }
            boolean known = s.knowledge != null && s.knowledge.gaps.stream()
                    .anyMatch(g -> task.equals(g.task) && m.id().equals(g.id));
            if (known) {
                continue;
            }
            FeatureState.Gap g = new FeatureState.Gap();
            g.task = task;
            g.id = m.id();
            g.source = m.source();
            g.matchedBy = m.by();
            g.where = (Matcher.BY_FILES.equals(m.by()) ? "files " + m.what() + " matched " + m.where()
                    : "code " + m.what() + " in an " + m.where());
            g.at = now;
            gaps.add(g);
        }
        if (gaps.isEmpty()) {
            return gaps;
        }
        engine.store().update(feature, st -> {
            FeatureState.Knowledge k = st.knowledgeOrNew();
            for (FeatureState.Gap g : gaps) {
                k.gaps.add(g);
                k.notices.add("Knowledge gap in " + task + ": " + g.id + " (" + g.source + ") matches the task's diff ("
                        + g.where + "), but the task's brief did not carry it. The review checks its rules.");
                Map<String, Object> det = new LinkedHashMap<>();
                det.put("task", task);
                det.put("id", g.id);
                det.put("matchedBy", g.matchedBy);
                det.put("where", g.where);
                st.record(engine.clock(), EVENT, det);
            }
        });
        return gaps;
    }
}
