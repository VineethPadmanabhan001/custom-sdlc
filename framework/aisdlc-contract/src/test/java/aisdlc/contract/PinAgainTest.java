package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Section 10.4: pinning a newer contract applies the active entries again. */
class PinAgainTest {

    @TempDir
    Path repo;

    Paths paths;
    String v1;

    @BeforeEach
    void setUp() throws IOException {
        paths = new Paths(repo);
        new StateStore(repo, TestSupport.CLOCK).create(FeatureState.create(TestSupport.FEATURE, "full", TestSupport.CLOCK));
        v1 = TestSupport.resourceText(TestSupport.YAML);
        TestSupport.pin(repo, v1);
        TestSupport.writePatches(repo, TestSupport.PATCH_C1, TestSupport.PATCH_C5);
        new DeviationPatchService(repo, TestSupport.CLOCK, TestSupport.config()).accept(TestSupport.FEATURE, "S-1", null);
    }

    private ContractPin.Result pinAgain(String text) throws IOException {
        Path file = repo.resolve("input").resolve(TestSupport.YAML);
        Files.writeString(file, text, StandardCharsets.UTF_8);
        return new ContractPin(repo, TestSupport.CLOCK, TestSupport.config()).pin(file, null, TestSupport.FEATURE);
    }

    private DeviationsFile entries() {
        return DeviationsFile.read(paths.deviationsFile());
    }

    @Test
    void samePinnedFileKeepsEveryEntryAndRegeneratesTheEffectiveFile() throws IOException {
        ContractPin.Result r = pinAgain(v1);
        assertThat(r.deviations().kept()).containsExactly("order-status/D-001", "order-status/D-002");
        assertThat(r.deviations().incorporated()).isEmpty();
        assertThat(entries().deviations.values()).allMatch(DeviationsFile.Entry::isActive);
        assertThat(Json.readYamlTree(paths.effectiveContract("orders-api")).at("/components/schemas/OrderStatus/required").get(0).asText())
                .isEqualTo("orderId");
    }

    @Test
    void anEntryTheNewContractAlreadyHasBecomesIncorporatedAndTheOthersAreKept() throws IOException {
        // the API designers renamed orderNumber to orderId, but did not make customerReference required
        ContractPin.Result r = pinAgain(v1.replace("orderNumber", "orderId"));
        assertThat(r.deviations().incorporated()).containsExactly("order-status/D-001");
        assertThat(r.deviations().kept()).containsExactly("order-status/D-002");
        assertThat(r.deviations().conflicts()).isEmpty();
        assertThat(entries().deviations.get("order-status/D-001").status).isEqualTo("incorporated");
        assertThat(entries().deviations.get("order-status/D-002").status).isEqualTo("active");
        JsonNode eff = Json.readYamlTree(paths.effectiveContract("orders-api"));
        assertThat(eff.at("/components/schemas/OrderStatus/required")).extracting(JsonNode::asText)
                .containsExactly("orderId", "status", "createdAt", "customerReference");
        assertThat(eff.at("/paths").fieldNames()).toIterable().containsExactly("/v1/orders/{orderId}/status");
        assertThat(new StateStore(repo).read(TestSupport.FEATURE).contract.effectiveSha256)
                .isEqualTo(aisdlc.core.Ids.sha256(paths.effectiveContract("orders-api")));
    }

    @Test
    void whenNothingIsLeftActiveTheEffectiveContractEqualsThePinnedOne() throws IOException {
        String caughtUp = v1.replace("orderNumber", "orderId").replace("required: [orderId, status, createdAt]",
                "required: [orderId, status, createdAt, customerReference]");
        ContractPin.Result r = pinAgain(caughtUp);
        assertThat(r.deviations().incorporated()).containsExactly("order-status/D-001", "order-status/D-002");
        assertThat(r.deviations().kept()).isEmpty();
        assertThat(Json.readYamlTree(paths.effectiveContract("orders-api"))).isEqualTo(Json.readYamlTree(paths.contractFile("orders-api")));
        assertThat(entries().active()).isEmpty();
        assertThat(entries().deviations).hasSize(2);
    }

    @Test
    void aPatchThatNoLongerAppliesBecomesAConflictAndAFinding() throws IOException {
        // the new contract has no "orderNumber" in required[0], so D-001's test op fails; D-002 still applies
        ContractPin.Result r = pinAgain(v1.replace("required: [orderNumber, status, createdAt]", "required: [status, createdAt]"));
        assertThat(r.deviations().conflicts()).containsOnlyKeys("order-status/D-001");
        assertThat(r.deviations().conflicts().get("order-status/D-001")).contains("patch order-status/D-001");
        assertThat(r.deviations().kept()).containsExactly("order-status/D-002");
        assertThat(entries().deviations.get("order-status/D-001").status).isEqualTo("conflict");

        FindingsFile findings = FindingsFile.read(paths.findingsJson(TestSupport.FEATURE));
        assertThat(findings.findings).hasSize(1);
        Finding f = findings.findings.get(0);
        assertThat(f.kind).isEqualTo("patch-conflict");
        assertThat(f.id).isEqualTo("F-001");
        assertThat(f.status).isEqualTo("open");
        assertThat(f.design.rowKey).isEqualTo("D-001");
        assertThat(f.message).contains("order-status/D-001").contains("API designers");
        assertThat(f.extra()).containsEntry("deviation", "order-status/D-001");
        assertThat(paths.findingsMd(TestSupport.FEATURE)).exists();

        // the effective file has only D-002 applied
        JsonNode eff = Json.readYamlTree(paths.effectiveContract("orders-api"));
        assertThat(eff.at("/components/schemas/OrderStatus/required")).extracting(JsonNode::asText)
                .containsExactly("status", "createdAt", "customerReference");
    }

    @Test
    void aSecondPinWithTheSameConflictKeepsOneFindingAndCheckContractDoesNotResolveIt() throws IOException {
        String broken = v1.replace("required: [orderNumber, status, createdAt]", "required: [status, createdAt]");
        pinAgain(broken);
        pinAgain(broken);
        // a conflict entry is no longer active, so the second pin does not look at it again
        assertThat(FindingsFile.read(paths.findingsJson(TestSupport.FEATURE)).findings).hasSize(1);
        // a later "check contract" run keeps the finding open
        FindingsFile earlier = FindingsFile.read(paths.findingsJson(TestSupport.FEATURE));
        java.util.List<Finding> merged = FindingsFile.merge(earlier.findings, java.util.List.of());
        assertThat(merged).hasSize(1);
        assertThat(merged.get(0).status).isEqualTo("open");
    }

    @Test
    void aPatchThatLeavesAnInvalidContractIsAConflict() throws IOException {
        // the new contract is the same, but D-002 is replaced by an entry whose result is invalid only on the new file
        DeviationsFile f = entries();
        f.deviations.remove("order-status/D-001");
        DeviationsFile.Entry e = f.deviations.get("order-status/D-002");
        e.locations = java.util.List.of("/paths");
        e.ops = java.util.List.of(Json.parse("{\"op\":\"remove\",\"path\":\"/paths\"}"));
        f.write(paths.deviationsFile());
        ContractPin.Result r = pinAgain(v1);
        assertThat(r.deviations().conflicts()).containsOnlyKeys("order-status/D-002");
        assertThat(r.deviations().conflicts().get("order-status/D-002")).contains("no 'paths' object");
    }

    @Test
    void withNoDeviationsFileAPinReportsNone() throws IOException {
        Files.delete(paths.deviationsFile());
        assertThat(pinAgain(v1).deviations()).isNull();
    }
}
