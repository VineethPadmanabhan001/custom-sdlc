package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Each script's {@code -DryRun} prints its commands and runs no model (WP38). The scripts run under PowerShell 7
 * ({@code pwsh -File}, never {@code -ExecutionPolicy Bypass}); a machine without it skips these tests. They use dummy files in a
 * temp folder: nothing starts, and a dry run creates no file.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class ScriptsDryRunTest {

    static final Path GRILL = Path.of("..", "evals", "grill", "Invoke-GrillEval.ps1").toAbsolutePath().normalize();
    static final Path PARITY = Path.of("..", "evals", "parity", "Invoke-ParityEval.ps1").toAbsolutePath().normalize();
    static final Path REPO = Path.of("..", "..").toAbsolutePath().normalize();

    @TempDir
    Path tmp;

    @BeforeAll
    static void needsPwsh() {
        boolean ok;
        try {
            Process p = new ProcessBuilder("pwsh", "-NoProfile", "-Command", "$PSVersionTable.PSVersion.Major").redirectErrorStream(true)
                    .start();
            ok = p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            ok = false;
        }
        assumeTrue(ok, "PowerShell 7 (pwsh) is not available");
    }

    record Result(int code, String text) {
    }

    private static Result pwsh(Path script, List<String> args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("pwsh", "-NoProfile", "-File", script.toString()));
        cmd.addAll(args);
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String text = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("the script did not finish: " + text);
        }
        return new Result(p.exitValue(), text.replaceAll("\u001B\\[[;\\d]*m", ""));
    }

    /** Dummy inputs: a workspace that is a git folder, the CLI, the key, both jars, a platform folder, an answers file. */
    private List<String> grillArgs(String... extra) throws IOException {
        Path ws = Files.createDirectories(tmp.resolve("ws/.git")).getParent();
        Files.writeString(tmp.resolve("copilot.exe"), "");
        Files.writeString(tmp.resolve("key.yaml"), "");
        Files.writeString(tmp.resolve("aisdlc.jar"), "");
        Files.writeString(tmp.resolve("aisdlc-evals.jar"), "");
        Files.createDirectories(tmp.resolve("platform"));
        Files.writeString(tmp.resolve("answers.yaml"), "");
        List<String> a = new ArrayList<>(List.of("-Workspace", ws.toString(), "-CliPath", tmp.resolve("copilot.exe").toString(), "-Key",
                tmp.resolve("key.yaml").toString(), "-Out", tmp.resolve("out").toString(), "-Jar", tmp.resolve("aisdlc.jar").toString(),
                "-GraderJar", tmp.resolve("aisdlc-evals.jar").toString(), "-PlatformHome", tmp.resolve("platform").toString()));
        a.addAll(List.of(extra));
        return a;
    }

    private void nothingMade() {
        assertThat(tmp.resolve("out")).doesNotExist();
        assertThat(tmp.resolve("proot")).doesNotExist();
    }

    // ---- Invoke-GrillEval.ps1 ----

    @Test
    void theGrillScriptsCliRouteDryRunPrintsTheCopilotCommandAndStartsNothing() throws Exception {
        Result r = pwsh(GRILL, grillArgs("-DryRun"));
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text()).contains("dry run, route cli: nothing is started or changed")
                .contains("plugin render --to " + tmp.resolve("out").resolve("plugin"))
                .contains("copilot --no-auto-update -p \"Run the grill skill (from the aisdlc plugin) with the argument --batch.\"")
                .contains("--output-format json").contains("--plugin-dir=" + tmp.resolve("out").resolve("plugin"))
                .contains("--no-ask-user --disable-builtin-mcps").contains("--allow-tool=shell(aisdlc:*) --allow-tool=write")
                .contains("snapshot --workspace").contains(" grade --workspace").contains("GITHUB_COPILOT_PROMPT_MODE_REPO_HOOKS=true")
                .contains("a batch run: one premium request")
                .doesNotContain("sdk-run").doesNotContain("--allow-all-tools").doesNotContain("--max-ai-credits");
        nothingMade();
    }

    @Test
    void theGrillScriptsSdkRouteDryRunPrintsTheSdkRunCommand() throws Exception {
        Result r = pwsh(GRILL, grillArgs("-Route", "sdk", "-MaxCredits", "3", "-DryRun"));
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text()).contains("dry run, route sdk: nothing is started or changed")
                .contains("sdk-run --workspace").contains("--stage grill").contains("--batch")
                .contains("--plugin-dir " + tmp.resolve("out").resolve("plugin")).contains("--allow shell(aisdlc:*) --allow write")
                .contains("--max-sessions 2").contains("--max-cost 3").contains("--key " + tmp.resolve("key.yaml"))
                .contains("--cli-path " + tmp.resolve("copilot.exe")).contains("--out " + tmp.resolve("out"))
                .contains("a batch run: one premium request")
                .doesNotContain("copilot --no-auto-update").doesNotContain("--answers");
        nothingMade();
    }

    @Test
    void withAnswersTheRunIsNotABatchRunOnEitherRoute() throws Exception {
        String answers = tmp.resolve("answers.yaml").toString();
        Result sdk = pwsh(GRILL, grillArgs("-Route", "sdk", "-Answers", answers, "-DryRun"));
        assertThat(sdk.code()).as(sdk.text()).isZero();
        assertThat(sdk.text()).contains("--answers " + answers).contains("--max-sessions 8").contains("a several-rounds run")
                .doesNotContain("--batch");

        Result cli = pwsh(GRILL, grillArgs("-Route", "cli", "-Answers", answers, "-MaxCredits", "7", "-DryRun"));
        assertThat(cli.code()).as(cli.text()).isZero();
        assertThat(cli.text()).contains("You are also the developer: answer each question from "
                + tmp.resolve("out").resolve("answers").resolve("answers.yaml"))
                .contains("accept the recommended one").contains("--max-ai-credits=7").contains("copy the answers")
                .doesNotContain("with the argument --batch");
        nothingMade();
    }

    @Test
    void aPluginRenderedBeforeIsCopiedInsteadOfRendered() throws Exception {
        Path plugin = Files.createDirectories(tmp.resolve("rendered"));
        Result r = pwsh(GRILL, grillArgs("-PluginDir", plugin.toString(), "-DryRun"));
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text()).contains("copy the rendered plugin " + plugin).doesNotContain("plugin render");
    }

    @Test
    void aDryRunSaysWhatIsMissingButStillShowsTheCommands() throws Exception {
        List<String> a = grillArgs("-DryRun");
        Files.delete(tmp.resolve("aisdlc-evals.jar"));
        Result r = pwsh(GRILL, a);
        assertThat(r.code()).isZero();
        assertThat(r.text()).contains("note: not found (a real run stops here): " + tmp.resolve("aisdlc-evals.jar"))
                .contains("copilot --no-auto-update");
    }

    @Test
    void aRealRunWithAMissingInputStopsBeforeStartingAnything() throws Exception {
        List<String> a = grillArgs();
        Files.delete(tmp.resolve("copilot.exe"));
        Result r = pwsh(GRILL, a);
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("Not found: " + tmp.resolve("copilot.exe"));
        nothingMade();
    }

    @Test
    void copilotNeverRunsWithItsWorkingFolderInsideTheProject() throws Exception {
        // the folder is not made: a dry run tolerates a missing workspace, and the refusal comes first
        Path insideWs = REPO.resolve("framework").resolve("eval-ws-for-test");
        List<String> a = grillArgs("-DryRun");
        a.set(1, insideWs.toString());
        Result r = pwsh(GRILL, a);
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("The workspace must be outside the project folder");
        assertThat(insideWs).doesNotExist();
        List<String> b = grillArgs("-DryRun");
        b.set(7, REPO.resolve("framework").resolve("out-for-test").toString());
        Result r2 = pwsh(GRILL, b);
        assertThat(r2.code()).isNotZero();
        assertThat(r2.text()).contains("The output folder must be outside the project folder");
        assertThat(REPO.resolve("framework").resolve("out-for-test")).doesNotExist();
    }

    @Test
    void theKeyAndTheOutputStayOutOfTheWorkspaceAndAFreshWorkspaceIsRequired() throws Exception {
        List<String> a = grillArgs("-DryRun");
        Path ws = tmp.resolve("ws");
        Files.writeString(ws.resolve("key.yaml"), "");
        a.set(5, ws.resolve("key.yaml").toString());
        Result r = pwsh(GRILL, a);
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("must be outside the workspace");

        List<String> b = grillArgs("-DryRun");
        Path q = Files.createDirectories(ws.resolve("docs/aisdlc/sample-order-status")).resolve("questions.json");
        Files.writeString(q, "{}");
        Result r2 = pwsh(GRILL, b);
        assertThat(r2.code()).isNotZero();
        assertThat(r2.text()).contains("already holds questions.json");
    }

    // ---- Invoke-ParityEval.ps1 ----

    private List<String> parityArgs(String... extra) throws IOException {
        grillArgs(); // makes the dummy CLI, key and jars
        List<String> a = new ArrayList<>(List.of("-Root", tmp.resolve("proot").toString(), "-CliPath", tmp.resolve("copilot.exe").toString(),
                "-Jar", tmp.resolve("aisdlc.jar").toString(), "-GraderJar", tmp.resolve("aisdlc-evals.jar").toString(),
                "-PlatformHome", tmp.resolve("platform").toString()));
        a.addAll(List.of(extra));
        return a;
    }

    @Test
    void theParityScriptDryRunPrintsEveryCommandAlternatingTheRoutes() throws Exception {
        Result r = pwsh(PARITY, parityArgs("-Sample", "1", "-Runs", "2", "-MaxCredits", "4", "-DryRun"));
        assertThat(r.code()).as(r.text()).isZero();
        String t = r.text();
        assertThat(t).contains("dry run: nothing is started or changed. Sample 1, 2 run(s) for each route, 4 premium request(s) in all")
                .contains("plugin render --to").contains("New-EvalWorkspace.ps1").contains("-SampleDir")
                .contains("docs" + java.io.File.separator + "sample-design").contains("-Feature sample-order-status")
                .contains("answer-key.yaml").contains("-Route cli").contains("-Route sdk").contains("-MaxCredits 4")
                .contains(" parity --cli ").contains("--sdk ").contains("--model claude-sonnet-5.5").contains("--runs 2")
                .contains("the cli route, as Invoke-GrillEval.ps1 -DryRun prints it:")
                .contains("the sdk route, as Invoke-GrillEval.ps1 -DryRun prints it:")
                .contains("copilot --no-auto-update").contains("sdk-run --workspace");
        // alternating: run 1 is cli then sdk, run 2 is sdk then cli
        List<Integer> order = new ArrayList<>();
        for (String l : t.split("\n")) {
            if (l.contains("[parity-eval] run ") && l.contains(", route ")) {
                order.add(l.contains("route cli") ? 0 : 1);
            }
        }
        assertThat(order).containsExactly(0, 1, 1, 0);
        nothingMade();
    }

    @Test
    void theParityScriptsSamplesAndDefaultRunCounts() throws Exception {
        Result one = pwsh(PARITY, parityArgs("-Sample", "1", "-DryRun"));
        assertThat(one.text()).contains("Sample 1, 3 run(s) for each route, 6 premium request(s) in all");
        Result two = pwsh(PARITY, parityArgs("-Sample", "2", "-DryRun"));
        assertThat(two.code()).as(two.text()).isZero();
        assertThat(two.text()).contains("Sample 2, 1 run(s) for each route, 2 premium request(s) in all")
                .contains("-Feature sample-return-request").contains("answer-key-2.yaml").contains("sample-design-2");
        nothingMade();
    }

    @Test
    void theParityScriptRefusesARootInsideTheProjectAndABadSample() throws Exception {
        List<String> a = parityArgs("-Sample", "1", "-DryRun");
        a.set(1, REPO.resolve("framework").resolve("parity-root-for-test").toString());
        Result r = pwsh(PARITY, a);
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("-Root must be outside the project folder");
        assertThat(REPO.resolve("framework").resolve("parity-root-for-test")).doesNotExist();
        assertThat(pwsh(PARITY, parityArgs("-Sample", "3", "-DryRun")).code()).isNotZero();
    }

    // ---- both ----

    @Test
    void noScriptBypassesTheExecutionPolicyOrAlwaysStartsAModel() throws Exception {
        for (Path p : new Path[] {GRILL, PARITY}) {
            // the help block says "no -ExecutionPolicy Bypass"; the code must never use it
            String text = Files.readString(p).replaceAll("(?s)<#.*?#>", "");
            assertThat(text).as(p.getFileName().toString()).doesNotContainIgnoringCase("ExecutionPolicy")
                    .doesNotContainIgnoringCase("Bypass").contains("[switch]$DryRun").contains("if ($DryRun)");
        }
    }
}
