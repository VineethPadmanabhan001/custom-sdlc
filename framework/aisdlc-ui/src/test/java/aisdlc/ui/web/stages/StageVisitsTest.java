package aisdlc.ui.web.stages;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.ui.web.stages.StageVisits.Left;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** When each stage opened and closed, replayed from the history (UI redesign, gap G3), and times in words. */
class StageVisitsTest {

    private static FeatureState state() {
        FeatureState s = new FeatureState();
        s.createdAt = "2026-12-12T10:00:00Z";
        return s;
    }

    private static void record(FeatureState s, String at, String event, Object... kv) {
        Map<String, Object> d = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            d.put((String) kv[i], kv[i + 1]);
        }
        s.history.add(new FeatureState.HistoryEntry(at, event, d));
    }

    private static String line(StageVisits.Visit v) {
        return v.stage() + (v.phase() == null ? "" : "/" + v.phase()) + " " + v.openedAt() + " " + v.closedAt() + " " + v.left();
    }

    @Test
    void stagesOpenWhenTheOneBeforeCloses() {
        FeatureState s = state();
        record(s, "T1", "state.advance", "from", 0, "overridden", false);
        record(s, "T2", "state.advance", "from", 1, "overridden", true);
        record(s, "T3", "state.skip", "stage", 2, "reason", "no contract");
        record(s, "T3", "stage.skipped", "stage", 3);
        record(s, "T4", "questions.exported");
        s.stage = 4;
        assertThat(StageVisits.of(s)).extracting(StageVisitsTest::line).containsExactly(
                "0 2026-12-12T10:00:00Z T1 WENT_ON", "1 T1 T2 OVERRIDDEN", "2 T2 T3 SKIPPED", "3 T3 T3 SKIPPED",
                "4 T3 null OPEN");
        assertThat(StageVisits.of(s, 1, null).left()).isEqualTo(Left.OVERRIDDEN);
        assertThat(StageVisits.of(s, 9, "P1")).isNull();
    }

    @Test
    void aSkipAheadOfTheStageMovesNothingUntilItIsReached() {
        FeatureState s = state();
        record(s, "T1", "state.skip", "stage", 3, "reason", "later");
        record(s, "T2", "state.advance", "from", 0);
        s.stage = 1;
        assertThat(StageVisits.of(s)).extracting(StageVisitsTest::line).containsExactly(
                "0 2026-12-12T10:00:00Z T2 WENT_ON", "1 T2 null OPEN");
    }

    @Test
    void eachPhaseVisitsTheBuildStagesAgain() {
        FeatureState s = state();
        for (int n = 1; n <= 2; n++) {
            FeatureState.Phase p = new FeatureState.Phase();
            p.id = "P" + n;
            s.phases.add(p);
        }
        record(s, "T7", "state.advance", "from", 7);
        record(s, "T8", "state.advance", "from", 8, "phase", "P1");
        record(s, "T9", "state.advance", "from", 9, "phase", "P1");
        record(s, "T10", "state.advance", "from", 10, "phase", "P1");
        s.stage = 8;
        s.phase = 2;
        assertThat(StageVisits.of(s)).extracting(StageVisitsTest::line).endsWith(
                "8/P1 T7 T8 WENT_ON", "9/P1 T8 T9 WENT_ON", "10/P1 T9 T10 WENT_ON", "8/P2 T10 null OPEN");
        assertThat(StageVisits.of(s, 8, "P1").closedAt()).isEqualTo("T8");
        assertThat(StageVisits.of(s, 8, "P2").openedAt()).isEqualTo("T10");
    }

    @Test
    void aRebuiltStateTellsOnlyWhatItHas() {
        FeatureState s = state();
        s.rebuiltAt = "2026-12-14T10:00:00Z";
        s.stage = 6;
        assertThat(StageVisits.of(s)).extracting(StageVisitsTest::line).containsExactly("6 null null OPEN");
    }

    @Test
    void timesAreShownInTheMachinesZoneAndOddOnesAsTheyAre() {
        Times t = new Times(ZoneId.of("Asia/Kolkata"));
        assertThat(t.at("2026-12-14T03:42:00Z")).isEqualTo("14 Dec 2026, 09:12");
        assertThat(t.day("2026-12-14T03:42:00Z")).isEqualTo("14 Dec");
        assertThat(t.clock("2026-12-14T03:42:00Z")).isEqualTo("09:12");
        assertThat(t.seconds("2026-12-14T03:42:07.123Z")).isEqualTo("09:12:07");
        assertThat(t.at("yesterday")).isEqualTo("yesterday");
        assertThat(t.at(null)).isEmpty();
        assertThat(t.took(3_000L)).isEqualTo("3 s");
        assertThat(t.took(250_000L)).isEqualTo("4 min 10 s");
        assertThat(t.took(9_060_000L)).isEqualTo("2 h 31 min");
        assertThat(t.took(100L * 3600 * 1000)).isEqualTo("4 days 4 h");
        assertThat(t.took(null)).isEmpty();
    }
}
