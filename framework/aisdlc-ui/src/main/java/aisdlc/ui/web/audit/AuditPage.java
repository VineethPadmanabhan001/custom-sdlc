package aisdlc.ui.web.audit;

import aisdlc.engine.Stages;
import aisdlc.ui.web.stages.StageTexts;
import aisdlc.ui.web.stages.Times;
import aisdlc.ui.web.trail.Trail;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * The Audit trail's model (UI redesign plan, step 6): the feature's whole trail, filtered by who did it, what kind of thing
 * it is and the stage. Pure: the same entries and filters give the same page and the same export.
 *
 * @param base    the feature's address
 * @param who     the filter, or null
 * @param show    the filter, or null
 * @param stage   the filter, or null
 * @param all     true when the tool's own housekeeping is shown too
 * @param entries what is shown, oldest first
 * @param total   how many entries the trail has
 * @param hidden  how many entries of the tool's housekeeping the filters would show but {@code all} leaves out
 * @param whos    the "who" chips
 * @param shows   the "show" chips
 * @param stages  the stages that have an entry
 */
public record AuditPage(String base, Trail.Who who, Trail.Kind show, Integer stage, boolean all, List<Trail.Entry> entries,
                        int total, int hidden, List<Chip> whos, List<Chip> shows, List<Option> stages) {

    /** A filter link. */
    public record Chip(String text, String href, boolean current) {
    }

    /** A stage to choose; its number as text. */
    public record Option(String value, String text, boolean selected) {
    }

    /** Unknown filter words are read as no filter: an address typed by hand never fails. */
    static AuditPage of(String base, List<Trail.Entry> trail, String who, String show, String stage, String all) {
        Trail.Who w = who(who);
        Trail.Kind k = show(show);
        Integer s = stage(stage);
        boolean every = "yes".equals(all);
        List<Trail.Entry> shown = new ArrayList<>();
        int hidden = 0;
        TreeSet<Integer> known = new TreeSet<>();
        int[] counts = new int[Trail.Kind.values().length];
        for (Trail.Entry e : trail) {
            known.add(e.stage());
            boolean here = (s == null || s == e.stage()) && (w == null || w == e.who());
            if (here && !e.minor()) {
                counts[e.kind().ordinal()]++;
            }
            if (here && (k == null || k == e.kind())) {
                if (e.minor() && !every) {
                    hidden++;
                } else {
                    shown.add(e);
                }
            }
        }
        List<Chip> whos = new ArrayList<>();
        whos.add(new Chip("Everyone", address(base + "/audit", null, k, s, every), w == null));
        whos.add(new Chip("You", address(base + "/audit", Trail.Who.YOU, k, s, every), w == Trail.Who.YOU));
        whos.add(new Chip("Agents", address(base + "/audit", Trail.Who.AGENT, k, s, every), w == Trail.Who.AGENT));
        whos.add(new Chip("Tool", address(base + "/audit", Trail.Who.TOOL, k, s, every), w == Trail.Who.TOOL));
        List<Chip> shows = new ArrayList<>();
        shows.add(new Chip("All", address(base + "/audit", w, null, s, every), k == null));
        for (Trail.Kind x : List.of(Trail.Kind.DECISION, Trail.Kind.APPROVAL, Trail.Kind.AGENT_RUN, Trail.Kind.CHECK)) {
            shows.add(new Chip(name(x) + " " + counts[x.ordinal()], address(base + "/audit", w, x, s, every), k == x));
        }
        List<Option> stages = new ArrayList<>();
        for (int x : known) {
            stages.add(new Option(String.valueOf(x), stageName(x), s != null && s == x));
        }
        return new AuditPage(base, w, k, s, every, List.copyOf(shown), trail.size(), hidden, List.copyOf(whos),
                List.copyOf(shows), List.copyOf(stages));
    }

    private static String stageName(int stage) {
        return stage < 1 ? "Start" : stage >= Stages.COMPLETE ? "After completion" : stage + " " + StageTexts.name(stage);
    }

    static String name(Trail.Kind k) {
        return switch (k) {
            case DECISION -> "Decisions and overrides";
            case APPROVAL -> "Approvals";
            case AGENT_RUN -> "Agent runs";
            case CHECK -> "Checks";
            case OTHER -> "Other";
        };
    }

    // ---- the filters in the address ----

    private static String address(String path, Trail.Who who, Trail.Kind show, Integer stage, boolean all) {
        List<String> q = new ArrayList<>();
        if (who != null) {
            q.add("who=" + word(who));
        }
        if (show != null) {
            q.add("show=" + word(show));
        }
        if (stage != null) {
            q.add("stage=" + stage);
        }
        if (all) {
            q.add("all=yes");
        }
        return q.isEmpty() ? path : path + "?" + String.join("&", q);
    }

    /** {@code agent-run}: a filter's word in an address. */
    public static String word(Enum<?> x) {
        return x == null ? null : x.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static Trail.Who who(String s) {
        for (Trail.Who w : Trail.Who.values()) {
            if (word(w).equals(s)) {
                return w;
            }
        }
        return null;
    }

    private static Trail.Kind show(String s) {
        for (Trail.Kind k : Trail.Kind.values()) {
            if (word(k).equals(s)) {
                return k;
            }
        }
        return null;
    }

    private static Integer stage(String s) {
        return s != null && s.matches("\\d{1,2}") ? Integer.valueOf(s) : null;
    }

    /** The export of what this page shows. */
    public String exportHref() {
        return address(base + "/audit/export", who, show, stage, all);
    }

    /** The same page with the tool's housekeeping. */
    public String everythingHref() {
        return address(base + "/audit", who, show, stage, true);
    }

    /** The same page without it. */
    public String plainHref() {
        return address(base + "/audit", who, show, stage, false);
    }

    // ---- the export ----

    /** The page as a Markdown file. Every text in it is someone's input, so each is escaped for a table's cell. */
    String markdown(String feature, Times when, String now) {
        StringBuilder b = new StringBuilder();
        b.append("# Audit trail of ").append(cell(feature)).append("\n\n");
        b.append("Exported on ").append(cell(when.at(now))).append(", from the feature's own records on this machine. Approvals given "
                + "in a terminal are not in them: Copilot asks there itself.\n\n");
        List<String> filters = new ArrayList<>();
        if (who != null) {
            filters.add("who: " + word(who));
        }
        if (show != null) {
            filters.add("only: " + name(show).toLowerCase(Locale.ROOT));
        }
        if (stage != null) {
            filters.add("stage: " + stageName(stage));
        }
        b.append(entries.size()).append(" of ").append(total).append(" entries")
                .append(filters.isEmpty() ? "" : " (" + cell(String.join("; ", filters)) + ")").append(".");
        if (hidden > 0) {
            b.append(' ').append(hidden).append(hidden == 1 ? " entry" : " entries").append(" of the tool's own housekeeping left out.");
        }
        b.append("\n\n| When | Stage | Who | What happened | Based on, and proof |\n|---|---|---|---|---|\n");
        for (Trail.Entry e : entries) {
            b.append("| ").append(cell(when.at(e.at()))).append(" | ").append(cell(e.where())).append(" | ").append(cell(e.actor()))
                    .append(" | ").append(e.mark() == null ? "" : "**" + cell(e.mark()) + ":** ").append(cell(e.text()))
                    .append(" | ").append(cell(e.proof())).append(" |\n");
        }
        return b.toString();
    }

    /** A text inside a table's cell: no line break, and no character that Markdown or HTML reads. */
    static String cell(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        for (char c : text.strip().replaceAll("\\s*[\\r\\n\\u0085\\u2028\\u2029]+\\s*", " / ").toCharArray()) {
            if (c == '<') {
                b.append("&lt;");
            } else if (c == '>') {
                b.append("&gt;");
            } else if (c == '&') {
                b.append("&amp;");
            } else if ("\\`*_{}[]|#!~".indexOf(c) >= 0) {
                b.append('\\').append(c);
            } else if (!Character.isISOControl(c)) {
                b.append(c);
            }
        }
        return b.toString();
    }
}
