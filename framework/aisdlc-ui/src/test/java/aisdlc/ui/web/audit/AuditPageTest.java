package aisdlc.ui.web.audit;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.ui.web.stages.Times;
import aisdlc.ui.web.trail.Trail;
import aisdlc.ui.web.trail.Trail.Entry;
import aisdlc.ui.web.trail.Trail.Kind;
import aisdlc.ui.web.trail.Trail.Who;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The audit trail's filters, its counts and its export (UI redesign, step 6). */
class AuditPageTest {

    private static final String BASE = "/r/0123456789ab/f/order-status";
    private static final Times UTC = new Times(ZoneId.of("UTC"));

    private static Entry entry(int stage, Who who, Kind kind, String text, String proof, boolean minor) {
        return new Entry("2026-12-14T09:12:00Z", stage, stage >= 8 && stage <= 10 ? "P1" : null, who,
                who == Who.YOU ? "You" : who == Who.TOOL ? "Tool" : "Builder", text, proof, List.of(), kind,
                kind == Kind.DECISION ? "Override" : null, minor);
    }

    private static final List<Entry> TRAIL = List.of(
            entry(1, Who.YOU, Kind.OTHER, "Added the design document.", "design.docx", false),
            entry(4, Who.YOU, Kind.DECISION, "Went on with GQ-007 open.", "Your reason: away", false),
            entry(8, Who.AGENT, Kind.AGENT_RUN, "Builder run 1.", null, false),
            entry(8, Who.TOOL, Kind.CHECK, "Ran the full check PC-0001: red.", "1 of 3 tests failed", false),
            entry(8, Who.TOOL, Kind.OTHER, "Opened a run from the UI.", null, true));

    private static AuditPage page(String who, String show, String stage, String all) {
        return AuditPage.of(BASE, TRAIL, who, show, stage, all);
    }

    @Test
    void withoutAFilterEveryEntryIsThereExceptTheToolsHousekeeping() {
        AuditPage p = page(null, null, null, null);
        assertThat(p.entries()).hasSize(4);
        assertThat(p.total()).isEqualTo(5);
        assertThat(p.hidden()).isEqualTo(1);
        assertThat(p.shows()).extracting(AuditPage.Chip::text).containsExactly("All", "Decisions and overrides 1",
                "Approvals 0", "Agent runs 1", "Checks 1");
        assertThat(p.stages()).extracting(AuditPage.Option::text).containsExactly("1 Gather inputs", "4 Questions", "8 Build");
        assertThat(p.everythingHref()).isEqualTo(BASE + "/audit?all=yes");
        assertThat(page(null, null, null, "yes").entries()).hasSize(5);
    }

    @Test
    void theFiltersWorkTogetherAndEachLinkKeepsTheOthers() {
        AuditPage p = page("tool", "check", "8", null);
        assertThat(p.entries()).extracting(Entry::text).containsExactly("Ran the full check PC-0001: red.");
        assertThat(p.whos()).filteredOn(AuditPage.Chip::current).extracting(AuditPage.Chip::text).containsExactly("Tool");
        assertThat(p.whos().get(0).href()).isEqualTo(BASE + "/audit?show=check&stage=8");
        assertThat(p.shows().get(0).href()).isEqualTo(BASE + "/audit?who=tool&stage=8");
        assertThat(p.exportHref()).isEqualTo(BASE + "/audit/export?who=tool&show=check&stage=8");
        assertThat(page("agent", "agent-run", null, null).entries()).hasSize(1);
        assertThat(page("you", null, "8", null).entries()).isEmpty();
    }

    @Test
    void aWordItDoesNotKnowIsNoFilter() {
        assertThat(page("<b>", "everything", "x", "no").entries()).hasSize(4);
        assertThat(page("", "", "", "").entries()).hasSize(4);
        assertThat(page(null, null, "99", null).entries()).isEmpty();
    }

    @Test
    void theExportIsOneRowForEachEntryAndNoTextCanBreakTheTable() {
        List<Entry> evil = List.of(entry(4, Who.YOU, Kind.DECISION, "Went on: a | b\n| c <script>alert(1)</script> `x` [y](z)",
                "Your reason: # no\r\n* list & more", false));
        String md = AuditPage.of(BASE, evil, null, null, null, null).markdown("order-status", UTC, "2026-12-15T08:00:00Z");
        List<String> rows = md.lines().filter(l -> l.startsWith("| 14 Dec")).toList();
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).replace("\\|", "").chars().filter(c -> c == '|').count()).as("five cells").isEqualTo(6);
        assertThat(md).contains("Exported on 15 Dec 2026, 08:00", "1 of 1 entries", "**Override:**", "a \\| b / \\| c",
                "&lt;script&gt;alert(1)&lt;/script&gt;", "\\`x\\`", "\\[y\\](z)", "&amp; more").doesNotContain("<script>");
        String filtered = page("tool", "check", "8", null).markdown("order-status", UTC, "2026-12-15T08:00:00Z");
        assertThat(filtered).contains("1 of 5 entries (who: tool; only: checks; stage: 8 Build)");
    }
}
