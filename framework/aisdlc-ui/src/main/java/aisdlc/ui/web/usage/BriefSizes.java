package aisdlc.ui.web.usage;

import aisdlc.core.FeatureState;
import aisdlc.ui.web.timeline.TimelineModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The size of the briefs handed to agents, per stage (slice 2, DD-31 rule 4): from each agent step's {@code step.issued}
 * record ({@code briefChars}) and the {@code brief.large} warnings. Steps issued before slice 2 carry no size.
 */
public record BriefSizes(List<Row> rows) {

    /** One stage: how many briefs, their characters in all, the largest, and how many were over the limit. */
    public record Row(int stage, String name, long briefs, long totalChars, long largest, long overLimit) {
    }

    public boolean empty() {
        return rows.isEmpty();
    }

    public static BriefSizes of(FeatureState s) {
        Map<Integer, long[]> by = new TreeMap<>();
        for (FeatureState.HistoryEntry h : s.history) {
            if (h.detail == null) {
                continue;
            }
            if ("step.issued".equals(h.event) && h.detail.get("briefChars") instanceof Number n) {
                long[] a = by.computeIfAbsent(stage(h), k -> new long[4]);
                a[0]++;
                a[1] += n.longValue();
                a[2] = Math.max(a[2], n.longValue());
            }
        }
        for (FeatureState.HistoryEntry h : s.history) {
            if ("brief.large".equals(h.event) && h.detail != null && h.detail.get("id") != null) {
                Object id = h.detail.get("id");
                for (FeatureState.HistoryEntry i : s.history) {
                    if ("step.issued".equals(i.event) && i.detail != null && id.equals(i.detail.get("id"))) {
                        long[] a = by.get(stage(i));
                        if (a != null) {
                            a[3]++;
                        }
                        break;
                    }
                }
            }
        }
        List<Row> rows = new ArrayList<>();
        by.forEach((stage, a) -> rows.add(new Row(stage, TimelineModel.stageName(stage), a[0], a[1], a[2], a[3])));
        return new BriefSizes(rows);
    }

    private static int stage(FeatureState.HistoryEntry h) {
        return h.detail.get("stage") instanceof Number st ? st.intValue() : -1;
    }
}
