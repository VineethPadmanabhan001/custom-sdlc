package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DeviationPatchServiceTest {

    @TempDir
    Path repo;

    Paths paths;
    DeviationPatchService service;

    @BeforeEach
    void setUp() throws IOException {
        paths = new Paths(repo);
        TestSupport.pin(repo, TestSupport.resourceText(TestSupport.YAML));
        service = new DeviationPatchService(repo, TestSupport.CLOCK, TestSupport.config());
    }

    private static String patchFor(String deviation, String locations, String ops) {
        return "  - deviation: " + deviation + "\n    locations: " + locations + "\n    ops: " + ops + "\n";
    }

    private List<DeviationPatchService.Refusal> refusalsOf(String patchItem) throws IOException {
        TestSupport.writePatches(repo, patchItem);
        DeviationPatchService.Review r = service.review(TestSupport.FEATURE);
        assertThat(r.verdicts()).hasSize(1);
        assertThat(r.verdicts().get(0).accepted()).isFalse();
        return r.verdicts().get(0).refusals();
    }

    @Test
    void c1AndC5GiveOrderIdAndARequiredCustomerReference() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C1, TestSupport.PATCH_C5);
        DeviationPatchService.Merged m = service.accept(TestSupport.FEATURE, "S-1", null);
        assertThat(m.merged()).containsExactly("order-status/D-001", "order-status/D-002");
        assertThat(m.refused()).isEmpty();
        assertThat(m.effectiveFile()).isEqualTo("docs/aisdlc/contract/orders-api.effective.yaml");

        JsonNode eff = Json.readYamlTree(paths.effectiveContract("orders-api"));
        JsonNode schema = eff.at("/components/schemas/OrderStatus");
        assertThat(schema.at("/properties").fieldNames()).toIterable().contains("orderId").doesNotContain("orderNumber");
        assertThat(schema.get("required")).extracting(JsonNode::asText).containsExactly("orderId", "status", "createdAt", "customerReference");
        assertThat(eff.at("/paths").fieldNames()).toIterable().containsExactly("/v1/orders/{orderId}/status");
        assertThat(eff.at("/paths/~1v1~1orders~1{orderId}~1status/get/parameters/0/name").asText()).isEqualTo("orderId");
        // the model reads it as a valid contract with the same operation
        OpenApiModel model = OpenApiModel.load(paths.effectiveContract("orders-api"));
        assertThat(model.operation("get", "/v1/orders/{orderId}/status")).isPresent();

        // the pinned file is untouched
        assertThat(Json.readYamlTree(paths.contractFile("orders-api")).at("/components/schemas/OrderStatus/required").get(0).asText())
                .isEqualTo("orderNumber");
    }

    @Test
    void deviationsYamlHasTheEntryFieldsFromTheClarification() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C1);
        service.accept(TestSupport.FEATURE, "S-77", null);
        String text = TextFiles.read(paths.deviationsFile());
        assertThat(text).startsWith("schema: 1\ncontract: orders-api\ndeviations:\n  order-status/D-001:\n    feature: order-status\n");
        DeviationsFile f = DeviationsFile.read(paths.deviationsFile());
        DeviationsFile.Entry e = f.deviations.get("order-status/D-001");
        assertThat(e.clarification).isEqualTo("D-001");
        assertThat(e.title).isEqualTo("Field orderId; the contract has orderNumber");
        assertThat(e.findings).containsExactly("F-001");
        assertThat(e.question).isEqualTo("GQ-003");
        assertThat(e.owner).isEqualTo("API designers");
        assertThat(e.side).isEqualTo("design");
        assertThat(e.status).isEqualTo("active");
        assertThat(e.acceptedAt).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(e.acceptedStep).isEqualTo("S-77");
        assertThat(e.locations).hasSize(5);
        assertThat(e.ops).hasSize(5);
        assertThat(e.ops.get(0).get("op").asText()).isEqualTo("move");
        assertThat(e.answer).isEqualTo("recorded in clarifications.md");
    }

    @Test
    void theAnswerSourceComesFromTheQuestionAndAssumptionsSaySo() throws IOException {
        aisdlc.questions.QuestionsFile qf = new aisdlc.questions.QuestionsFile();
        aisdlc.questions.Question q = new aisdlc.questions.Question();
        q.id = "GQ-003";
        q.round = 1;
        q.question = "orderId or orderNumber?";
        q.why = "w";
        q.recommended = "orderId";
        q.answerer = "api-designer";
        q.status = "answered";
        q.stakes = "high";
        q.answer = new aisdlc.questions.Answer("orderId", "api-designer", "developer, in chat", "2026-12-13T09:00:00Z", null);
        qf.questions.add(q);
        Json.write(paths.questionsJson(TestSupport.FEATURE), qf);
        TestSupport.writePatches(repo, TestSupport.PATCH_C1, patchFor("D-003", "[/components/schemas/Shipment/x-note]",
                "[{op: add, path: /components/schemas/Shipment/x-note, value: assumed}]"));
        service.accept(TestSupport.FEATURE, null, null);
        DeviationsFile f = DeviationsFile.read(paths.deviationsFile());
        assertThat(f.deviations.get("order-status/D-001").answer).isEqualTo("developer, in chat");
        assertThat(f.deviations.get("order-status/D-003").answer).isEqualTo("assumption");
        assertThat(f.deviations.get("order-status/D-003").side).isEqualTo("assumption");
    }

    // ---- every N-9 refusal ----

    @Test
    void refusesAPatchThatNamesNoDeviationInTheClarifications() throws IOException {
        assertThat(refusalsOf(patchFor("D-009", "[/info]", "[{op: replace, path: /info/title, value: x}]")))
                .extracting(DeviationPatchService.Refusal::code).containsExactly("unknown-deviation");
        assertThat(refusalsOf(patchFor("X-001", "[/info]", "[{op: replace, path: /info/title, value: x}]")))
                .extracting(DeviationPatchService.Refusal::code).containsExactly("unknown-deviation");
        TestSupport.writePatches(repo, patchFor("D-001", "[/info]", "[{op: replace, path: /info/title, value: x}]"));
        Files.delete(paths.clarificationsMd(TestSupport.FEATURE));
        assertThat(service.review(TestSupport.FEATURE).verdicts().get(0).refusals().get(0).message()).contains("does not exist");
    }

    @Test
    void refusesADeviationWithNoOwner() throws IOException {
        assertThat(refusalsOf(patchFor("D-005", "[/info]", "[{op: replace, path: /info/title, value: x}]")))
                .extracting(DeviationPatchService.Refusal::code).containsExactly("no-owner");
    }

    @Test
    void refusesSideContract() throws IOException {
        List<DeviationPatchService.Refusal> r = refusalsOf(patchFor("D-004", "[/info]", "[{op: replace, path: /info/title, value: x}]"));
        assertThat(r).extracting(DeviationPatchService.Refusal::code).containsExactly("side-contract");
        assertThat(r.get(0).message()).contains("Side: contract");
    }

    @Test
    void refusesSideAssumptionWithNoQuestion() throws IOException {
        assertThat(refusalsOf(patchFor("D-006", "[/info]", "[{op: replace, path: /info/title, value: x}]")))
                .extracting(DeviationPatchService.Refusal::code).containsExactly("assumption-no-question");
    }

    @Test
    void refusesAnOpOutsideItsLocationsAndNamesIt() throws IOException {
        // a patch for one renamed field cannot also drop a required list (DD-22)
        String patch = patchFor("D-001", "[/components/schemas/OrderStatus/properties/orderNumber, /components/schemas/OrderStatus/properties/orderId]",
                "[{op: move, from: /components/schemas/OrderStatus/properties/orderNumber, path: /components/schemas/OrderStatus/properties/orderId},"
                        + " {op: remove, path: /components/schemas/OrderStatus/required}]");
        List<DeviationPatchService.Refusal> r = refusalsOf(patch);
        assertThat(r).extracting(DeviationPatchService.Refusal::code).containsExactly("outside-locations");
        assertThat(r.get(0).message()).contains("op 1").contains("/components/schemas/OrderStatus/required");
        // a location is compared by whole tokens: .../orderNumberX is not under .../orderNumber
        List<DeviationPatchService.Refusal> r2 = refusalsOf(patchFor("D-001", "[/components/schemas/OrderStatus/properties/order]",
                "[{op: remove, path: /components/schemas/OrderStatus/properties/orderNumber}]"));
        assertThat(r2).extracting(DeviationPatchService.Refusal::code).containsExactly("outside-locations");
        // the from of a move counts too
        List<DeviationPatchService.Refusal> r3 = refusalsOf(patchFor("D-001", "[/components/schemas/OrderStatus/properties/orderId]",
                "[{op: move, from: /components/schemas/OrderStatus/properties/orderNumber, path: /components/schemas/OrderStatus/properties/orderId}]"));
        assertThat(r3).extracting(DeviationPatchService.Refusal::message).anyMatch(m -> m.contains("properties/orderNumber"));
    }

    @Test
    void refusesAPatchThatDoesNotApplyCleanly() throws IOException {
        List<DeviationPatchService.Refusal> r = refusalsOf(patchFor("D-001", "[/components/schemas/OrderStatus/required]",
                "[{op: test, path: /components/schemas/OrderStatus/required/0, value: somethingElse}]"));
        assertThat(r).extracting(DeviationPatchService.Refusal::code).containsExactly("does-not-apply");
        assertThat(r.get(0).message()).startsWith("patch order-status/D-001, op 0: ");
    }

    @Test
    void refusesAPatchAfterWhichTheContractIsNotValid() throws IOException {
        // (removing /paths is now refused earlier, for its location: see refusesALocationAboveASchemaPropertyOrAnOperation)
        List<DeviationPatchService.Refusal> r = refusalsOf(patchFor("D-001", "[/openapi]", "[{op: replace, path: /openapi, value: '2.5'}]"));
        assertThat(r).extracting(DeviationPatchService.Refusal::code).containsExactly("invalid-contract");
        assertThat(r.get(0).message()).contains("openapi version 2.5");
    }

    // ---- review finding A12: a location above a schema property or an operation ----

    @Test
    void refusesALocationAboveASchemaPropertyOrAnOperation() throws IOException {
        // the reviewer's case: the whole schema as the location, and an op that drops its required list
        List<DeviationPatchService.Refusal> r = refusalsOf(patchFor("D-001", "[/components/schemas/OrderStatus]",
                "[{op: remove, path: /components/schemas/OrderStatus/required}]"));
        assertThat(r).extracting(DeviationPatchService.Refusal::code).containsExactly("location-too-broad");
        assertThat(r.get(0).message()).contains("/components/schemas/OrderStatus").contains("schema properties");
        // a whole path item, to change something inside one of its operations
        List<DeviationPatchService.Refusal> r2 = refusalsOf(patchFor("D-001", "[\"/paths/~1v1~1orders~1{orderNumber}~1status\"]",
                "[{op: remove, path: \"/paths/~1v1~1orders~1{orderNumber}~1status/get/responses/404\"}]"));
        assertThat(r2).extracting(DeviationPatchService.Refusal::code).containsExactly("location-too-broad");
        assertThat(r2.get(0).message()).contains("operations");
        // all paths, and all schemas
        assertThat(refusalsOf(patchFor("D-001", "[/paths]", "[{op: remove, path: /paths}]")))
                .extracting(DeviationPatchService.Refusal::code).containsExactly("location-too-broad");
        assertThat(refusalsOf(patchFor("D-001", "[/components/schemas]", "[{op: remove, path: /components/schemas/Shipment}]")))
                .extracting(DeviationPatchService.Refusal::code).containsExactly("location-too-broad");
        // a whole path item moved anywhere but to a new name beside it is not a rename
        assertThat(refusalsOf(patchFor("D-001", "[\"/paths/~1v1~1orders~1{orderNumber}~1status\", /paths/~1other]",
                "[{op: move, from: \"/paths/~1v1~1orders~1{orderNumber}~1status\", path: /paths/~1other/x}]")))
                .extracting(DeviationPatchService.Refusal::code).contains("location-too-broad");
    }

    @Test
    void acceptsFineLocationsANewPathAndAWholeRename() throws IOException {
        // an operation and a schema keyword are fine places
        TestSupport.writePatches(repo, patchFor("D-001",
                "[\"/paths/~1v1~1orders~1{orderNumber}~1status/get\", /components/schemas/OrderStatus/required]",
                "[{op: remove, path: \"/paths/~1v1~1orders~1{orderNumber}~1status/get/responses/404\"},"
                        + " {op: add, path: /components/schemas/OrderStatus/required/-, value: customerReference}]"));
        assertThat(service.review(TestSupport.FEATURE).verdicts().get(0).accepted()).isTrue();
        // an endpoint the contract does not have yet: the location is new, so the patch can only add there
        TestSupport.writePatches(repo, patchFor("D-001", "[\"/paths/~1v1~1orders~1{orderNumber}~1cancel\"]",
                "[{op: add, path: \"/paths/~1v1~1orders~1{orderNumber}~1cancel\","
                        + " value: {post: {operationId: cancelOrder, responses: {'204': {description: cancelled}}}}}]"));
        assertThat(service.review(TestSupport.FEATURE).verdicts().get(0).accepted()).isTrue();
        // a schema renamed as a whole, and a property renamed
        TestSupport.writePatches(repo, patchFor("D-001",
                "[/components/schemas/Shipment, /components/schemas/Delivery, /components/schemas/OrderStatus/properties/shipment,"
                        + " /components/schemas/OrderStatus/properties/delivery]",
                "[{op: move, from: /components/schemas/Shipment, path: /components/schemas/Delivery},"
                        + " {op: move, from: /components/schemas/OrderStatus/properties/shipment,"
                        + " path: /components/schemas/OrderStatus/properties/delivery},"
                        + " {op: replace, path: /components/schemas/OrderStatus/properties/delivery/$ref, value: '#/components/schemas/Delivery'}]"));
        DeviationPatchService.Verdict v = service.review(TestSupport.FEATURE).verdicts().get(0);
        assertThat(v.accepted()).as(v.refusalText()).isTrue();
        // and C1, which renames the path whole, is accepted (c1AndC5GiveOrderIdAndARequiredCustomerReference)
    }

    @Test
    void refusesBadStructure() throws IOException {
        TestSupport.write(paths.clarificationsMd(TestSupport.FEATURE), TestSupport.CLARIFICATIONS);
        TestSupport.write(paths.deviationPatches(TestSupport.FEATURE), "patches:\n  - deviation: D-001\n    ops: []\n  - just a string\n  - locations: [/info]\n");
        DeviationPatchService.Review r = service.review(TestSupport.FEATURE);
        assertThat(r.verdicts()).hasSize(3).allMatch(v -> !v.accepted());
        assertThat(r.verdicts().get(0).refusals()).extracting(DeviationPatchService.Refusal::message).contains("no 'locations'", "no 'ops'");
        assertThat(r.verdicts().get(2).refusals()).extracting(DeviationPatchService.Refusal::message).contains("no 'deviation'");
        TestSupport.write(paths.deviationPatches(TestSupport.FEATURE), "something: else\n");
        assertThatThrownBy(() -> service.review(TestSupport.FEATURE)).isInstanceOf(AisdlcException.class).hasMessageContaining("'patches' list");
    }

    @Test
    void refusesTheSecondPatchForTheSameDeviation() throws IOException {
        String p = patchFor("D-002", "[/components/schemas/OrderStatus/required]",
                "[{op: add, path: /components/schemas/OrderStatus/required/-, value: customerReference}]");
        TestSupport.writePatches(repo, p, p);
        DeviationPatchService.Review r = service.review(TestSupport.FEATURE);
        assertThat(r.verdicts().get(0).accepted()).isTrue();
        assertThat(r.verdicts().get(1).refusals()).extracting(DeviationPatchService.Refusal::code).containsExactly("duplicate");
    }

    @Test
    void aRefusedPatchDoesNotStopTheOthersAndNothingRefusedIsMerged() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C1, patchFor("D-004", "[/info]", "[{op: replace, path: /info/title, value: x}]"), TestSupport.PATCH_C5);
        DeviationPatchService.Merged m = service.accept(TestSupport.FEATURE, "S-1", null);
        assertThat(m.merged()).containsExactly("order-status/D-001", "order-status/D-002");
        assertThat(m.refused()).extracting(DeviationPatchService.Verdict::deviation).containsExactly("D-004");
        assertThat(DeviationsFile.read(paths.deviationsFile()).deviations).doesNotContainKey("order-status/D-004");
    }

    @Test
    void acceptTakesOnlyTheChosenDeviationsAndReviewChangesNothing() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C1, TestSupport.PATCH_C5);
        DeviationPatchService.Review r = service.review(TestSupport.FEATURE);
        assertThat(r.accepted()).hasSize(2);
        assertThat(paths.deviationsFile()).doesNotExist();
        assertThat(Json.readYamlTree(paths.effectiveContract("orders-api"))).isEqualTo(Json.readYamlTree(paths.contractFile("orders-api")));
        DeviationPatchService.Merged m = service.accept(TestSupport.FEATURE, null, List.of("D-002"));
        assertThat(m.merged()).containsExactly("order-status/D-002");
        assertThat(DeviationsFile.read(paths.deviationsFile()).deviations).containsOnlyKeys("order-status/D-002");
    }

    @Test
    void aSecondPatchForTheSameKeyReplacesTheEntry() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C5);
        service.accept(TestSupport.FEATURE, "S-1", null);
        TestSupport.writePatches(repo, patchFor("D-002", "[/components/schemas/OrderStatus/required]",
                "[{op: add, path: /components/schemas/OrderStatus/required/0, value: customerReference}]"));
        service.accept(TestSupport.FEATURE, "S-2", null);
        DeviationsFile f = DeviationsFile.read(paths.deviationsFile());
        assertThat(f.deviations).hasSize(1);
        assertThat(f.deviations.get("order-status/D-002").acceptedStep).isEqualTo("S-2");
        assertThat(Json.readYamlTree(paths.effectiveContract("orders-api")).at("/components/schemas/OrderStatus/required/0").asText())
                .isEqualTo("customerReference");
    }

    @Test
    void twoFeaturesEntriesMergeSortedByKeyWithABlankLineBetween() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C5);
        service.accept(TestSupport.FEATURE, "S-1", null);
        // a second feature, "returns", with its own D-001
        Path clar = paths.clarificationsMd("returns");
        TestSupport.write(clar, "## Deviations from the contract\n\n### D-001: Extra note\n- Questions: GQ-001\n- Owner: Owner Two\n- Side: design\n");
        TestSupport.write(paths.deviationPatches("returns"), "patches:\n" + patchFor("D-001", "[/info]", "[{op: add, path: /info/x-note, value: hi}]"));
        service.accept("returns", "S-2", null);
        TestSupport.write(paths.deviationPatches(TestSupport.FEATURE), "patches:\n" + TestSupport.PATCH_C1);
        service.accept(TestSupport.FEATURE, "S-3", null);

        String text = TextFiles.read(paths.deviationsFile());
        assertThat(text.indexOf("  order-status/D-001:")).isLessThan(text.indexOf("  order-status/D-002:"));
        assertThat(text.indexOf("  order-status/D-002:")).isLessThan(text.indexOf("  returns/D-001:"));
        assertThat(text).contains("\n\n  order-status/D-002:").contains("\n\n  returns/D-001:").doesNotContain("\n\n\n");
        assertThat(DeviationsFile.read(paths.deviationsFile()).deviations.keySet())
                .containsExactly("order-status/D-001", "order-status/D-002", "returns/D-001");
        JsonNode eff = Json.readYamlTree(paths.effectiveContract("orders-api"));
        assertThat(eff.at("/info/x-note").asText()).isEqualTo("hi");
        assertThat(eff.at("/components/schemas/OrderStatus/required").get(0).asText()).isEqualTo("orderId");
        assertThat(TextFiles.read(paths.effectiveContract("orders-api"))).contains("# applied: order-status/D-001, order-status/D-002, returns/D-001");
    }

    @Test
    void anOldEntryThatNoLongerAppliesIsAWarningNotAFailure() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C5);
        service.accept(TestSupport.FEATURE, "S-1", null);
        DeviationsFile f = DeviationsFile.read(paths.deviationsFile());
        DeviationsFile.Entry stale = new DeviationsFile.Entry();
        stale.feature = "other";
        stale.clarification = "D-001";
        stale.locations = List.of("/nowhere");
        stale.ops = List.of(Json.parse("{\"op\":\"remove\",\"path\":\"/nowhere/x\"}"));
        f.deviations.put("other/D-001", stale);
        f.write(paths.deviationsFile());
        TestSupport.writePatches(repo, TestSupport.PATCH_C1);
        DeviationPatchService.Review r = service.review(TestSupport.FEATURE);
        assertThat(r.accepted()).hasSize(1);
        assertThat(r.warnings()).hasSize(1).first().asString().contains("other/D-001");
    }

    @Test
    void aDesignDeviationWithNoPatchIsMissing() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C1);
        assertThat(service.missingPatches(TestSupport.FEATURE)).containsExactly("D-001", "D-002", "D-005");
        service.accept(TestSupport.FEATURE, null, null);
        assertThat(service.missingPatches(TestSupport.FEATURE)).containsExactly("D-002", "D-005");
        assertThat(new DeviationPatchService(repo, TestSupport.CLOCK, TestSupport.config("off")).missingPatches(TestSupport.FEATURE)).isEmpty();
    }

    @Test
    void withContractTestsOffNoPatchIsKept() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C1);
        DeviationPatchService off = new DeviationPatchService(repo, TestSupport.CLOCK, TestSupport.config("off"));
        assertThatThrownBy(() -> off.accept(TestSupport.FEATURE, null, null)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("contract.tests is off");
        assertThat(paths.deviationsFile()).doesNotExist();
    }

    @Test
    void theStateRecordsTheEffectiveHash() throws IOException {
        new StateStore(repo, TestSupport.CLOCK).create(FeatureState.create(TestSupport.FEATURE, "full", TestSupport.CLOCK));
        TestSupport.writePatches(repo, TestSupport.PATCH_C1);
        DeviationPatchService.Merged m = service.accept(TestSupport.FEATURE, null, null);
        FeatureState s = new StateStore(repo).read(TestSupport.FEATURE);
        assertThat(s.contract.effectiveSha256).isEqualTo(m.effectiveSha256()).isEqualTo(aisdlc.core.Ids.sha256(paths.effectiveContract("orders-api")));
        assertThat(s.history).anyMatch(h -> "contract.patches".equals(h.event));
    }

    // ---- PatchDiff ----

    @Test
    void theDiffShowsBeforeThenAfterForEachTouchedLocation() throws IOException {
        TestSupport.writePatches(repo, TestSupport.PATCH_C1);
        DeviationPatchService.Verdict v = service.review(TestSupport.FEATURE).verdicts().get(0);
        assertThat(v.accepted()).isTrue();
        String d = v.diff();
        // review finding A12: the operations, then a line difference for each location (not two cut dumps)
        assertThat(d).startsWith("Deviation D-001: what the patch changes in the contract\nOperations:\n"
                        + "  1. move /components/schemas/OrderStatus/properties/orderNumber to /components/schemas/OrderStatus/properties/orderId\n"
                        + "  2. test that /components/schemas/OrderStatus/required/0 is \"orderNumber\"\n"
                        + "  3. replace /components/schemas/OrderStatus/required/0 with \"orderId\"\n")
                .contains("Location /components/schemas/OrderStatus/properties/orderNumber\n  Before this patch: the lines marked -\n"
                        + "  After this patch: (absent)\n    - type: string\n")
                .contains("Location /components/schemas/OrderStatus/properties/orderId\n  Before this patch: (absent)\n"
                        + "  After this patch: the lines marked +\n    + type: string\n")
                .contains("Location /components/schemas/OrderStatus/required\n  Before this patch: the lines marked -\n"
                        + "  After this patch: the lines marked +\n    - - orderNumber\n    + - orderId\n      - status\n");
        // the path locations: the old path goes whole, the new one comes whole, with its parameter renamed
        assertThat(d).contains("Location /paths/~1v1~1orders~1{orderNumber}~1status\n  Before this patch: the lines marked -\n"
                + "  After this patch: (absent)\n").contains("    +     - name: orderId\n");
    }

    @Test
    void twoPatchesAtOneLocationEachShowOnlyTheirOwnChange() throws IOException {
        // D-001 renames orderNumber to orderId in required; D-002 adds customerReference to the same list.
        TestSupport.writePatches(repo, TestSupport.PATCH_C1, TestSupport.PATCH_C5);
        List<DeviationPatchService.Verdict> vs = service.review(TestSupport.FEATURE).verdicts();
        assertThat(vs).extracting(DeviationPatchService.Verdict::accepted).containsExactly(true, true);
        String first = vs.get(0).diff();
        String second = vs.get(1).diff();
        assertThat(first).startsWith("Deviation D-001:").doesNotContain("customerReference");
        assertThat(second).startsWith("Deviation D-002:")
                .contains("Location /components/schemas/OrderStatus/required\n  Before this patch: the lines marked -\n")
                .contains("      - orderId\n").contains("    + - customerReference\n")
                .doesNotContain("orderNumber").doesNotContain("    - - ");
    }

    @Test
    void theDiffShowsWhatChangesWithSomeContextAndIsNeverCut() {
        // review finding A12: the 1b spec's cut at 40 lines a side hid what a patch changed; DD-22 N-9 wants the difference
        com.fasterxml.jackson.databind.node.ArrayNode big = Json.mapper().createArrayNode();
        for (int i = 0; i < 100; i++) {
            big.add("item-" + i);
        }
        JsonNode pinned = Json.mapper().createObjectNode().set("l", big);
        JsonNode changed = pinned.deepCopy();
        ((com.fasterxml.jackson.databind.node.ArrayNode) changed.get("l")).set(80, Json.mapper().getNodeFactory().textNode("changed"));
        String d = PatchDiff.render(pinned, changed, "D-9", List.of("/l"),
                Json.parse("[{\"op\":\"replace\",\"path\":\"/l/80\",\"value\":\"changed\"}]"));
        assertThat(d).contains("Operations:\n  1. replace /l/80 with \"changed\"\n")
                .contains("  Pinned contract: the lines marked -\n  Effective contract: the lines marked +\n    ...\n"
                        + "      - item-77\n      - item-78\n      - item-79\n    - - item-80\n    + - changed\n"
                        + "      - item-81\n      - item-82\n      - item-83\n    ...\n")
                .doesNotContain("item-10\n");
        // a removal shows every removed line, however many
        String gone = PatchDiff.render(pinned, Json.mapper().createObjectNode(), "D-9", List.of("/l"),
                Json.parse("[{\"op\":\"remove\",\"path\":\"/l\"}]"));
        assertThat(gone).contains("  Effective contract: (absent)\n    - - item-0\n").contains("    - - item-99\n")
                .doesNotContain("more lines");
    }

    @Test
    void theSecondSampleIsAPostAndPatchesLikeAnyOther() throws IOException {
        Path root2 = repo.resolve("two");
        Files.createDirectories(root2);
        Paths p2 = new Paths(root2);
        Path src = TestSupport.resource("returns-api.yaml", root2.resolve("input"));
        new ContractPin(root2, TestSupport.CLOCK).pin(src, null, null);
        TestSupport.write(p2.clarificationsMd("returns"), "## Deviations from the contract\n\n### D-001: Request field\n- Questions: GQ-002\n- Owner: API designers\n- Side: design\n");
        TestSupport.write(p2.deviationPatches("returns"), "patches:\n" + patchFor("D-001",
                "[/components/schemas/CreateReturnRequest/properties/orderId, /components/schemas/CreateReturnRequest/properties/orderNumber, /components/schemas/CreateReturnRequest/required]",
                "[{op: move, from: /components/schemas/CreateReturnRequest/properties/orderId, path: /components/schemas/CreateReturnRequest/properties/orderNumber},"
                        + " {op: replace, path: /components/schemas/CreateReturnRequest/required/0, value: orderNumber}]"));
        DeviationPatchService.Merged m = new DeviationPatchService(root2, TestSupport.CLOCK, TestSupport.config()).accept("returns", null, null);
        assertThat(m.merged()).containsExactly("returns/D-001");
        OpenApiModel model = OpenApiModel.load(p2.effectiveContract("returns-api"));
        assertThat(model.operation("post", "/v1/returns")).isPresent();
        assertThat(model.operation("post", "/v1/returns").get().responses()).containsKeys("201", "422");
        assertThat(model.root().at("/components/schemas/CreateReturnRequest/required").get(0).asText()).isEqualTo("orderNumber");
    }
}
