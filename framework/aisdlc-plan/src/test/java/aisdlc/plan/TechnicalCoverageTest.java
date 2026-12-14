package aisdlc.plan;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.questions.ClarificationsDoc;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Slice 2 (DD-27, O-109): technical requirements are covered as FRs are; warnings are apart from failures. */
class TechnicalCoverageTest {

    private static final String TECHNICAL = """

            ## Technical requirements

            ### TR-01: Use the shared client
            - Source: DN-001
            - Status: agreed

            ### TR-02: The library in its own repo
            - Source: DN-002
            - Status: agreed
            - Repo: util-x
            """;

    private static PlanCheck.Result check(String plan) {
        ClarificationsDoc doc = ClarificationsDoc.parse(Fixtures.CLARIFICATIONS + TECHNICAL);
        return PlanCheck.check(plan, new PlanInputs(false, doc, 8, "on", null, false, null));
    }

    @Test
    void aTrNamedByNoTaskIsUncoveredAndOneInAnotherRepoIsNotThisPlans() {
        PlanCheck.Result r = check(Fixtures.PLAN);
        assertThat(r.withCode("requirement-uncovered")).extracting(PlanCheck.Failure::item).containsExactly("TR-01");
        PlanCheck.Result covered = check(Fixtures.change(Fixtures.PLAN, "  - Requirements: FR-03", "  - Requirements: FR-03, TR-01"));
        assertThat(covered.withCode("requirement-uncovered")).isEmpty();
        assertThat(covered.withCode("requirement-unknown")).isEmpty();
        PlanCheck.Result other = check(Fixtures.change(Fixtures.PLAN, "  - Requirements: FR-03", "  - Requirements: FR-03, TR-01, TR-02"));
        assertThat(other.withCode("requirement-unknown")).as("naming the other repo's TR is not unknown").isEmpty();
    }

    @Test
    void aDeferredTrIsNotUncoveredAndWarningsAreEmptyWithoutKnowledge() {
        String deferred = Fixtures.change(Fixtures.PLAN, "| FR-08 | waived |", "| TR-01 | deferred |");
        PlanCheck.Result r = check(deferred);
        assertThat(r.withCode("requirement-uncovered")).extracting(PlanCheck.Failure::item).doesNotContain("TR-01");
        assertThat(r.warnings()).isEmpty();
        assertThat(new PlanCheck.Result(List.of()).warningMessages()).isEmpty();
    }
}
