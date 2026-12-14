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
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The acceptance test: the check reports every deviation the sample design seeds against its contract. */
class ContractCheckTest {

    @TempDir
    Path repo;

    Paths paths;
    ContractCheck check;
    String yaml;

    @BeforeEach
    void setUp() throws IOException {
        paths = new Paths(repo);
        check = new ContractCheck(repo, TestSupport.CLOCK);
        // LF whatever the checkout: the tests edit the text by lines (a Windows checkout gives CRLF)
        yaml = TestSupport.resourceText(TestSupport.YAML).replace("\r\n", "\n");
        TestSupport.startAndIngest(repo);
        TestSupport.pin(repo, yaml);
    }

    private static Map<String, Finding> byKey(List<Finding> findings) {
        return findings.stream().collect(Collectors.toMap(f -> f.kind + ":" + (f.design.rowKey != null ? f.design.rowKey : f.contract.pointer),
                Function.identity()));
    }

    @Test
    void reportsEverySeededDeviationOfTheSample() {
        ContractCheck.Result r = check.run(TestSupport.FEATURE);
        assertThat(r.operation()).isEqualTo("GET /v1/orders/{orderNumber}/status");
        assertThat(r.response()).isEqualTo("200");
        assertThat(r.notes()).isEmpty();
        assertThat(r.fieldsInDesign()).isEqualTo(11);
        assertThat(r.fieldsInContract()).isEqualTo(11);
        Map<String, Finding> f = byKey(r.findings());

        // C1: orderId in the design, orderNumber in the contract (the path parameter and the field)
        assertThat(f).containsKeys("path:{orderId}", "missing-in-contract:orderId",
                "missing-in-design:/components/schemas/OrderStatus/properties/orderNumber");
        assertThat(f.get("path:{orderId}").message).contains("{orderId}").contains("{orderNumber}");
        assertThat(f.get("missing-in-contract:orderId").message).contains("orderNumber").contains("possibly");
        assertThat(f.get("missing-in-contract:orderId").contract.pointer).isEqualTo("/components/schemas/OrderStatus");
        assertThat(f.get("missing-in-design:/components/schemas/OrderStatus/properties/orderNumber").message)
                .contains("orderId").contains("(required)");

        // C2: RECEIVED in the design, NEW in the contract
        Finding status = f.get("enum:status");
        assertThat(status).isNotNull();
        assertThat(status.design.chunk).isEqualTo("final-api-mapping");
        assertThat(status.contract.pointer).isEqualTo("/components/schemas/OrderStatus/properties/status");
        assertThat(status.message).contains("Only in the design: RECEIVED").contains("Only in the contract: NEW");

        // C3: shipment.carrier (a name) against shipment.carrierCode
        assertThat(f).containsKeys("missing-in-contract:shipment.carrier",
                "missing-in-design:/components/schemas/Shipment/properties/carrierCode");
        assertThat(f.get("missing-in-contract:shipment.carrier").contract.pointer).isEqualTo("/components/schemas/Shipment");
        assertThat(f.get("missing-in-contract:shipment.carrier").message).contains("shipment.carrierCode");

        // C4: money as a number with format double
        Finding amount = f.get("format:payment.amount");
        assertThat(amount).isNotNull();
        assertThat(amount.message).contains("money").contains("double").contains("decimal string");
        assertThat(amount.contract.pointer).isEqualTo("/components/schemas/Payment/properties/amount");

        // C5: customerReference mandatory in the design, not required in the contract
        Finding ref = f.get("required:customerReference");
        assertThat(ref).isNotNull();
        assertThat(ref.message).contains("mandatory in the design but not in the contract");

        // nothing else: the sample's other fields agree
        assertThat(r.findings()).hasSize(8);
        assertThat(r.findings()).extracting(x -> x.id).containsExactly("F-001", "F-002", "F-003", "F-004", "F-005", "F-006",
                "F-007", "F-008");
        assertThat(r.findings()).allMatch(x -> x.status.equals("open"));
        assertThat(r.findings()).allMatch(x -> x.design != null && x.contract != null && x.design.chunk.equals("final-api-mapping"));
    }

