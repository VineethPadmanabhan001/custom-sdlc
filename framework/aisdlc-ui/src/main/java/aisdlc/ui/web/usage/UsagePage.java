package aisdlc.ui.web.usage;

import aisdlc.core.FeatureState;
import aisdlc.engine.Stages;
import aisdlc.runner.UsageLine;
import aisdlc.ui.web.stages.StageTexts;
import aisdlc.ui.web.stages.Times;
import aisdlc.ui.web.trail.Trail;
import aisdlc.watch.Agent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The Usage and cost tab (slice 1c, section 9.10; UI redesign plan, step 7): what the feature's agent runs used, by stage;
 * the most expensive runs and why each ran; every run with all its figures; and what made runs repeat. AI credits and tokens
 * only: Copilot bills those since 2026-06-01. A pure function of the usage lines, the trail and the state.
 *
 * @param total    the sums over every run
 * @param models   {@code 8 on claude-opus-5, 4 on claude-sonnet-5.5}
 * @param silent   how many runs the engine gave no credits for
 * @param stages   one row for each stage, and for each phase of the phase stages
 * @param top      the most expensive runs, at most {@value #TOP}
 * @param byTokens true when no run has credits, so the most expensive are those with the most tokens
 * @param runs     every run
 * @param repeats  what made runs repeat
 * @param overBrief how many briefs were over the team's limit
 */
public record UsagePage(Totals total, String models, int silent, List<StageRow> stages, List<Run> top, boolean byTokens,
                        List<Run> runs, List<Repeat> repeats, long overBrief) {

    static final int TOP = 5;

    /** Sums of the token fields, the AI credits and the time over some runs; {@code credits} null when none was reported (B-21). */
    public record Totals(int steps, long input, long output, long cacheRead, long cacheWrite, long reasoning, Double credits,
                         long durationMs) {

        static final Totals ZERO = new Totals(0, 0, 0, 0, 0, 0, null, 0);

        Totals plus(UsageLine l) {
            Double c = l.aiCredits() == null ? credits : Double.valueOf((credits == null ? 0.0 : credits) + l.aiCredits());
            return new Totals(steps + 1, input + l.inputTokens(), output + l.outputTokens(), cacheRead + l.cacheReadTokens(),
                    cacheWrite + l.cacheWriteTokens(), reasoning + l.reasoningTokens(), c, durationMs + l.durationMs());
        }
    }

    /** A stage's sums. {@code brief} is its largest brief in characters, or null when none was measured. */
    public record StageRow(String id, String name, String href, String agents, int runs, Long brief, Totals totals) {
    }

    /** One run: a turn of an agent step. {@code href} opens it step by step. */
    public record Run(String name, String where, String why, String href, UsageLine line) {

        public String model() {
            return line.model() == null ? "not reported" : line.model();
        }
    }

    /** A count, and what it is made of. */
    public record Repeat(String what, String text) {
    }

    public boolean empty() {
        return runs.isEmpty();
    }

    static UsagePage of(String base, FeatureState s, List<UsageLine> lines, List<Trail.Entry> trail, String escalationAgent) {
        Map<String, Trail.Entry> entries = new LinkedHashMap<>();
        Map<String, String> why = new LinkedHashMap<>();
        List<Trail.Entry> before = new ArrayList<>();
        int sentBack = 0;
        Set<String> sentDocs = new LinkedHashSet<>();
        for (Trail.Entry e : trail) {
            if (e.kind() == Trail.Kind.AGENT_RUN && e.step() != null) {
                entries.put(e.step(), e);
                String w = why(e, before, s, escalationAgent);
                why.put(e.step(), w);
                if (w.startsWith("Your comments on")) {
                    sentBack++;
                    sentDocs.add(e.stage() == 5 ? "the record" : "the plan");
                }
            }
            before.add(e);
        }

        Totals total = Totals.ZERO;
        Map<String, Integer> models = new LinkedHashMap<>();
        Map<String, List<UsageLine>> groups = new LinkedHashMap<>();
        List<Run> runs = new ArrayList<>();
        int silent = 0;
        for (UsageLine l : lines) {
            total = total.plus(l);
            silent += l.aiCredits() == null ? 1 : 0;
            models.merge(l.model() == null ? "a model that was not reported" : l.model(), 1, Integer::sum);
            Trail.Entry e = entries.get(l.step());
            String phase = e != null ? e.phase() : l.work() != null && l.work().matches("P\\d{1,4}-.*")
                    && Stages.isPhaseStage(l.stage()) ? l.work().replaceFirst("-.*$", "") : null;
            groups.computeIfAbsent(String.format(Locale.ROOT, "%02d|%s", l.stage(), phase == null ? "" : phase),
                    k -> new ArrayList<>()).add(l);
            String name = e == null ? capital(Agent.shortName(l.agent())) + " run" : e.text().replaceFirst(":.*$", "");
            runs.add(new Run(name, stageName(l.stage()) + (phase == null ? "" : ", phase " + phase.substring(1)), why.getOrDefault(
                    l.step(), ""), e == null ? null : base + "/runs/" + l.step(), l));
        }

        Map<String, Long> briefs = new LinkedHashMap<>();
        long over = 0;
        for (FeatureState.HistoryEntry h : s.history) {
            if ("step.issued".equals(h.event) && h.detail != null && h.detail.get("briefChars") instanceof Number n) {
                Trail.Entry e = entries.get(String.valueOf(h.detail.get("id")));
                if (e != null) {
                    briefs.merge(String.format(Locale.ROOT, "%02d|%s", e.stage(), e.phase() == null ? "" : e.phase()), n.longValue(),
                            Math::max);
                }
            }
            over += "brief.large".equals(h.event) ? 1 : 0;
        }
        List<StageRow> stages = new ArrayList<>();
        groups.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator.comparingInt((String k) -> Integer.parseInt(
                k.substring(0, 2))).thenComparing(k -> k.substring(3), Comparator.comparingInt(String::length)
                .thenComparing(Comparator.naturalOrder())))).forEach(g -> {
                    Totals t = Totals.ZERO;
                    Set<String> who = new LinkedHashSet<>();
                    for (UsageLine l : g.getValue()) {
                        t = t.plus(l);
                        who.add(capital(Agent.shortName(l.agent())) + (l.model() == null ? "" : ", " + l.model()));
                    }
                    int stage = Integer.parseInt(g.getKey().substring(0, 2));
                    String phase = g.getKey().substring(3);
                    boolean page = stage >= 1 && stage <= Stages.LAST;
                    stages.add(new StageRow("stage-" + stage + (phase.isEmpty() ? "" : "-" + phase), stageName(stage)
                            + (phase.isEmpty() ? "" : ", phase " + phase.substring(1)), !page ? null : base + "/stages/" + stage
                            + (phase.isEmpty() ? "" : "?phase=" + phase), String.join("; ", who), t.steps(), briefs.get(g.getKey()), t));
                });

        boolean byTokens = total.credits() == null;
        List<Run> top = runs.stream().sorted(Comparator.comparingDouble((Run r) -> byTokens ? r.line().inputTokens()
                + r.line().outputTokens() : r.line().aiCredits() == null ? 0 : r.line().aiCredits()).reversed()).limit(TOP).toList();
        return new UsagePage(total, models(models), silent, List.copyOf(stages), top, byTokens, List.copyOf(runs),
                repeats(s, escalationAgent, sentBack, sentDocs), over);
    }

    private static String models(Map<String, Integer> models) {
        List<String> out = new ArrayList<>();
        models.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(m -> out.add(models.size() == 1 ? "all on " + m.getKey() : m.getValue() + " on " + m.getKey()));
        return String.join(", ", out);
    }

    // ---- why a run ran ----

    /** Why an agent ran, from what the records show came before it. */
    static String why(Trail.Entry e, List<Trail.Entry> before, FeatureState s, String escalationAgent) {
        if (e.text().contains("late answer")) {
            return "An answer came after the record was locked";
        }
        if (e.text().contains("revised the plan")) {
            return "A revision of the locked plan";
        }
        for (FeatureState.Work w : s.work.values()) {
            for (FeatureState.Attempt a : w.attempts) {
                if (e.step().equals(a.step)) {
                    return attempt(w, a, escalationAgent);
                }
            }
        }
        List<Trail.Entry> same = before.stream().filter(x -> x.kind() == Trail.Kind.AGENT_RUN && x.stage() == e.stage()
                && x.actor().equals(e.actor()) && java.util.Objects.equals(x.phase(), e.phase())
                && !x.text().contains("late answer")).toList();
        boolean first = same.isEmpty();
        boolean comments = !first && before.subList(before.indexOf(same.get(same.size() - 1)), before.size()).stream()
                .anyMatch(x -> x.text().startsWith("Commented on "));
        return switch (e.stage()) {
            case 4 -> first ? "First read of the inputs" : "Another round, after the answers";
            case 5 -> first ? "Wrote the record from the answers" : comments ? "Your comments on the record"
                    : "The record had to be written again";
            case 6 -> first ? "First plan from the record" : comments ? "Your comments on the plan"
                    : "The plan had to be written again";
            case 9 -> "Round " + (same.size() + 1) + " of the code review";
            case 12 -> "The records held something to learn from";
            default -> "";
        };
    }

    private static String attempt(FeatureState.Work w, FeatureState.Attempt a, String escalationAgent) {
        if ("review-fix".equals(w.kind)) {
            return "Fixes that the code review asked for";
        }
        if ("phase-fix".equals(w.kind)) {
            return "Fixes for pull request comments";
        }
        long failed = w.attempts.stream().filter(x -> x.n < a.n && x.counted && !"green".equals(x.result)).count();
        if (failed == 0) {
            return a.n == 1 ? "First attempt on the task" : "The attempt before it was cut off";
        }
        String after = " after " + failed + (failed == 1 ? " failed attempt" : " failed attempts") + " on the task";
        return escalationAgent != null && escalationAgent.equals(a.agent) ? "The second builder agent," + after : "Again," + after;
    }

    // ---- what made runs repeat ----

    private static List<Repeat> repeats(FeatureState s, String escalationAgent, int sentBack, Set<String> sentDocs) {
        Map<String, Integer> failed = new LinkedHashMap<>();
        int moves = 0;
        s.work.forEach((id, w) -> w.attempts.stream().filter(a -> a.counted && a.result != null && !"green".equals(a.result))
                .forEach(a -> failed.merge(id, 1, Integer::sum)));
        for (FeatureState.Work w : s.work.values()) {
            moves += escalationAgent != null && w.attempts.stream().anyMatch(a -> escalationAgent.equals(a.agent)) ? 1 : 0;
        }
        int fails = failed.values().stream().mapToInt(Integer::intValue).sum();
        int extra = 0;
        int rounds = 0;
        for (FeatureState.Phase p : s.phases) {
            int r = p.review == null ? 0 : p.review.rounds;
            rounds += r;
            extra += Math.max(0, r - 1);
        }
        return List.of(
                new Repeat("Failed build attempts", fails == 0 ? "None" : fails + ", on " + String.join(", ", failed.keySet())),
                new Repeat("Moves to the second builder agent", moves == 0 ? "None" : String.valueOf(moves)),
                new Repeat("Documents sent back by you", sentBack == 0 ? "None" : sentBack + ": " + String.join(" and ", sentDocs)),
                new Repeat("Code review rounds", rounds == 0 ? "None yet" : rounds + ", " + (extra == 0 ? "one for each phase" : extra
                        + " more than one for each phase")));
    }

    // ---- words ----

    /** {@code 771,700}. */
    public static String n(long x) {
        return String.format(Locale.ROOT, "%,d", x);
    }

    /** {@code 57 min 45 s}. */
    public static String took(long ms) {
        return Times.local().took(ms);
    }

    /** {@code 375}, {@code 3.2}, or {@code not reported}. */
    public static String credits(Double c) {
        return c == null ? "not reported" : c >= 100 ? n(Math.round(c)) : String.format(Locale.ROOT, "%.1f", c);
    }

    /** {@code USD 3.75}: one AI credit is USD 0.01. */
    public static String usd(Double c) {
        return c == null ? "" : String.format(Locale.ROOT, "USD %,.2f", c / 100);
    }

    private static String stageName(int stage) {
        return stage < 1 ? "Start" : stage > Stages.LAST ? "After completion" : stage + " " + StageTexts.name(stage);
    }

    private static String capital(String x) {
        return x == null || x.isEmpty() ? "Agent" : Character.toUpperCase(x.charAt(0)) + x.substring(1);
    }
}
