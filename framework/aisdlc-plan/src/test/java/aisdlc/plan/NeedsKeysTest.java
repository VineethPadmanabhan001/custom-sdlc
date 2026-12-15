package aisdlc.plan;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Slice 2, step 6 (DD-30; WP65): the plan keys of linked features. {@code Kind: scaffold} is a kind of task (the first
 * task in a new repo); {@code Needs: <linked feature>#P<n>} or {@code <linked feature>#released} parses into entries;
 * {@code check plan} only warns about them ({@code needs-form}, {@code needs-unknown}), never fails.
 */
class NeedsKeysTest {

    private static String withKeys(String scaffoldKind, String needs) {
        String p = Fixtures.change(Fixtures.PLAN, "  - Tests: OrderListContractTest\n",
                "  - Tests: OrderListContractTest\n" + (needs == null ? "" : "  - Needs: " + needs + "\n"));
        return scaffoldKind == null ? p : Fixtures.change(p, "  - Kind: contract-setup\n", "  - Kind: " + scaffoldKind
                + "\n");
    }

    private static PlanDoc.Task p2t1(String plan) {
        return PlanDoc.parse(plan).task("P2-T1").orElseThrow();
    }

    @Test
    void scaffoldIsAKindAndAnUnknownKindNamesIt() {
        assertThat(PlanDoc.KINDS).containsExactly("code", "contract-setup", "scaffold");
        // a scaffold task may have Tests: none (only a code task needs tests)
        String plan = withKeys("scaffold", null);
        PlanDoc doc = PlanDoc.parse(plan);
        assertThat(doc.task("P1-T1").orElseThrow().isScaffold()).isTrue();
        assertThat(doc.task("P1-T1").orElseThrow().isContractSetup()).isFalse();
        PlanCheck.Result r = PlanCheck.check(plan, Fixtures.inputs());
        assertThat(r.failures()).extracting(PlanCheck.Failure::code).doesNotContain("task-key", "tests-missing");

        PlanCheck.Result odd = PlanCheck.check(withKeys("library", null), Fixtures.inputs());
        assertThat(odd.withCode("task-key")).singleElement().extracting(PlanCheck.Failure::message).asString()
                .contains("it must be code, contract-setup or scaffold");
    }

    @Test
    void needsEntriesParseAsAPhaseOrTheRelease() {
        List<PlanDoc.Need> needs = p2t1(withKeys(null, "util-x#P1, `util-y#released`, Util-Z#p2, util-x, x#P0, "
                + "util-x#P99999999999")).needs();
        assertThat(needs).extracting(PlanDoc.Need::valid).containsExactly(true, true, true, false, false, false);
        assertThat(needs.get(0)).isEqualTo(new PlanDoc.Need("util-x#P1", "util-x", 1, false));
        assertThat(needs.get(1).released()).isTrue();
        assertThat(needs.get(1).key()).isEqualTo("util-y#released");
        assertThat(needs.get(2).key()).as("case is ignored; the key is plain").isEqualTo("util-z#P2");
        assertThat(needs.get(3).key()).as("an entry the jar cannot read keeps its text").isEqualTo("util-x");
        assertThat(p2t1(withKeys(null, "none")).needs()).isEmpty();
        assertThat(p2t1(withKeys(null, null)).needs()).isEmpty();
    }

    @Test
    void checkPlanWarnsAboutNeedsAndNeverFails() {
        String plan = withKeys(null, "util-x#P1, util-x#released, other#P1, nonsense");
        PlanCheck.Result plain = PlanCheck.check(plan, Fixtures.inputs());
        PlanCheck.Result without = PlanCheck.check(Fixtures.PLAN, Fixtures.inputs());
        assertThat(plain.failures()).as("Needs never fails the check").isEqualTo(without.failures());
        // the linked features are not known: only the form is checked
        assertThat(plain.warnings()).extracting(PlanCheck.Failure::code).containsExactly("needs-form");
        assertThat(plain.warningMessages()).singleElement().asString().contains("P2-T1", "'nonsense'",
                "<linked feature>#P<n> or <linked feature>#released");

        // known: a Needs that names no linked feature warns too
        PlanCheck.Result known = PlanCheck.check(PlanDoc.parse(plan), Fixtures.inputs(), Set.of("util-x"));
        assertThat(known.failures()).isEqualTo(without.failures());
        assertThat(known.warnings()).extracting(PlanCheck.Failure::code).containsExactly("needs-unknown", "needs-form");
        assertThat(known.warnings().get(0).message()).contains("task P2-T1 needs other#P1", "no known linked feature other",
                "aisdlc start other --linked-to", "aisdlc needs done P2-T1");
        assertThat(PlanCheck.check(PlanDoc.parse(plan), Fixtures.inputs(), Set.of("util-x", "other")).warnings())
                .extracting(PlanCheck.Failure::code).containsExactly("needs-form");

        // a plan with no Needs warns about nothing, whatever is known
        assertThat(PlanCheck.check(PlanDoc.parse(Fixtures.PLAN), Fixtures.inputs(), Set.of()).warnings()).isEmpty();
        assertThat(PlanCheck.NEEDS_WARNING_CODES).containsExactly("needs-form", "needs-unknown");
    }
}