    @Test
    void writesFindingsJsonAndMarkdown() throws IOException {
        check.run(TestSupport.FEATURE);
        JsonNode j = Json.readTree(paths.findingsJson(TestSupport.FEATURE));
        assertThat(j.fieldNames()).toIterable().containsExactly("schema", "generatedAt", "contract", "findings");
        assertThat(j.get("schema").asInt()).isEqualTo(1);
        assertThat(j.get("generatedAt").asText()).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(j.get("contract").get("name").asText()).isEqualTo("orders-api");
        assertThat(j.get("contract").get("sha256").asText()).hasSize(64);
        JsonNode first = j.get("findings").get(0);
        assertThat(first.fieldNames()).toIterable().containsExactly("id", "kind", "design", "contract", "message", "status");
        assertThat(first.get("design").fieldNames()).toIterable().containsExactly("chunk", "rowKey", "text");
        assertThat(first.get("contract").fieldNames()).toIterable().containsExactly("pointer", "text");

        String md = TextFiles.read(paths.findingsMd(TestSupport.FEATURE));
        assertThat(md).startsWith("# Contract findings\n").contains("Contract: orders-api (sha256 ")
                .contains("Compared with: GET /v1/orders/{orderNumber}/status, response 200").contains("Open: 8, resolved: 0")
                .contains("## F-001 path (open)").contains("## F-008 ").contains("- Design: chunk `final-api-mapping`, row `payment.amount`")
                .contains("- Contract: `/components/schemas/Payment/properties/amount`");
        assertThat(md).doesNotContain("\r");
        assertThat(Files.readAllBytes(paths.findingsJson(TestSupport.FEATURE))[0]).isEqualTo((byte) '{');
    }

    @Test
    void idsStayTheSameAcrossRuns() {
        List<Finding> first = check.run(TestSupport.FEATURE).findings();
        Map<String, String> ids = first.stream().collect(Collectors.toMap(Finding::key, f -> f.id));
        List<Finding> second = check.run(TestSupport.FEATURE).findings();
        assertThat(second).hasSize(8);
        assertThat(second.stream().collect(Collectors.toMap(Finding::key, f -> f.id))).isEqualTo(ids);
    }

    @Test
    void fixedFindingsResolveAndComeBackWithTheSameId() throws IOException {
        Map<String, String> ids = check.run(TestSupport.FEATURE).findings().stream()
                .collect(Collectors.toMap(Finding::key, f -> f.id));
        // the contract adopts the design's names: orderId and the RECEIVED value
        String fixed = yaml.replace("orderNumber", "orderId").replace("NEW,", "RECEIVED,");
        TestSupport.pin(repo, fixed);
        ContractCheck.Result r = check.run(TestSupport.FEATURE);
        Map<String, Finding> f = byKey(r.findings());
        assertThat(r.findings()).hasSize(8);
        assertThat(f.get("enum:status").status).isEqualTo("resolved");
        assertThat(f.get("path:{orderId}").status).isEqualTo("resolved");
        assertThat(f.get("missing-in-contract:orderId").status).isEqualTo("resolved");
        assertThat(f.get("missing-in-design:/components/schemas/OrderStatus/properties/orderNumber").status).isEqualTo("resolved");
        assertThat(f.get("required:customerReference").status).isEqualTo("open");
        assertThat(r.open()).isEqualTo(4);
        assertThat(r.resolved()).isEqualTo(4);
        assertThat(TextFiles.read(paths.findingsMd(TestSupport.FEATURE))).contains("Open: 4, resolved: 4");

        // the old contract returns: the resolved ones open again with their old IDs
        TestSupport.pin(repo, yaml);
        ContractCheck.Result back = check.run(TestSupport.FEATURE);
        assertThat(back.findings()).hasSize(8).allMatch(x -> x.status.equals("open"));
        assertThat(back.findings().stream().collect(Collectors.toMap(Finding::key, x -> x.id))).isEqualTo(ids);
    }

    @Test
    void newDeviationsGetTheNextId() throws IOException {
        check.run(TestSupport.FEATURE);
        TestSupport.pin(repo, yaml.replace("type: string\n          format: date-time", "type: string\n          format: date"));
        ContractCheck.Result r = check.run(TestSupport.FEATURE);
        assertThat(r.findings()).hasSize(9);
        Finding added = r.findings().get(8);
        assertThat(added.id).isEqualTo("F-009");
        assertThat(added.kind).isEqualTo("format");
        assertThat(added.design.rowKey).isEqualTo("createdAt");
        assertThat(added.message).contains("format date-time in the design").contains("format date in the contract");
    }

