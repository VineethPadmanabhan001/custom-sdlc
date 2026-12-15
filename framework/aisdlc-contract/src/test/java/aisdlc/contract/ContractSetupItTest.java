package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.Locations;
import aisdlc.core.TextFiles;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Run with {@code -Pit}. Generates the contract-test setup into a small Spring Boot 4.0.7 service, compiles it on JDK 25
 * with a real Maven, offline against the local repository, and runs three scenarios: a conforming call passes, a breaking
 * call fails in {@code on} mode, the same call is recorded and passes in {@code report} mode, and is not judged with {@code off}. JDK 25 comes from the
 * environment variable {@code AISDLC_JDK25} (or the JVM running the test, when it is 25).
 */
@Tag("it")
class ContractSetupItTest {

    static final String PACKAGE_DIR = "src/test/java/com/example/orders/contract/";

    static final String SERVICE_POM = """
            <?xml version="1.0" encoding="UTF-8"?>
            <project xmlns="http://maven.apache.org/POM/4.0.0">
              <modelVersion>4.0.0</modelVersion>
              <parent>
                <groupId>org.springframework.boot</groupId>
                <artifactId>spring-boot-starter-parent</artifactId>
                <version>4.0.7</version>
                <relativePath/>
              </parent>
              <groupId>com.example</groupId>
              <artifactId>orders</artifactId>
              <version>1.0</version>
              <properties>
                <java.version>25</java.version>
              </properties>
              <dependencies>
                <dependency>
                  <groupId>org.springframework.boot</groupId>
                  <artifactId>spring-boot-starter-webmvc</artifactId>
                </dependency>
                <dependency>
                  <groupId>org.springframework.boot</groupId>
                  <artifactId>spring-boot-starter-test</artifactId>
                  <scope>test</scope>
                </dependency>
              </dependencies>
            </project>
            """;

    static final String CONTROLLER = """
            package com.example.orders;

            import org.springframework.web.bind.annotation.GetMapping;
            import org.springframework.web.bind.annotation.PathVariable;
            import org.springframework.web.bind.annotation.RestController;

            @RestController
            public class OrderController {

                @GetMapping(value = "/v1/orders/{orderId}/status", produces = "application/json")
                public String status(@PathVariable("orderId") String orderId) {
                    if (orderId.startsWith("BAD")) {
                        return "{\\"orderId\\":\\"" + orderId + "\\",\\"status\\":42}";
                    }
                    return "{\\"orderId\\":\\"" + orderId + "\\",\\"status\\":\\"SHIPPED\\",\\"createdAt\\":\\"2026-01-15T10:30:00Z\\","
                            + "\\"customerReference\\":\\"C-9\\"}";
                }
            }
            """;

    static String testClass(String name, String body) {
        return """
                package com.example.orders.contract;

                import static org.junit.jupiter.api.Assertions.assertEquals;
                import static org.junit.jupiter.api.Assertions.assertThrows;
                import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

                import com.example.orders.OrderController;
                import org.junit.jupiter.api.Test;
                import org.springframework.test.web.servlet.MockMvc;
                import org.springframework.test.web.servlet.setup.MockMvcBuilders;

                class %s extends ContractTestBase {

                    @Override
                    protected MockMvc mockMvc() {
                        return MockMvcBuilders.standaloneSetup(new OrderController()).build();
                    }

                %s
                }
                """.formatted(name, body);
    }

    static final String CONFORMING = testClass("ConformingTest", """
                @Test
                void knownOrder() throws Exception {
                    var result = call(get("/v1/orders/A-1001/status").header("Authorization", "Bearer test"));
                    assertEquals(200, result.getResponse().getStatus());
                }
            """);

    static final String EXPECTED_VIOLATION = testClass("ExpectedViolationTest", """
                @Test
                void breakingCallIsCaught() {
                    AssertionError e = assertThrows(AssertionError.class,
                            () -> call(get("/v1/orders/BAD-1/status").header("Authorization", "Bearer test")));
                    org.junit.jupiter.api.Assertions.assertTrue(e.getMessage().contains("createdAt"), e.getMessage());
                }
            """);

    static final String BREAKING = testClass("BreakingTest", """
                @Test
                void breakingCall() throws Exception {
                    call(get("/v1/orders/BAD-1/status").header("Authorization", "Bearer test"));
                }
            """);

    @TempDir
    Path repo;

    private Path jdk25() {
        String env = System.getenv("AISDLC_JDK25");
        Path home = env != null && !env.isBlank() ? Path.of(env)
                : System.getProperty("java.specification.version").equals("25") ? Path.of(System.getProperty("java.home")) : null;
        Assumptions.assumeTrue(home != null && Files.isDirectory(home), "set AISDLC_JDK25 to a JDK 25 folder");
        return home;
    }

    private record Mvn(int exit, String output) {
    }

