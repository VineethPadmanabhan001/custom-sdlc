package aisdlc.watch;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * The text form of {@code aisdlc watch}: one ASCII line per item, {@code HH:mm:ss} in local time, the agent's label
 * padded to {@link #LABEL_WIDTH}, then what happened. Also the {@code --list} table.
 */
public final class TextRenderer {

    /** Labels are padded to this width; a longer label is printed whole. */
    public static final int LABEL_WIDTH = 14;

    private final DateTimeFormatter clockFormat;
    private final boolean verbose;

    public TextRenderer(ZoneId zone, boolean verbose) {
        this.clockFormat = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(zone);
        this.verbose = verbose;
    }

    /**
     * True when the item is shown: a tool's successful completion and a usage line only with {@code --verbose}; a
     * tool's partial output never (the UI shows it; a terminal does not).
     */
    public boolean shows(Item item) {
        return switch (item.kind()) {
            case TOOL_DONE, USAGE -> verbose;
            case OUTPUT -> false;
            default -> true;
        };
    }

    /** The whole line: time, label, text. */
    public String line(Item item) {
        String time = item.time() == null ? "--:--:--" : clockFormat.format(item.time());
        String label = item.agentLabel();
        StringBuilder b = new StringBuilder(time).append("  ").append(label);
        for (int i = label.length(); i < LABEL_WIDTH; i++) {
            b.append(' ');
        }
        b.append(' ').append(text(item));
        return ascii(b.toString());
    }

    /** What happened, without time and label. */
    public String text(Item item) {
        String label = item.agentLabel();
        String took = item.durationMillis() == null ? "" : Summaries.duration(Duration.ofMillis(item.durationMillis()));
        return switch (item.kind()) {
            case AGENT_STARTED -> ">> " + label + " started" + (blank(item.detail()) ? "" : " (" + item.detail() + ")");
            case AGENT_FINISHED -> "<< " + label + " finished" + (blank(item.detail()) ? "" : ": " + item.detail());
            case AGENT_FAILED -> "!! " + label + " failed: " + item.detail();
            case TOOL -> (Boolean.FALSE.equals(item.ok()) ? "DENIED " : "") + item.tool()
                    + (blank(item.summary()) ? "" : "  " + item.summary());
            case TOOL_DONE -> "done " + item.tool() + (took.isEmpty() ? "" : " (" + took + ")")
                    + (blank(item.detail()) ? "" : ": " + item.detail());
            case TOOL_FAILED -> "FAILED " + item.tool() + (verbose && !took.isEmpty() ? " (" + took + ")" : "")
                    + ": " + item.detail();
            case MESSAGE -> "says: " + item.summary();
            case PROMPT -> "you: " + item.summary();
            case PERMISSION -> "waiting for your approval: " + item.summary();
            case PERMISSION_DONE -> "approval: " + item.detail();
            case SESSION_ERROR -> "!! error: " + item.detail();
            case SESSION_ABORTED -> "-- aborted" + (blank(item.detail()) ? "" : ": " + item.detail());
            case SESSION_ENDED -> "-- session ended";
            case BUILD -> item.summary();
            case OUTPUT -> item.summary();
            case USAGE -> "usage: " + item.summary() + (blank(item.detail()) ? "" : " (" + item.detail() + ")");
        };
    }

    /**
     * The {@code --list} table: label, qualified name, model, state, tool calls, started, time taken.
     *
     * @param until the end of a running agent's time taken (now while the session is live, else its last event)
     */
    public List<String> table(List<Agent> agents, Instant until) {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"AGENT", "NAME", "MODEL", "STATE", "TOOLS", "STARTED", "TIME"});
        for (Agent a : agents) {
            Duration took = a.elapsed(until);
            rows.add(new String[] {
                a.label(),
                a.isMain() ? "-" : orDash(a.name() != null ? a.name() : a.displayName()),
                orDash(a.model()),
                a.state().word(),
                String.valueOf(a.toolCalls()),
                a.startedAt() == null ? "-" : clockFormat.format(a.startedAt()),
                took == null ? "-" : Summaries.duration(took)});
        }
        int[] width = new int[rows.get(0).length];
        for (String[] r : rows) {
            for (int i = 0; i < r.length; i++) {
                width[i] = Math.max(width[i], r[i].length());
            }
        }
        List<String> out = new ArrayList<>();
        for (String[] r : rows) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < r.length; i++) {
                b.append(r[i]);
                if (i < r.length - 1) {
                    b.append(" ".repeat(width[i] - r[i].length() + 2));
                }
            }
            out.add(ascii(b.toString()));
        }
        return out;
    }

    /** Characters outside printable ASCII become {@code ?}; tabs and line breaks become spaces. */
    public static String ascii(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\t' || c == '\n' || c == '\r') {
                b.append(' ');
            } else if (c < 0x20 || c > 0x7E) {
                if (Character.isHighSurrogate(c) && i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1))) {
                    i++;
                }
                b.append('?');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String orDash(String s) {
        return blank(s) ? "-" : s;
    }
}
