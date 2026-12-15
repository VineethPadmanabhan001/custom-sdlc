package aisdlc.cli;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Git;
import aisdlc.core.Json;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Slice 2, step 6 (DD-30; WP65): {@code aisdlc start <f> --linked-to <home repo path>#<home feature>} and
 * {@code aisdlc needs done <task> [--reason]} through {@link Main}, in two temp repos with the test's own user home.
 */
class LinkedCommandsTest {

    @TempDir
    Path tmp;

    Path homeRepo;
    Path libRepo;
    String out;
    String err;

    @BeforeEach
    void setUp() throws IOException {
        homeRepo = repo("home");
        libRepo = repo("util-x");
        Path platform = tmp.resolve("platform");
        copyTree(Path.of(System.getProperty("basedir", ".")).resolve("../platform").normalize(), platform);
        Path yaml = platform.resolve("platform.yaml");
        // the powershell form needs no jar, and this test does not run from one
        Files.writeString(yaml, Files.readString(yaml).replace("form: java ", "form: powershell "));
        System.setProperty("AISDLC_HOME", platform.toString());
        System.setProperty("AISDLC_USER_HOME", tmp.resolve("user-home").toString());
    }

    @AfterEach
    void tearDown() {
        System.clearProperty("AISDLC_HOME");
        System.clearProperty("AISDLC_USER_HOME");
    }

    private Path repo(String name) throws IOException {
        Path r = tmp.resolve(name);
        Git git = Git.init(r);
        Files.writeString(r.resolve("README.md"), "# " + name + "\n");
        git.add("README.md");
        git.commit("initial");
        return r;
    }

    private static void copyTree(Path from, Path to) throws IOException {
        try (Stream<Path> s = Files.walk(from)) {
            for (Path p : s.toList()) {
                Path target = to.resolve(from.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(p, target);
                }
            }
        }
    }

    private int run(Path repo, String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--repo");
        all.add(repo.toString());
        StringWriter o = new StringWriter();
        StringWriter e = new StringWriter();
        int code = Main.run(all.toArray(new String[0]), new PrintWriter(o), new PrintWriter(e));
        out = o.toString();
        err = e.toString();
        return code;
    }

    @Test
    void startLinkedToAHomeFeatureAndConfirmANeedByHand() throws IOException {
        assertThat(run(homeRepo, "start", "order-status")).as(err).isZero();
        Path homeFeature = homeRepo.resolve("docs/aisdlc/order-status");
        Files.writeString(homeFeature.resolve("clarifications.md"), """
                # Clarifications: order-status

                ## Technical requirements

                ### TR-01: Carrier codes are parsed in a shared library
                - Statement: A new library parses carrier codes.
                - Source: DN-001
                - Status: agreed
                - Repo: util-x
                """);

        // a home that does not exist is refused, and nothing is started
        assertThat(run(libRepo, "start", "util-x", "--linked-to", homeRepo + "#no-such-feature")).isEqualTo(2);
        assertThat(err).contains("has no feature no-such-feature");
        assertThat(libRepo.resolve(".aisdlc/local/util-x.json")).doesNotExist();

        assertThat(run(libRepo, "start", "util-x", "--linked-to", homeRepo + "#order-status")).as(err).isZero();
        assertThat(out).contains("Started feature util-x", "linked to: " + homeRepo + "#order-status",
                "input source linked-order-status");
        JsonNode state = Json.readTree(libRepo.resolve(".aisdlc/local/util-x.json"));
        assertThat(state.path("link").path("homeFeature").asText()).isEqualTo("order-status");
        assertThat(state.path("link").path("homeRepo").asText()).isEqualTo(homeRepo.toString());
        assertThat(libRepo.resolve("docs/aisdlc/util-x/inputs/linked-order-status/manifest.json")).exists();
        assertThat(run(libRepo, "input", "list", "--json")).as(err).isZero();
        assertThat(out).contains("linked-order-status", "technical");
        // --make-folder takes no link: the start that follows does
        assertThat(run(libRepo, "start", "other", "--mode", "quick", "--make-folder", "--linked-to",
                homeRepo + "#order-status")).isEqualTo(2);

        // needs done: human-only; an unknown task, or one with no Needs, is refused
        assertThat(run(homeRepo, "needs")).isEqualTo(2);
        assertThat(run(homeRepo, "needs", "done", "P1-T1")).isEqualTo(2);
        assertThat(err).contains("plan.md has no task P1-T1");
        Files.writeString(homeFeature.resolve("plan.md"), """
                # Plan: order-status

                ## Phases

                ### P1: The lookup

                - [ ] P1-T1: Use the carrier library
                  - Files: src/main/java/**
                  - Requirements: TR-01
                  - Relies on: none
                  - Tests: CarrierTest
                  - Needs: util-x#P1, util-x#released
                - [ ] P1-T2: Another task
                  - Files: src/main/java/**
                  - Requirements: none
                  - Relies on: none
                  - Tests: OtherTest
                """);
        assertThat(run(homeRepo, "needs", "done", "P1-T2")).isEqualTo(2);
        assertThat(err).contains("has no Needs line");
        assertThat(run(homeRepo, "needs", "done", "P1-T1", "--reason", "util-x 1.0.0 is on the feed", "--json"))
                .as(err).isZero();
        JsonNode r = Json.parse(out);
        assertThat(r.path("task").asText()).isEqualTo("P1-T1");
        assertThat(r.path("message").asText()).contains("Confirmed the needs of P1-T1: util-x#P1, util-x#released");
        JsonNode home = Json.readTree(homeRepo.resolve(".aisdlc/local/order-status.json"));
        assertThat(home.path("needs")).hasSize(2);
        assertThat(home.path("needs").get(1).path("need").asText()).isEqualTo("util-x#released");
        assertThat(run(homeRepo, "needs", "done", "P1-T1")).isZero();
        assertThat(out).contains("confirmed already");

        // check plan: util-x is a known linked feature (repos.json of the test's user home); ghost only warns
        assertThat(run(homeRepo, "check", "plan", "--json")).as(err).isEqualTo(1); // the plan lacks its other sections
        assertThat(out).doesNotContain("needs-unknown");
        Files.writeString(homeFeature.resolve("plan.md"), Files.readString(homeFeature.resolve("plan.md"))
                + "- [ ] P1-T3: A third task\n  - Files: src/main/java/**\n  - Requirements: none\n  - Relies on: none\n"
                + "  - Tests: ThirdTest\n  - Needs: ghost#P1\n");
        assertThat(run(homeRepo, "check", "plan", "--json")).as(err).isEqualTo(1);
        JsonNode warnings = Json.parse(out).path("warnings");
        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0).path("code").asText()).isEqualTo("needs-unknown");
        assertThat(warnings.get(0).path("message").asText()).contains("task P1-T3 needs ghost#P1");
        assertThat(Json.parse(out).path("failures").toString()).doesNotContain("needs-");
    }
}
