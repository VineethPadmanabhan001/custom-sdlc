package aisdlc.evals.sdk;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Json;
import aisdlc.evals.Main;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The command line of sdk-run and snapshot, and what must stay out of the UI jar. No model, no CLI. */
class SdkRunCommandTest {

    @TempDir
    Path tmp;

    private int run(StringWriter out, StringWriter err, String... args) {
        return Main.run(args, new PrintWriter(out), new PrintWriter(err));
    }

    private Path workspace() throws IOException {
        Path ws = tmp.resolve("ws");
        Files.createDirectories(ws.resolve(".git"));
        return ws;
    }

    @Test
    void theHelpListsEveryOptionOfTheSpec() {
        StringWriter out = new StringWriter();
        assertThat(run(out, new StringWriter(), "sdk-run", "--help")).isZero();
        assertThat(out.toString()).contains("--workspace", "--feature", "--plugin-dir", "--stage", "--batch", "--answers", "--allow",
                "--out", "--max-sessions", "--max-cost", "--key", "--cli-path", "--timeout-minutes");
        StringWriter main = new StringWriter();
        run(main, new StringWriter(), "--help");
        assertThat(main.toString()).contains("sdk-run", "snapshot", "parity", "grade-build");
    }

    @Test
    void wrongArgumentsExitTwoAndStartNothing() throws Exception {
        Path ws = workspace();
        Path plugin = Files.createDirectories(tmp.resolve("plugin"));
        StringWriter err = new StringWriter();
        String[] base = {"sdk-run", "--workspace", ws.toString(), "--feature", "order-status", "--plugin-dir", plugin.toString(),
                "--out", tmp.resolve("out").toString()};
        assertThat(run(new StringWriter(), err, concat(base, "--stage", "build"))).isEqualTo(2);
        assertThat(err.toString()).contains("--stage is grill, clarify or a stage number");
        assertThat(run(new StringWriter(), err, concat(base, "--allow", "write(src/**)"))).isEqualTo(2);
        assertThat(run(new StringWriter(), err, concat(base, "--timeout-minutes", "0"))).isEqualTo(2);
        assertThat(run(new StringWriter(), err, concat(base, "--max-sessions", "-1"))).isEqualTo(2);
        assertThat(run(new StringWriter(), err, concat(base, "--answers", tmp.resolve("missing.yaml").toString()))).isEqualTo(2);
        assertThat(run(new StringWriter(), err, new String[] {"sdk-run", "--workspace", tmp.resolve("none").toString(), "--feature",
                "order-status", "--plugin-dir", plugin.toString(), "--out", tmp.resolve("out").toString()})).isEqualTo(2);
        assertThat(run(new StringWriter(), err, new String[] {"sdk-run", "--workspace", ws.toString(), "--feature", "order-status",
                "--plugin-dir", tmp.resolve("no-plugin").toString(), "--out", tmp.resolve("out").toString()})).isEqualTo(2);
        assertThat(run(new StringWriter(), err, new String[] {"sdk-run", "--feature", "order-status"})).isEqualTo(2);
        assertThat(tmp.resolve("out")).as("nothing was started or written").doesNotExist();
    }

    private static String[] concat(String[] a, String... b) {
        String[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    @Test
    void snapshotCopiesWhatTheRunLeftAndLeavesOutWhatIsMissing() throws Exception {
        Path ws = tmp.resolve("repo");
        Path feature = ws.resolve("docs/aisdlc/order-status");
        Files.createDirectories(feature);
        Files.createDirectories(ws.resolve(".aisdlc/local/briefs"));
        Files.createDirectories(ws.resolve(".aisdlc/local/activity"));
        Files.writeString(feature.resolve("questions.json"), "{\"schema\":1}");
        Files.writeString(ws.resolve(".aisdlc/local/briefs/0123456789abcdef.md"), "the brief");
        Files.writeString(ws.resolve(".aisdlc/local/order-status.json"), Json.compact(java.util.Map.of("history", List.of(
                java.util.Map.of("event", "step.issued", "detail", java.util.Map.of("kind", "ask", "brief", "not-this.md")),
                java.util.Map.of("event", "step.issued", "detail", java.util.Map.of("kind", "agent", "agent", "aisdlc:griller",
                        "brief", ".aisdlc/local/briefs/0123456789abcdef.md"))))));
        Files.writeString(ws.resolve(".aisdlc/local/activity/tools.jsonl"), "{}\n");

        Path to = tmp.resolve("out/run");
        StringWriter out = new StringWriter();
        assertThat(run(out, new StringWriter(), "snapshot", "--workspace", ws.toString(), "--feature", "order-status", "--to",
                to.toString())).isZero();
        assertThat(out.toString()).contains("questions.json", "state.json", "brief.md", "tools.jsonl", "workspace.txt");
        assertThat(to.resolve("brief.md")).hasContent("the brief");
        assertThat(to.resolve("questions.json")).isRegularFile();
        assertThat(to.resolve("findings.json")).as("a file the workspace lacks is left out").doesNotExist();
        assertThat(to.resolve("questions.md")).doesNotExist();
        assertThat(Files.readString(to.resolve("workspace.txt")).strip()).isEqualTo(ws.toAbsolutePath().normalize().toString());
        assertThat(to.resolve("git-status.txt")).as("git status of a folder that is no repo is noted").isRegularFile();
    }

    @Test
    void aBriefOutsideTheWorkspaceIsNotCopied() throws Exception {
        Path ws = tmp.resolve("repo");
        Files.createDirectories(ws.resolve(".aisdlc/local"));
        Files.writeString(tmp.resolve("secret.md"), "secret");
        Files.writeString(ws.resolve(".aisdlc/local/order-status.json"), Json.compact(java.util.Map.of("history", List.of(
                java.util.Map.of("event", "step.issued", "detail", java.util.Map.of("kind", "agent", "brief", "../secret.md"))))));
        List<String> written = RunSnapshot.take(ws, "order-status", tmp.resolve("snap"), null);
        assertThat(written).doesNotContain("brief.md").contains("state.json");
        assertThat(tmp.resolve("snap/brief.md")).doesNotExist();
        assertThat(tmp.resolve("snap/git-status.txt")).as("no process runner, no git status").doesNotExist();
    }

    // ---- the evals' classes stay out of the UI ----

    @Test
    void theUiModuleDoesNotDependOnTheEvalsAndHoldsNoClassOfThem() throws Exception {
        Path ui = Path.of("..", "aisdlc-ui");
        assertThat(ui.resolve("pom.xml")).as("the UI module").isRegularFile();
        assertThat(Files.readString(ui.resolve("pom.xml"))).doesNotContain("aisdlc-evals");
        try (var files = Files.walk(ui)) {
            List<Path> sources = files.filter(p -> p.toString().endsWith(".java") || p.toString().endsWith(".xml"))
                    .filter(p -> !p.toString().contains("target")).toList();
            assertThat(sources).isNotEmpty();
            for (Path p : sources) {
                assertThat(Files.readString(p)).as(p.toString()).doesNotContain("aisdlc.evals").doesNotContain("EvalPermissionBroker");
            }
        }
    }

    @Test
    void theEvalsModuleUsesTheRunnerAndTheLegacyAdapterAndNotTheUi() throws Exception {
        String pom = Files.readString(Path.of("pom.xml"));
        assertThat(pom).contains("aisdlc-copilot-legacy").contains("aisdlc-runner").doesNotContain("aisdlc-ui");
    }
}
