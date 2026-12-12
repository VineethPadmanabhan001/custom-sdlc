package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Ids;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ContractPinTest {

    @TempDir
    Path repo;

    Paths paths;
    ContractPin pin;
    Path source;

    @BeforeEach
    void setUp() throws IOException {
        paths = new Paths(repo);
        pin = new ContractPin(repo, TestSupport.CLOCK);
        source = TestSupport.resource(TestSupport.YAML, repo.resolve("input"));
    }

    @Test
    void copiesYamlAsIsAndWritesPinJson() throws IOException {
        ContractPin.Result r = pin.pin(source, null, null);
        assertThat(r.name()).isEqualTo("orders-api");
        assertThat(r.file()).isEqualTo("docs/aisdlc/contract/orders-api.yaml");
        assertThat(r.version()).isEqualTo("3.0.3");
        assertThat(r.operations()).isEqualTo(1);
        Path pinned = paths.contractFile("orders-api");
        assertThat(TextFiles.read(pinned)).isEqualTo(TestSupport.resourceText(TestSupport.YAML).replace("\r\n", "\n"));
        assertThat(Ids.sha256(pinned)).isEqualTo(r.sha256());

        JsonNode j = Json.readTree(paths.pinFile());
        assertThat(j.fieldNames()).toIterable().containsExactly("source", "file", "sha256", "pinnedAt");
        assertThat(j.get("source").get("kind").asText()).isEqualTo("local");
        assertThat(j.get("source").get("path").asText()).endsWith("/input/orders-api.yaml").doesNotContain("\\");
        assertThat(j.get("file").asText()).isEqualTo("orders-api.yaml");
        assertThat(j.get("sha256").asText()).isEqualTo(r.sha256());
        assertThat(j.get("pinnedAt").asText()).isEqualTo("2026-12-13T10:00:00Z");
        assertThat(pin.verify()).isEmpty();
    }

    @Test
    void convertsJsonToYamlAndKeepsTheContent() throws IOException {
        JsonNode tree = Json.parseYaml(TestSupport.resourceText(TestSupport.YAML));
        Path json = repo.resolve("input").resolve("Orders API.json");
        Files.writeString(json, Json.pretty(tree), StandardCharsets.UTF_8);
        ContractPin.Result r = pin.pin(json, "orders", null);
        assertThat(r.name()).isEqualTo("orders");
        Path pinned = paths.contractFile("orders");
        assertThat(TextFiles.read(pinned)).doesNotStartWith("{").contains("openapi: ");
        assertThat(Json.readYamlTree(pinned)).isEqualTo(tree);
        assertThat(pin.verify()).isEmpty();
    }

    @Test
    void theNameComesFromTheFileWhenNotGiven() throws IOException {
        Path odd = repo.resolve("input").resolve("My Orders (v2).yml");
        Files.copy(source, odd);
        assertThat(pin.pin(odd, null, null).name()).isEqualTo("My-Orders-v2-");
        assertThat(ContractPin.nameFromFile(repo.resolve("_x.yaml"))).isEqualTo("x");
        assertThatThrownBy(() -> ContractPin.nameFromFile(repo.resolve("___.yaml"))).isInstanceOf(AisdlcException.class);
    }

    @Test
    void badNamesAreRefused() {
        for (String bad : new String[] {"../x", "a/b", "-x", "with space", "x".repeat(65)}) {
            assertThatThrownBy(() -> pin.pin(source, bad, null)).isInstanceOfSatisfying(AisdlcException.class,
                    e -> assertThat(e.exitCode()).isEqualTo(2));
        }
        assertThat(paths.contractDir()).doesNotExist();
    }

    @Test
    void refusesAFileThatIsNotOpenApi() throws IOException {
        Path other = repo.resolve("input").resolve("other.yaml");
        Files.writeString(other, "name: not a contract\nitems: [1, 2]\n");
        assertThatThrownBy(() -> pin.pin(other, null, null)).isInstanceOfSatisfying(AisdlcException.class, e -> {
            assertThat(e.exitCode()).isEqualTo(2);
            assertThat(e.getMessage()).contains("not an OpenAPI 3.0/3.1 or Swagger 2.0 file").contains("neither");
        });
        assertThat(paths.pinFile()).doesNotExist();

        Path broken = repo.resolve("input").resolve("broken.json");
        Files.writeString(broken, "{ not json");
        assertThatThrownBy(() -> pin.pin(broken, null, null)).isInstanceOfSatisfying(AisdlcException.class,
                e -> assertThat(e.exitCode()).isEqualTo(2));
        assertThatThrownBy(() -> pin.pin(repo.resolve("missing.yaml"), null, null)).hasMessageContaining("not found");
    }

    @Test
    void acceptsSwagger2() throws IOException {
        Path sw = repo.resolve("input").resolve("legacy.yaml");
        Files.writeString(sw, "swagger: \"2.0\"\npaths:\n  /a:\n    get:\n      responses:\n        \"200\":\n          description: ok\n");
        assertThat(pin.pin(sw, null, null).version()).isEqualTo("2.0");
    }

    @Test
    void recordsThePinInTheFeatureState() {
        StateStore store = new StateStore(repo, TestSupport.CLOCK);
        store.create(FeatureState.create("order-status", "full", TestSupport.CLOCK));
        ContractPin.Result r = pin.pin(source, null, "order-status");
        assertThat(r.stateRecorded()).isTrue();
        FeatureState s = store.read("order-status");
        assertThat(s.contract.name).isEqualTo("orders-api");
        assertThat(s.contract.pinnedSha256).isEqualTo(r.sha256());
        assertThat(s.contract.checkedSha256).isNull();
        assertThat(s.history).extracting(h -> h.event).contains("contract.pin");
    }

    @Test
    void aNewNameClearsTheCheckedHashButTheSameNameKeepsIt() {
        StateStore store = new StateStore(repo, TestSupport.CLOCK);
        store.create(FeatureState.create("order-status", "full", TestSupport.CLOCK));
        pin.pin(source, null, "order-status");
        store.update("order-status", s -> s.contract.checkedSha256 = "abc");
        pin.pin(source, null, "order-status");
        assertThat(store.read("order-status").contract.checkedSha256).isEqualTo("abc");
        pin.pin(source, "orders-v2", "order-status");
        assertThat(store.read("order-status").contract.checkedSha256).isNull();
    }

    @Test
    void withoutStateThePinStillWorks() {
        assertThat(pin.pin(source, null, "order-status").stateRecorded()).isFalse();
    }

    @Test
    void verifyReportsMissingChangedAndBrokenPins() throws IOException {
        assertThat(pin.verify()).singleElement().asString().contains("no pinned contract");
        pin.pin(source, null, null);
        Path pinned = paths.contractFile("orders-api");
        Files.writeString(pinned, TextFiles.read(pinned) + "# edited\n");
        assertThat(pin.verify()).singleElement().asString().contains("changed after it was pinned");
        Files.delete(pinned);
        assertThat(pin.verify()).singleElement().asString().contains("is missing");
        Files.writeString(paths.pinFile(), "{ not json");
        assertThat(pin.verify()).singleElement().asString().contains("pin.json cannot be read");
    }
}