    private Mvn mvn(Path jdk, String... args) throws Exception {
        boolean windows = System.getProperty("os.name").toLowerCase().contains("win");
        String mavenHome = System.getenv("MAVEN_HOME") != null ? System.getenv("MAVEN_HOME") : System.getenv("M2_HOME");
        String exe = mavenHome != null ? Path.of(mavenHome, "bin", windows ? "mvn.cmd" : "mvn").toString() : windows ? "mvn.cmd" : "mvn";
        List<String> cmd = new ArrayList<>(List.of(exe, "-B", "-o", "-ntp"));
        cmd.addAll(List.of(args));
        Path log = repo.resolve("mvn-" + System.nanoTime() + ".log");
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(repo.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        pb.environment().put("JAVA_HOME", jdk.toString());
        Process p = pb.start();
        if (!p.waitFor(8, TimeUnit.MINUTES)) {
            p.descendants().forEach(ProcessHandle::destroyForcibly);
            p.destroyForcibly();
            throw new AssertionError("Maven timed out:\n" + TextFiles.read(log));
        }
        return new Mvn(p.exitValue(), TextFiles.read(log));
    }

    private void prepare(Config config) throws IOException {
        TestSupport.write(repo.resolve("pom.xml"), SERVICE_POM);
        TestSupport.write(repo.resolve("src/main/java/com/example/orders/OrdersApplication.java"), ContractSetupTest.APP);
        TestSupport.write(repo.resolve("src/main/java/com/example/orders/OrderController.java"), CONTROLLER);
        TestSupport.pin(repo, TestSupport.resourceText(TestSupport.YAML));
        TestSupport.writePatches(repo, TestSupport.PATCH_C1, TestSupport.PATCH_C5);
        new DeviationPatchService(repo, TestSupport.CLOCK, config).accept(TestSupport.FEATURE, "S-1", null);
        new ContractSetup(repo, TestSupport.CLOCK, config, Locations.of(ContractSetupTest.PLATFORM, null)).generate(null);
    }

    private List<JsonNode> calls() throws IOException {
        Path file = repo.resolve("target/aisdlc/contract-calls.jsonl");
        assertThat(file).exists();
        List<JsonNode> out = new ArrayList<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) {
                out.add(Json.parse(line));
            }
        }
        return out;
    }

    @Test
    void theGeneratedSetupCompilesOnJdk25AndJudgesCallsAgainstTheEffectiveContract() throws Exception {
        Path jdk = jdk25();
        prepare(TestSupport.config("on"));
        TestSupport.write(repo.resolve(PACKAGE_DIR + "ConformingTest.java"), CONFORMING);
        TestSupport.write(repo.resolve(PACKAGE_DIR + "ExpectedViolationTest.java"), EXPECTED_VIOLATION);
        TestSupport.write(repo.resolve(PACKAGE_DIR + "BreakingTest.java"), BREAKING);

        // 1. a conforming scenario passes against the effective contract (orderId, customerReference), and a breaking one is caught
        Mvn green = mvn(jdk, "clean", "test", "-Dtest=ConformingTest,ExpectedViolationTest");
        assertThat(green.exit()).as(green.output()).isZero();
        List<JsonNode> calls = calls();
        assertThat(calls).hasSize(2);
        JsonNode ok = calls.stream().filter(c -> c.get("path").asText().contains("A-1001")).findFirst().orElseThrow();
        assertThat(ok.get("valid").asBoolean()).isTrue();
        assertThat(ok.get("violations")).isEmpty();
        assertThat(ok.get("method").asText()).isEqualTo("GET");
        assertThat(ok.get("status").asInt()).isEqualTo(200);
        assertThat(ok.get("test").asText()).isEqualTo("com.example.orders.contract.ConformingTest#knownOrder");
        JsonNode bad = calls.stream().filter(c -> c.get("path").asText().contains("BAD-1")).findFirst().orElseThrow();
        assertThat(bad.get("valid").asBoolean()).isFalse();
        assertThat(bad.get("violations").toString()).contains("createdAt");

        // 2. in "on" mode a breaking call fails the build and the message says why
        Mvn red = mvn(jdk, "clean", "test", "-Dtest=BreakingTest");
        assertThat(red.exit()).as(red.output()).isNotZero();
        assertThat(red.output()).contains("does not match the contract").contains("createdAt");

        // 3. in "report" mode the same call is recorded and the build stays green
        new ContractSetup(repo, TestSupport.CLOCK, TestSupport.config("report"), Locations.of(ContractSetupTest.PLATFORM, null)).generate(null);
        assertThat(TextFiles.read(repo.resolve("src/test/resources/aisdlc-contract.properties"))).contains("contract.mode=report");
        Mvn report = mvn(jdk, "clean", "test", "-Dtest=BreakingTest");
        assertThat(report.exit()).as(report.output()).isZero();
        List<JsonNode> recorded = calls();
        assertThat(recorded).hasSize(1);
        assertThat(recorded.get(0).get("valid").asBoolean()).isFalse();
        assertThat(recorded.get(0).get("test").asText()).isEqualTo("com.example.orders.contract.BreakingTest#breakingCall");
        assertThat(recorded.get(0).get("violations").toString()).contains("createdAt");

        // 4. "off": the call is made, nothing is compared and nothing recorded, also without a contract file
        new ContractSetup(repo, TestSupport.CLOCK, TestSupport.config("off"), Locations.of(ContractSetupTest.PLATFORM, null)).generate(null);
        assertThat(TextFiles.read(repo.resolve("src/test/resources/aisdlc-contract.properties"))).contains("contract.mode=off");
        Files.delete(repo.resolve("docs/aisdlc/contract/orders-api.effective.yaml"));
        Mvn off = mvn(jdk, "clean", "test", "-Dtest=BreakingTest");
        assertThat(off.exit()).as(off.output()).isZero();
        assertThat(repo.resolve("target/aisdlc/contract-calls.jsonl")).doesNotExist();
    }
}
