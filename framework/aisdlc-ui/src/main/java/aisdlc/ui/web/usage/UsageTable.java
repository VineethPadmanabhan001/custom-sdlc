package aisdlc.ui.web.usage;

import aisdlc.engine.Stages;
import aisdlc.runner.UsageLine;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The usage page's numbers (slice 1c, section 9.10): the lines of {@code usage.jsonl} (section 11) grouped by stage, with
 * the totals of each stage and of the feature. A pure function of the lines, so a test can sum fixture lines.
 */
public final class UsageTable {

    /** Sums of the token fields, the cost and the time, over some lines. */
    public record Totals(int steps, long input, long output, long cacheRead, long cacheWrite, long reasoning, double cost,
                         long durationMs) {

        static final Totals ZERO = new Totals(0, 0, 0, 0, 0, 0, 0.0, 0);

        Totals plus(UsageLine l) {
            return new Totals(steps + 1, input + l.inputTokens(), output + l.outputTokens(),
                    cacheRead + l.cacheReadTokens(), cacheWrite + l.cacheWriteTokens(),
                    reasoning + l.reasoningTokens(), cost + l.cost(), durationMs + l.durationMs());
        }

        public String costText() {
            return UsageTable.cost(cost);
        }

        public String time() {
            return UsageTable.time(durationMs);
        }
    }

    /** One agent step as the page shows it: the line, and its cost and time as text. */
    public record Row(UsageLine line, String cost, String time) {
    }

    /** One stage: its steps (one per usage line, oldest first) and its totals. */
    public record StageGroup(int stage, String name, List<Row> rows, Totals totals) {
    }

    private final List<StageGroup> stages;
    private final Totals total;

    private UsageTable(List<StageGroup> stages, Totals total) {
        this.stages = stages;
        this.total = total;
    }

    /** Groups the lines by stage (in stage order) and sums them. */
    public static UsageTable of(List<UsageLine> lines) {
        Map<Integer, List<UsageLine>> by = new TreeMap<>();
        Totals all = Totals.ZERO;
        for (UsageLine l : lines) {
            by.computeIfAbsent(l.stage(), k -> new ArrayList<>()).add(l);
            all = all.plus(l);
        }
        List<StageGroup> groups = new ArrayList<>();
        by.forEach((stage, ls) -> {
            Totals t = Totals.ZERO;
            List<Row> rows = new ArrayList<>();
            for (UsageLine l : ls) {
                t = t.plus(l);
                rows.add(new Row(l, cost(l.cost()), time(l.durationMs())));
            }
            groups.add(new StageGroup(stage, Stages.name(stage), List.copyOf(rows), t));
        });
        return new UsageTable(List.copyOf(groups), all);
    }

    public List<StageGroup> stages() {
        return stages;
    }

    /** The feature's totals over every stage. */
    public Totals total() {
        return total;
    }

    public boolean empty() {
        return stages.isEmpty();
    }

    /** The cost Copilot reports, as it is: up to four decimals, no trailing zeros, at least one. */
    public static String cost(double cost) {
        DecimalFormat f = new DecimalFormat("0.0###", DecimalFormatSymbols.getInstance(Locale.ROOT));
        return f.format(cost);
    }

    /** {@code 1h 02m 03s}, {@code 4m 05s} or {@code 6s}; {@code 0s} for none. */
    public static String time(long ms) {
        long s = Math.max(0, ms) / 1000;
        long h = s / 3600;
        long m = s % 3600 / 60;
        long sec = s % 60;
        if (h > 0) {
            return String.format(Locale.ROOT, "%dh %02dm %02ds", h, m, sec);
        }
        if (m > 0) {
            return String.format(Locale.ROOT, "%dm %02ds", m, sec);
        }
        return sec + "s";
    }
}
