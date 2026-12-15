package aisdlc.ui.web.stages;

import aisdlc.core.FeatureState;
import aisdlc.engine.Stages;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * When each stage opened and closed, replayed from the state's {@code history} (UI redesign plan, step 4, gap G3):
 * {@code state.advance} names the stage it left but not the one it entered, so the next one is worked out with the engine's
 * own rule (one further; from 10 to the next phase's 8, or to 11). Pure. A history that {@code state rebuild} cut short
 * gives only what is left of it.
 */
public final class StageVisits {

    /** How a stage was left. */
    public enum Left { WENT_ON, OVERRIDDEN, SKIPPED, OPEN }

    /**
     * One visit of a stage.
     *
     * @param stage    the engine's number
     * @param phase    {@code P1} on a phase stage, else null
     * @param openedAt when it opened, or null when the history does not say
     * @param closedAt when it was left, or null while it is open
     * @param left     how it was left
     */
    public record Visit(int stage, String phase, String openedAt, String closedAt, Left left) {
    }

    private StageVisits() {
    }

    /** Every visit in order; the last one is open unless the feature is complete. */
    public static List<Visit> of(FeatureState s) {
        List<Visit> out = new ArrayList<>();
        int stage = s.rebuiltAt == null ? 0 : -1; // after a rebuild the first stage seen is the one the first event names
        int phase = 0;
        String opened = s.rebuiltAt == null ? s.createdAt : null;
        int last = FeatureState.MODE_UNDERSTAND.equals(s.mode) ? Stages.LAST_UNDERSTAND : Stages.LAST;
        int phases = Math.max(1, s.phases.size());
        for (FeatureState.HistoryEntry h : s.history) {
            Map<String, Object> d = h.detail == null ? Map.of() : h.detail;
            int from;
            Left left;
            if ("state.advance".equals(h.event)) {
                from = number(d.get("from"));
                left = Boolean.TRUE.equals(d.get("overridden")) ? Left.OVERRIDDEN : Left.WENT_ON;
            } else if ("state.skip".equals(h.event) && (stage < 0 || number(d.get("stage")) == stage)) {
                from = number(d.get("stage"));
                left = Left.SKIPPED;
            } else if ("stage.skipped".equals(h.event)) {
                from = number(d.get("stage"));
                left = Left.SKIPPED;
            } else {
                continue;
            }
            if (from < 0) {
                continue;
            }
            int p = phaseNumber(d.get("phase"));
            if (p > 0) {
                phase = p;
            } else if (Stages.isPhaseStage(from) && phase == 0) {
                phase = 1;
            }
            out.add(new Visit(from, phaseOf(from, phase), from == stage ? opened : null, h.at, left));
            if (from == Stages.PHASE_LAST && phase < phases) {
                stage = Stages.PHASE_FIRST;
                phase++;
            } else {
                stage = from + 1;
                if (stage == Stages.PHASE_FIRST && phase == 0) {
                    phase = 1;
                }
            }
            opened = h.at;
        }
        if (s.stage <= last && (stage < 0 || stage == s.stage)) {
            out.add(new Visit(s.stage, phaseOf(s.stage, Math.max(1, s.phase)), stage < 0 ? null : opened, null, Left.OPEN));
        }
        return out;
    }

    /** The last visit of a stage (of a phase, for a phase stage), or null. */
    public static Visit of(FeatureState s, int stage, String phase) {
        Visit found = null;
        for (Visit v : of(s)) {
            if (v.stage() == stage && (v.phase() == null || phase == null || v.phase().equals(phase))) {
                found = v;
            }
        }
        return found;
    }

    private static String phaseOf(int stage, int phase) {
        return Stages.isPhaseStage(stage) ? "P" + Math.max(1, phase) : null;
    }

    static int number(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return o == null ? -1 : Integer.parseInt(o.toString().strip());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** {@code P2} gives 2; anything else 0. */
    static int phaseNumber(Object o) {
        String p = o == null ? "" : o.toString();
        return p.matches("P\\d{1,4}") ? Integer.parseInt(p.substring(1)) : 0;
    }
}
