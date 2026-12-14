package aisdlc.plan;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.questions.ClarificationsDoc;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Slice 2 (DD-28; O-109): a task's {@code Uses} key, and {@code check plan}'s three knowledge warnings, which never fail
 * the check: {@code uses-missing-match}, {@code uses-unknown} and {@code applied-unused}.
 */
class KnowledgeWarningsTest {

    /** A small catalogue: what each skill requires. */
    static final Map<String, List<String>> REQUIRES = Map.of(
            "integration.carrier-gateway", List.of("security.token-service", "resilience.timeouts"),
            "security.token-service", List.of(),
            "resilience.timeouts", List.of(),
            "security.endpoint-auth", List.of(),
            "concurrency.parallel-calls", List.of("resilience.timeouts"),
            "errors.handling-team-x", List.of());

    static List<String> chain(Collection<String> ids) {
        Set<String> out = new LinkedHashSet<>();
        for (String id : ids) {
            add(id, out);
        }
        return new ArrayList<>(out);
    }

    private static void add(String id, Set<String> out) {
        if (REQUIRES.containsKey(id) && out.add(id)) {
            REQUIRES.get(id).forEach(r -> add(r, out));
        }
    }

    /** The rule matches: a task with operations matches endpoint-auth. */
    static PlanKnowledge knowledge(List<String> applied, Set<String> chained, Set<String> waivedFeature,
                                   Set<String> waivedTask) {
        return new PlanKnowledge(Set.copyOf(REQUIRES.keySet()) /* known */,
                id -> id.equals("errors.handling") ? "errors.handling-team-x" : id,
                t -> t.operations().isEmpty() ? List.of() : List.of("security.endpoint-auth"),
                KnowledgeWarningsTest::chain, applied, chained,
                (id, task) -> task == null ? waivedFeature.contains(id) : waivedTask.contains(task + " " + id));
    }

    static final String APPLIED = """

            ## Knowledge applied

            - integration.carrier-gateway (team): alias "carrier gateway" in design chunk api-flow
            - security.token-service (team): required by integration.carrier-gateway
            - resilience.timeouts (team): required by integration.carrier-gateway
            """;

    static PlanCheck.Result check(String plan, PlanKnowledge k, String record) {
        ClarificationsDoc doc = ClarificationsDoc.parse(Fixtures.CLARIFICATIONS + record);
        return PlanCheck.check(plan, new PlanInputs(false, doc, 8, "on", null, false, null).withKnowledge(k));
    }

    @Test
    void usesHoldsIdsWithReasonsAndANoneGivesNothing() {
        String plan = Fixtures.change(Fixtures.PLAN, "  - Operations: getOrderStatus\n",
                "  - Operations: getOrderStatus\n  - Uses: concurrency.parallel-calls (three calls, side by side), "
                        + "`integration.carrier-gateway` (reads the shipments),resilience.timeouts\n");
        PlanDoc.Task t = PlanDoc.parse(plan).task("P1-T2").orElseThrow();
        assertThat(t.uses()).containsExactly("concurrency.parallel-calls", "integration.carrier-gateway",
                "resilience.timeouts");
        assertThat(t.usesWithReasons().get(0).reason()).isEqualTo("three calls, side by side");
        assertThat(t.usesWithReasons().get(2).reason()).isEmpty();
        PlanDoc.Task none = PlanDoc.parse(Fixtures.change(Fixtures.PLAN, "  - Operations: getOrderStatus\n",
                "  - Operations: getOrderStatus\n  - Uses: none\n")).task("P1-T2").orElseThrow();
        assertThat(none.uses()).isEmpty();
        assertThat(PlanDoc.parse(Fixtures.PLAN).task("P2-T1").orElseThrow().uses()).isEmpty();
    }

    @Test
    void theThreeWarningsNeverFailTheCheck() {
        String plan = Fixtures.change(Fixtures.PLAN, "  - Operations: getOrderStatus\n",
                "  - Operations: getOrderStatus\n  - Uses: concurrency.parallel-calls (side by side), knowledge.typo\n");
        PlanKnowledge k = knowledge(List.of(), Set.of(), Set.of(), Set.of());
        PlanCheck.Result r = check(plan, k, APPLIED);
        assertThat(r.failures()).isEqualTo(check(plan, null, APPLIED).failures());
        assertThat(r.warnings()).extracting(w -> w.code() + " " + w.item()).containsExactly(
                "uses-unknown P1-T2", "uses-missing-match P1-T2", "uses-missing-match P2-T1",
                "applied-unused integration.carrier-gateway", "applied-unused security.token-service");
        assertThat(r.warningMessages().get(0)).contains("knowledge.typo").contains("aisdlc knowledge find");
        assertThat(PlanCheck.WARNING_CODES).containsExactlyElementsOf(List.of("uses-missing-match", "uses-unknown",
                "applied-unused"));
    }

    @Test
    void waiversChainsAndReplacementsSilenceTheWarnings() {
        String plan = Fixtures.change(Fixtures.PLAN, "  - Operations: getOrderStatus\n",
                "  - Operations: getOrderStatus\n  - Uses: security.endpoint-auth (the endpoint), integration.carrier-gateway "
                        + "(the shipments), errors.handling (a replaced ID)\n");
        // P2-T1 names an operation too: its rule match is waived for the task; the chain of carrier-gateway is used
        PlanKnowledge k = knowledge(List.of(), Set.of("security.token-service", "resilience.timeouts"), Set.of(),
                Set.of("P2-T1 security.endpoint-auth"));
        assertThat(check(plan, k, APPLIED).warnings()).isEmpty();
        // without the record's section (quick mode), the feature's matches stand in; a feature waiver silences one
        PlanKnowledge quick = knowledge(List.of("integration.carrier-gateway", "security.token-service"),
                Set.of("security.token-service"), Set.of("integration.carrier-gateway"), Set.of("P2-T1 security.endpoint-auth"));
        String bare = Fixtures.change(Fixtures.PLAN, "  - Operations: getOrderStatus\n",
                "  - Operations: getOrderStatus\n  - Uses: security.endpoint-auth (the endpoint)\n");
        assertThat(check(bare, quick, "").warnings()).isEmpty();
        PlanKnowledge unwaived = knowledge(List.of("integration.carrier-gateway", "security.token-service"),
                Set.of("security.token-service"), Set.of(), Set.of("P2-T1 security.endpoint-auth"));
        assertThat(check(bare, unwaived, "").warnings()).extracting(PlanCheck.Failure::item)
                .containsExactly("integration.carrier-gateway");
    }
}
