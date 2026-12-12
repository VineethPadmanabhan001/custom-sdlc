package aisdlc.contract;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.contract.cli.ContractCommand;
import aisdlc.core.AisdlcException;
import aisdlc.core.FeatureState;
import aisdlc.core.Json;
import aisdlc.core.Paths;
import aisdlc.core.StateStore;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** {@code contract effective} and {@code contract setup} through Picocli, with the real platform folder. */
class ContractCommands1bTest {

    @TempDir
    Path repo;

    record Run(int exit, String out, String error) {
    }

    @BeforeEach
    void setUp() throws IOException {
        System.setProperty("AISDLC_HOME", ContractSetupTest.PLATFORM.toString());
        TestSupport.pin(repo, TestSupport.resourceText(TestSupport.YAML));
        TestSupport.write(repo.resolve("pom.xml"), ContractSetupTest.POM);
        TestSupport.write(repo.resolve("src/main/java/com/example/orders/OrdersApplication.java"), ContractSetupTest.APP);
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
    }

    private Run run(String... args) {
        CommandLine cmd = new CommandLine(new ContractCommand());
        StringWriter out = new StringWriter();
        cmd.setOut(new PrintWriter(out));
        cmd.setErr(new PrintWriter(new StringWriter()));
        StringBuilder error = new StringBuilder();
        cmd.setExecutionExceptionHandler((ex, c, pr) -> {
            if (ex instanceof AisdlcException a) {
                error.append(a.getMessage());
                return a.exitCode();
            }
            throw ex;
        });
        String[] all = new String[args.length + 2];
        System.arraycopy(args, 0, all, 0, args.length);
        all[args.length] = "--repo";
        all[args.length + 1] = repo.toString();
        return new Run(cmd.execute(all), out.toString(), error.toString());
    }

    @Test
    void effectiveWritesTheFileAndSaysWhatWasApplied() throws IOException {
        new StateStore(repo, TestSupport.CLOCK).create(FeatureState.create(TestSupport.FEATURE, "full", TestSupport.CLOCK));
        TestSupport.writePatches(repo, TestSupport.PATCH_C5);
        new DeviationPatchService(repo, TestSupport.CLOCK, TestSupport.config()).accept(TestSupport.FEATURE, null, null);
        Run r = run("effective");
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("Wrote docs/aisdlc/contract/orders-api.effective.yaml").contains("applied: order-status/D-002");
        assertThat(new StateStore(repo).read(TestSupport.FEATURE).contract.effectiveSha256).isNotNull();
    }

    @Test
    void effectiveJsonAndTheNoPatchCase() {
        Run r = run("effective", "--json");
        assertThat(r.exit()).isZero();
        JsonNode j = Json.parse(r.out());
        assertThat(j.get("written").asBoolean()).isTrue();
        assertThat(j.get("mode").asText()).isEqualTo("on");
        assertThat(j.get("applied")).isEmpty();
        assertThat(run("effective").out()).contains("none (it equals the pinned contract)");
    }

    @Test
    void effectiveWithNoPinExitsWithTwo() throws IOException {
        java.nio.file.Files.delete(new Paths(repo).pinFile());
        Run r = run("effective");
        assertThat(r.exit()).isEqualTo(2);
        assertThat(r.error()).contains("no pinned contract");
    }

    @Test
    void setupPrintsWhatItDid() {
        Run r = run("setup");
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("Contract-test setup for module  (package com.example.orders.contract, mode on)")
                .contains("pom.xml: validator dependency added, version property added")
                .contains("created: src/test/java/com/example/orders/contract/ContractTestBase.java")
                .contains("created: src/test/resources/aisdlc-contract.properties")
                .contains("contract: docs/aisdlc/contract/orders-api.effective.yaml");
        Run again = run("setup", "--json");
        JsonNode j = Json.parse(again.out());
        assertThat(j.get("dependencyAdded").asBoolean()).isFalse();
        assertThat(j.get("files").get(0).get("action").asText()).isEqualTo("unchanged");
        assertThat(ContractSetup.isPresent(repo)).isTrue();
    }

    @Test
    void setupWithAModuleOption() throws IOException {
        java.nio.file.Files.delete(repo.resolve("pom.xml"));
        java.nio.file.Files.delete(repo.resolve("src/main/java/com/example/orders/OrdersApplication.java"));
        TestSupport.write(repo.resolve("svc/pom.xml"), ContractSetupTest.POM);
        TestSupport.write(repo.resolve("svc/src/main/java/com/example/orders/OrdersApplication.java"), ContractSetupTest.APP);
        Run r = run("setup", "--module", "svc");
        assertThat(r.exit()).isZero();
        assertThat(r.out()).contains("module svc").contains("created: svc/src/test/resources/aisdlc-contract.properties");
    }

    @Test
    void theBareCommandListsTheNewSubcommands() {
        Run r = run();
        assertThat(r.exit()).isEqualTo(2);
        assertThat(new CommandLine(new ContractCommand()).getSubcommands()).containsKeys("pin", "effective", "setup");
    }
}
