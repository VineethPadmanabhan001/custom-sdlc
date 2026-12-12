package aisdlc.contract;

import aisdlc.core.Clock;
import aisdlc.core.Config;
import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import aisdlc.ingest.IngestService;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Map;

/** Helpers shared by the contract tests. */
final class TestSupport {

    static final String DOCX = "order-status-api-design.docx";
    static final String YAML = "orders-api.yaml";
    static final String FEATURE = "order-status";
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-13T10:00:00Z"));

    private TestSupport() {
    }

    static Path resource(String name, Path dir) throws IOException {
        Path target = dir.resolve(name);
        try (InputStream in = TestSupport.class.getResourceAsStream("/" + name)) {
            if (in == null) {
                throw new IOException("missing test resource " + name);
            }
            Files.createDirectories(dir);
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    static String resourceText(String name) throws IOException {
        try (InputStream in = TestSupport.class.getResourceAsStream("/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** A repo with the feature started and the sample design ingested. */
    static void startAndIngest(Path repo) throws IOException {
        new StateStore(repo, CLOCK).create(FeatureState.create(FEATURE, FeatureState.MODE_FULL, CLOCK));
        new IngestService(repo, CLOCK).ingest(resource(DOCX, repo.resolve("input")), FEATURE);
    }

    /** Writes the contract text to a file and pins it. */
    static ContractPin.Result pin(Path repo, String yamlText) throws IOException {
        Path file = repo.resolve("input").resolve(YAML);
        Files.createDirectories(file.getParent());
        Files.writeString(file, yamlText, StandardCharsets.UTF_8);
        return new ContractPin(repo, CLOCK).pin(file, null, FEATURE);
    }

    /** A config with only the given contract-test mode ({@code on}, {@code report}, {@code off}); every other key is a default. */
    static Config config(String tests) {
        return Config.of(Map.of("contract", Map.of("tests", tests)), Map.of(), Map.of());
    }

    static Config config() {
        return config("on");
    }

    static final String CLARIFICATIONS = """
            # Clarifications: order-status

            ## Deviations from the contract

            ### D-001: Field orderId; the contract has orderNumber
            - Findings: F-001
            - Questions: GQ-003
            - Owner: API designers
            - Side: design
            - Build: orderId
            - Contract says: orderNumber

            ### D-002: customerReference is mandatory
            - Findings: F-005
            - Questions: GQ-004
            - Owner: API designers
            - Side: design
            - Build: required

            ### D-003: Assumed carrier name
            - Findings: F-003
            - Questions: GQ-005
            - Owner: BA
            - Side: assumption

            ### D-004: The contract is right
            - Questions: GQ-006
            - Owner: Developer
            - Side: contract

            ### D-005: No owner
            - Questions: GQ-007
            - Side: design

            ### D-006: Assumption without a question
            - Owner: BA
            - Side: assumption
            """;

    static final String PATCH_C1 = """
              - deviation: D-001
                locations:
                  - /components/schemas/OrderStatus/properties/orderNumber
                  - /components/schemas/OrderStatus/properties/orderId
                  - /components/schemas/OrderStatus/required
                  - /paths/~1v1~1orders~1{orderNumber}~1status
                  - /paths/~1v1~1orders~1{orderId}~1status
                ops:
                  - { op: move, from: /components/schemas/OrderStatus/properties/orderNumber, path: /components/schemas/OrderStatus/properties/orderId }
                  - { op: test, path: /components/schemas/OrderStatus/required/0, value: orderNumber }
                  - { op: replace, path: /components/schemas/OrderStatus/required/0, value: orderId }
                  - { op: move, from: "/paths/~1v1~1orders~1{orderNumber}~1status", path: "/paths/~1v1~1orders~1{orderId}~1status" }
                  - { op: replace, path: "/paths/~1v1~1orders~1{orderId}~1status/get/parameters/0/name", value: orderId }
            """;

    static final String PATCH_C5 = """
              - deviation: D-002
                locations:
                  - /components/schemas/OrderStatus/required
                ops:
                  - { op: add, path: /components/schemas/OrderStatus/required/-, value: customerReference }
            """;

    static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    /** Writes {@code clarifications.md} and the patch file of the feature; the patches are YAML list items under {@code patches:}. */
    static void writePatches(Path repo, String... patchItems) throws IOException {
        Paths p = new Paths(repo);
        write(p.clarificationsMd(FEATURE), CLARIFICATIONS);
        write(p.deviationPatches(FEATURE), "patches:\n" + String.join("", patchItems));
    }
}
