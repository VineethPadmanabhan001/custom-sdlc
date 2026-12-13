package aisdlc.ui.web.pr;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import java.time.Instant;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/** The PR panel's data (9.7) from fixture state: rows, the prepared PR with and without a link, retargets, due restacks. */
class PrPageTest {

    private static FeatureState state() {
        FeatureState s = FeatureState.create("order-status", FeatureState.MODE_FULL,
                aisdlc.core.Clock.manual(Instant.parse("2026-12-13T10:00:00Z")));
        PanelFixture.fill(s);
        return s;
    }

    private static PrPage page(FeatureState s, Function<FeatureState.Pr, String> files) {
        return PrPage.of("0123456789ab", s, files, null, null, null, null);
    }

    private static final Function<FeatureState.Pr, String> FILES = pr -> "Phase 1: the lookup\n\nDescription <b>of</b> it\n";

    @Test
    void eachPrHasItsBranchTargetNumberAndMergeState() {
        PrPage p = page(state(), FILES);
        assertThat(p.rows()).extracting(PrPage.PrRow::label).containsExactly("plan", "P1", "P2");
        PrPage.PrRow plan = p.rows().get(0);
        assertThat(plan.state()).isEqualTo("merged");
        assertThat(plan.number()).isEqualTo(11);
        assertThat(plan.target()).isEqualTo("main");
        assertThat(plan.mergedAt()).isEqualTo("2026-12-13T11:00:00Z");
        assertThat(plan.mergeCommit()).isEqualTo("0123456789abcdef");
        assertThat(plan.mergedBy()).isEqualTo("developer");
        assertThat(plan.outcome()).isEqualTo("minor");
        assertThat(plan.prepared()).as("a merged PR needs no preparing").isNull();
        assertThat(plan.canRecord()).isFalse();
        assertThat(plan.canMerge()).isFalse();

        PrPage.PrRow p1 = p.rows().get(1);
        assertThat(p1.state()).isEqualTo("open");
        assertThat(p1.canMerge()).isTrue();
        assertThat(p1.canRecord()).isFalse();

        PrPage.PrRow p2 = p.rows().get(2);
        assertThat(p2.state()).isEqualTo("prepared");
        assertThat(p2.number()).isNull();
        assertThat(p2.canRecord()).isTrue();
        assertThat(p2.canMerge()).isFalse();
    }

    @Test
    void aPreparedPrWithALinkOffersItAndTheTitleAndDescription() {
        PrPage.Prepared prepared = page(state(), FILES).rows().get(1).prepared();
        assertThat(prepared.link()).isEqualTo(PanelFixture.LINK);
        assertThat(prepared.byHand()).isNull();
        assertThat(prepared.title()).isEqualTo("Phase 1: the lookup");
        assertThat(prepared.description()).isEqualTo("Description <b>of</b> it");
        assertThat(prepared.fileMissing()).isFalse();
        assertThat(prepared.steps()).hasSize(4);
        assertThat(prepared.steps().get(0)).contains("button above");
        assertThat(prepared.steps().get(3)).contains("Record its number");
    }

    @Test
    void aPreparedPrWithoutALinkNamesBothBranchesToPickByHand() {
        PrPage.Prepared prepared = page(state(), FILES).rows().get(2).prepared();
        assertThat(prepared.link()).isNull();
        assertThat(prepared.byHand()).contains(PanelFixture.P2).contains(PanelFixture.P1).contains("by hand");
        assertThat(prepared.steps().get(0)).contains("source branch " + PanelFixture.P2)
                .contains("target branch " + PanelFixture.P1);
    }

    @Test
    void aLinkThatIsNotAWebAddressIsNoLink() {
        assertThat(PrPage.safeLink("javascript:alert(1)")).isNull();
        assertThat(PrPage.safeLink("data:text/html,x")).isNull();
        assertThat(PrPage.safeLink("https://dev.azure.com/o/p/_git/r/pullrequestcreate?a=b")).isNotNull();
        assertThat(PrPage.safeLink("https://x.example/\" onclick=\"y")).isNull();
        assertThat(PrPage.safeLink("https://x.example/a b")).isNull();
        assertThat(PrPage.safeLink(null)).isNull();
        FeatureState s = state();
        s.prs.get(1).link = "javascript:alert(1)";
        PrPage.Prepared prepared = page(s, FILES).rows().get(1).prepared();
        assertThat(prepared.link()).isNull();
        assertThat(prepared.byHand()).contains(PanelFixture.P1);
    }

    @Test
    void aMissingPrFileIsSaidAndTheRestStays() {
        PrPage.Prepared prepared = page(state(), pr -> null).rows().get(1).prepared();
        assertThat(prepared.fileMissing()).isTrue();
        assertThat(prepared.title()).isNull();
        assertThat(prepared.link()).isEqualTo(PanelFixture.LINK);
    }

    @Test
    void aMergeBelowMakesARestackDueAndAPreparedRetargetShowsItsSteps() {
        PrPage p = page(state(), FILES);
        PrPage.PrRow p1 = p.rows().get(1);
        assertThat(p1.due().onto()).isEqualTo("main");
        assertThat(p1.due().below()).isEqualTo(PanelFixture.PLAN);
        assertThat(p1.due().text()).contains("Restack this phase onto main");
        assertThat(p1.retarget().to()).isEqualTo("main");
        assertThat(p1.retarget().text()).contains("PR 12", PanelFixture.PLAN, "main", "web page of the pull request");
        assertThat(p.rows().get(2).due()).as("P2's target branch is not merged").isNull();
        assertThat(p.rows().get(0).due()).isNull();
        assertThat(PrPage.dueTargets(state())).containsExactly("main");
    }

    @Test
    void aRecordedRetargetIsNoLongerPending() {
        FeatureState s = state();
        s.prs.get(1).retargets.get(0).recordedAt = "2026-12-13T13:00:00Z";
        s.prs.get(1).target = "main";
        PrPage p = page(s, FILES);
        assertThat(p.rows().get(1).retarget()).isNull();
        assertThat(p.rows().get(1).due()).isNull();
        assertThat(PrPage.dueTargets(s)).isEmpty();
    }

    @Test
    void aPrCompletedIntoAPhaseBranchIsWarnedAbout() {
        FeatureState s = state();
        s.prs.get(0).completedIntoPhaseBranch = true;
        assertThat(page(s, FILES).warnings()).hasSize(1).first().asString().contains("phase branch");
    }

    @Test
    void anAbandonedPrIsNotOpen() {
        FeatureState s = state();
        s.prs.get(1).outcome = "abandoned";
        PrPage.PrRow row = page(s, FILES).rows().get(1);
        assertThat(row.state()).isEqualTo("abandoned");
        assertThat(row.prepared()).isNull();
        assertThat(row.canMerge()).isFalse();
    }
}
