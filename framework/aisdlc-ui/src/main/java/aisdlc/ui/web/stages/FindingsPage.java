package aisdlc.ui.web.stages;

import aisdlc.core.FeatureState;
import aisdlc.engine.Engine;
import aisdlc.engine.ReviewFindings;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Stage 9's work area (UI redesign plan, step 3b; mock-up 9): the reviewer's findings of one phase with their proof, from
 * {@code reviews/p<n>.json}, and what the last round was given.
 *
 * @param phase    the phase
 * @param rounds   how many reviewer rounds are recorded
 * @param round    the last round's number, or 0
 * @param findings the findings, blocking and open ones first
 * @param open     how many are open and blocking
 * @param given    what the last round was given, or empty before the first
 * @param problem  why the file cannot be read, or null
 */
public record FindingsPage(String phase, int rounds, int round, List<Row> findings, int open, List<Given> given,
                           String problem) {

    private static final Pattern RULE = Pattern.compile("^(\\S+):(M\\d+)$");

    /**
     * One finding.
     *
     * @param proof   the proof in words
     * @param against what it was checked against: a named requirement, or null
     * @param where   the file and line, or null
     * @param skill   the team rule's skill when the finding cites one, else null
     * @param rule    the rule, {@code M2}, or null
     * @param testRun the ID of the test run that proves it, or null
     * @param last    the last entry of the finding's history in words, or null
     */
    public record Row(String id, int round, boolean blocking, boolean open, String title, String detail, String task,
                      String proof, String testRun, String against, String where, String skill, String rule,
                      String last) {
    }

    /** Something the reviewer was given. */
    public record Given(String what, String detail, boolean code) {
    }

    public static FindingsPage of(Engine engine, FeatureState s, String phase) {
        ReviewFindings f;
        try {
            f = ReviewFindings.read(engine.paths(), s.feature, phase);
        } catch (RuntimeException e) {
            return new FindingsPage(phase, 0, 0, List.of(), 0, List.of(), "The findings of this phase cannot be read.");
        }
        if (f == null || f.rounds.isEmpty() && f.findings.isEmpty()) {
            return new FindingsPage(phase, 0, 0, List.of(), 0, List.of(), null);
        }
        List<Row> rows = new ArrayList<>();
        for (ReviewFindings.Finding x : f.findings) {
            rows.add(row(x, s.knowledge != null));
        }
        rows.sort(Comparator.comparing((Row r) -> !(r.open() && r.blocking())).thenComparing(r -> !r.open()));
        ReviewFindings.Round last = f.lastRound();
        List<Given> given = new ArrayList<>();
        if (last != null) {
            if (last.base != null && last.head != null) {
                given.add(new Given("The phase's changes", shortHash(last.base) + " to " + shortHash(last.head), true));
            }
            given.add(new Given("plan.md", "The tasks of the phase and what each covers", false));
            given.add(new Given("clarifications.md", "The requirements, deviations and assumptions", false));
            FeatureState.ReviewKnowledge k = s.knowledge == null ? null : s.knowledge.reviews.get(phase);
            if (k != null) {
                for (FeatureState.BriefSkill b : k.skills) {
                    given.add(new Given(b.id, "Team knowledge" + (b.source == null ? "" : ", from " + b.source), false));
                }
            }
        }
        return new FindingsPage(phase, f.rounds.size(), last == null ? 0 : last.n, List.copyOf(rows),
                (int) rows.stream().filter(r -> r.open() && r.blocking()).count(), List.copyOf(given), null);
    }

    /** @param knowledge true when the feature has team knowledge: only then does a cited rule name one that can be waived */
    private static Row row(ReviewFindings.Finding x, boolean knowledge) {
        String proof = null;
        String against = null;
        String where = null;
        if (x.proof != null) {
            if (ReviewFindings.PROOF_TEST.equals(x.proof.kind)) {
                proof = "Test run " + x.proof.testRun + " failed" + (x.proof.selector == null ? "" : ": " + x.proof.selector);
            } else {
                proof = "A file and line, against a named requirement";
            }
            against = x.proof.against;
            where = x.proof.file == null ? null : x.proof.file + (x.proof.line == null ? "" : ":" + x.proof.line);
        }
        Matcher m = RULE.matcher(x.rule == null ? "" : x.rule.strip());
        boolean cites = m.matches() && knowledge;
        ReviewFindings.Event e = x.history.isEmpty() ? null : x.history.get(x.history.size() - 1);
        return new Row(x.id, x.round, x.isBlocking(), x.isOpen(), x.title, x.detail,
                x.task == null || x.task.isBlank() ? null : x.task, proof,
                x.proof != null && ReviewFindings.PROOF_TEST.equals(x.proof.kind) ? x.proof.testRun : null, against, where, cites ? m.group(1) : null,
                cites ? m.group(2) : null, e == null || e.note == null || e.note.isBlank() ? null : e.note);
    }

    public static String shortHash(String hash) {
        return hash == null ? "" : hash.length() > 7 ? hash.substring(0, 7) : hash;
    }

    /** "2 findings: 1 blocking, 1 not blocking", of all rounds. */
    public String summary() {
        long blocking = findings.stream().filter(Row::blocking).count();
        return findings.size() + (findings.size() == 1 ? " finding: " : " findings: ") + blocking + " blocking, "
                + (findings.size() - blocking) + " not blocking";
    }
}