    @Test
    void otherStatusesAndUnknownKeysSurviveARerun() throws IOException {
        check.run(TestSupport.FEATURE);
        JsonNode j = Json.readTree(paths.findingsJson(TestSupport.FEATURE));
        String text = TextFiles.read(paths.findingsJson(TestSupport.FEATURE))
                .replaceFirst("\"status\": \"open\"", "\"status\": \"stale\"")
                .replaceFirst("\"id\": \"F-001\",", "\"id\": \"F-001\",\n      \"note\": \"kept\",");
        TextFiles.write(paths.findingsJson(TestSupport.FEATURE), text);
        check.run(TestSupport.FEATURE);
        JsonNode after = Json.readTree(paths.findingsJson(TestSupport.FEATURE));
        assertThat(j.get("findings").get(0).has("note")).isFalse();
        assertThat(after.get("findings").get(0).get("note").asText()).isEqualTo("kept");
        assertThat(after.get("findings").get(0).get("status").asText()).isEqualTo("stale");
    }

    @Test
    void recordsTheCheckInTheState() {
        check.run(TestSupport.FEATURE);
        FeatureState s = new StateStore(repo, TestSupport.CLOCK).read(TestSupport.FEATURE);
        assertThat(s.contract.name).isEqualTo("orders-api");
        assertThat(s.contract.checkedSha256).isEqualTo(s.contract.pinnedSha256).isNotNull();
        assertThat(s.history).extracting(h -> h.event).contains("check.contract");
        assertThat(ContractCheck.isUpToDate(repo, TestSupport.FEATURE)).isTrue();
    }

    @Test
    void isUpToDateOnlyForThePinnedContract() throws IOException {
        assertThat(ContractCheck.isUpToDate(repo, TestSupport.FEATURE)).isFalse();
        check.run(TestSupport.FEATURE);
        assertThat(ContractCheck.isUpToDate(repo, TestSupport.FEATURE)).isTrue();
        TestSupport.pin(repo, yaml + "# new\n");
        assertThat(ContractCheck.isUpToDate(repo, TestSupport.FEATURE)).isFalse();
        assertThat(ContractCheck.readFindings(repo, TestSupport.FEATURE).findings).hasSize(8);
    }

    @Test
    void failsClearlyWithoutAPinOrADesign(@TempDir Path other) throws IOException {
        ContractCheck bare = new ContractCheck(other, TestSupport.CLOCK);
        assertThatThrownBy(() -> bare.run("order-status")).isInstanceOfSatisfying(AisdlcException.class, e -> {
            assertThat(e.exitCode()).isEqualTo(2);
            assertThat(e.getMessage()).contains("no pinned contract");
        });
        TestSupport.pin(other, yaml);
        assertThatThrownBy(() -> bare.run("order-status")).isInstanceOfSatisfying(AisdlcException.class, e -> {
            assertThat(e.exitCode()).isEqualTo(2);
            assertThat(e.getMessage()).contains("aisdlc ingest");
        });
    }

    @Test
    void refusesAPinnedFileThatChangedAfterThePin() throws IOException {
        Path pinned = paths.contractFile("orders-api");
        Files.writeString(pinned, TextFiles.read(pinned) + "# edited by hand\n");
        assertThatThrownBy(() -> check.run(TestSupport.FEATURE)).isInstanceOf(AisdlcException.class)
                .hasMessageContaining("changed after it was pinned");
    }

    @Test
    void failsWhenTheDesignHasNoFinalMapping() throws IOException {
        Path manifest = paths.designManifest(TestSupport.FEATURE);
        Files.writeString(manifest, TextFiles.read(manifest).replace("\"API field\"", "\"Field\""));
        assertThatThrownBy(() -> check.run(TestSupport.FEATURE)).isInstanceOfSatisfying(AisdlcException.class, e -> {
            assertThat(e.exitCode()).isEqualTo(1);
            assertThat(e.getMessage()).contains("no table whose header starts with 'API field'");
        });
    }
}
