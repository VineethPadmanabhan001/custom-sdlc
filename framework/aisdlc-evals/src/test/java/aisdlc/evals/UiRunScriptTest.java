package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The kit for the laptop UI run (WP42): {@code evals/ui/Invoke-UiRun.ps1 -DryRun} prints the commands and the policy and starts
 * nothing, and {@code New-BuildEvalWorkspace.ps1 -NoFeature} stops before the feature. As in {@link ScriptsDryRunTest}, the
 * scripts run under PowerShell 7 ({@code pwsh -File}, never {@code -ExecutionPolicy Bypass}); a machine without it skips the
 * tests that run them. The script is never run without {@code -DryRun} here: it would start the real UI.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class UiRunScriptTest {

    static final Path UI_RUN = Path.of("..", "evals", "ui", "Invoke-UiRun.ps1").toAbsolutePath().normalize();
    static final Path UI_README = Path.of("..", "evals", "ui", "README.md").toAbsolutePath().normalize();
    static final Path BUILD_WORKSPACE = Path.of("..", "evals", "build", "New-BuildEvalWorkspace.ps1").toAbsolutePath().normalize();
    static final Path REPO = Path.of("..", "..").toAbsolutePath().normalize();

    @TempDir
    Path tmp;

    private static boolean pwshThere;

    @BeforeAll
    static void findPwsh() {
        boolean ok;
        try {
            Process p = new ProcessBuilder("pwsh", "-NoProfile", "-Command", "$PSVersionTable.PSVersion.Major").redirectErrorStream(true)
                    .start();
            ok = p.waitFor(60, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            ok = false;
        }
        pwshThere = ok;
    }

    private void needsPwsh() {
        assumeTrue(pwshThere, "PowerShell 7 (pwsh) is not available");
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

    private List<String> uiArgs(String... extra) {
        List<String> a = new ArrayList<>(List.of("-RunDir", tmp.resolve("run").toString(), "-CliPath", tmp.resolve("copilot.exe").toString(),
                "-Jdk25Home", tmp.resolve("jdk25").toString()));
        a.addAll(List.of(extra));
        return a;
    }

    private void nothingMade() {
        assertThat(tmp.resolve("run")).doesNotExist();
    }

    // ---- Invoke-UiRun.ps1 -DryRun ----

    @Test
    void theDryRunPrintsTheCommandsTheEnvironmentAndTheCostAndStartsNothing() throws Exception {
        needsPwsh();
        Result r = pwsh(UI_RUN, uiArgs("-DryRun"));
        assertThat(r.code()).as(r.text()).isZero();
        Path ws = tmp.resolve("run").resolve("ws");
        Path home = tmp.resolve("run").resolve("userhome");
        assertThat(r.text()).contains("dry run: nothing is started or changed")
                .contains("expected cost: about 20 to 30 premium requests")
                .contains("start the UI: " + home.resolve("bin").resolve("aisdlc-ui.cmd") + " --repo " + ws + " --port 7431 --no-browser")
                .contains("working folder: " + ws)
                .contains("AISDLC_USER_HOME=" + home).contains("JAVA_HOME=").contains("PATH=" + home.resolve("bin"))
                .contains("no COPILOT_HOME is set")
                .contains("GET http://127.0.0.1:7431/launch?t=<token>").contains("Host 127.0.0.1:7431")
                .contains("Origin http://127.0.0.1:7431")
                .contains("state show --feature order-status")
                .contains("precheck --force --feature order-status")
                .contains("grade-build --workspace " + ws).contains("--origin " + tmp.resolve("run").resolve("origin.git"))
                .contains("expect.yaml").contains("--out " + tmp.resolve("run").resolve("out"))
                .contains("AI-Model-Reported is accepted")
                .contains("POST /shutdown with confirm=yes")
                .contains("ui-run.md").contains("ui-run.json")
                .doesNotContain("resume check (L10)");
        nothingMade();
    }

    @Test
    void theDryRunPrintsEveryRuleOfThePolicy() throws Exception {
        needsPwsh();
        Result r = pwsh(UI_RUN, uiArgs("-DryRun"));
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text())
                .contains("policy: start the feature \"order-status\" in full mode")
                .contains("ingest source/").contains("pin source/").contains("as \"orders-api\"")
                .contains("then Inputs complete (POST .../human/input-done)")
                .contains("run when a stage is idle")
                .contains("Allow once (POST /approvals/<id>, decision=once)").contains("its shown text is recorded")
                .contains("Accept the recommended answer on the Q&A screen")
                .contains("reject with the text \"skipped tests are not accepted\" for a tests ask")
                .contains("one review comment on clarifications.md, sent back").contains("stage 6 done: one review comment on plan.md")
                .contains("export-questions: Export on the Q&A screen").contains("Answer for").contains("(UI run stand-in)")
                .contains("record the stub numbers 101, 102, ...")
                .contains("a stage done: Next").contains("at stage 13 (complete) the run ends")
                .contains("stage 12, the retro: it runs at once after Next from stage 11")
                .contains("with no new signal it is done and calls no model").contains("nothing is pressed on the Retro screen")
                .contains("more than 40 agent steps").contains("Go on anyway is never pressed")
                .contains("for the user, by hand: L3").contains("for the user, by hand: L13").contains("L14");
    }

    @Test
    void theOptionsChangeThePrintedCommandsAndTheResumeCheckIsAnExtraRule() throws Exception {
        needsPwsh();
        Result r = pwsh(UI_RUN, uiArgs("-Port", "7555", "-FirstPrNumber", "201", "-MaxAgentSteps", "12", "-TimeoutMinutes", "30",
                "-ResumeCheck", "-DryRun"));
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text()).contains("--port 7555 --no-browser").contains("http://127.0.0.1:7555/launch?t=<token>")
                .contains("record the stub numbers 201, 202, ...").contains("more than 12 agent steps or 30 minutes")
                .contains("resume check (L10), once: during the first builder agent step")
                .contains("press Resume");
        nothingMade();
    }

    @Test
    void aRunFolderMadeWithNoFeatureGivesItsPathsAndFileNames() throws Exception {
        needsPwsh();
        Path run = Files.createDirectories(tmp.resolve("run"));
        Path ws = run.resolve("ws");
        Files.writeString(run.resolve("run.json"), "{\"schema\":1,\"workspace\":" + json(ws) + ",\"origin\":" + json(run.resolve("o.git"))
                + ",\"userHome\":" + json(run.resolve("uh")) + ",\"feature\":\"return-request\",\"contractName\":\"returns-api\","
                + "\"docx\":\"design.docx\",\"contractFile\":\"returns-api.yaml\",\"started\":false}");
        Result r = pwsh(UI_RUN, uiArgs("-DryRun"));
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text()).contains("working folder: " + ws).contains("--feature return-request")
                .contains("ingest source/design.docx").contains("pin source/returns-api.yaml as \"returns-api\"")
                .contains("AISDLC_USER_HOME=" + run.resolve("uh")).doesNotContain("no run.json");
        assertThat(run.resolve("out")).doesNotExist();
    }

    private static String json(Path p) {
        return "\"" + p.toString().replace("\\", "\\\\") + "\"";
    }

    @Test
    void aWorkspaceMadeWithoutNoFeatureIsRefusedBeforeAnythingStarts() throws Exception {
        needsPwsh();
        Path run = Files.createDirectories(tmp.resolve("run"));
        Files.writeString(run.resolve("run.json"), "{\"schema\":1,\"workspace\":" + json(run.resolve("ws")) + ",\"origin\":"
                + json(run.resolve("o.git")) + ",\"userHome\":" + json(run.resolve("uh")) + ",\"feature\":\"order-status\"}");
        Result r = pwsh(UI_RUN, uiArgs());
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("does not say \"started\": false").contains("-NoFeature");
        assertThat(run.resolve("out")).doesNotExist();
    }

    @Test
    void aRealRunWithoutARunJsonStopsBeforeAnything() throws Exception {
        needsPwsh();
        Result r = pwsh(UI_RUN, uiArgs());
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("Not a run folder (no run.json)").contains("-NoFeature");
        nothingMade();
    }

    @Test
    void theRunFolderMustBeOutsideTheProject() throws Exception {
        needsPwsh();
        Path inside = REPO.resolve("framework").resolve("ui-run-for-test");
        List<String> a = uiArgs("-DryRun");
        a.set(1, inside.toString());
        Result r = pwsh(UI_RUN, a);
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("-RunDir must be outside the project folder");
        assertThat(inside).doesNotExist();
    }

    @Test
    void badNumbersAreRefused() throws Exception {
        needsPwsh();
        assertThat(pwsh(UI_RUN, uiArgs("-Port", "70000", "-DryRun")).code()).isNotZero();
        assertThat(pwsh(UI_RUN, uiArgs("-MaxAgentSteps", "0", "-DryRun")).code()).isNotZero();
        assertThat(pwsh(UI_RUN, uiArgs("-FirstPrNumber", "0", "-DryRun")).code()).isNotZero();
        nothingMade();
    }

    // ---- what the script text must and must not do (no pwsh needed) ----

    @Test
    void theScriptRunsOnlyReadOnlyJarCommandsWhileTheUiRunsAndTheFinalPrecheck() throws Exception {
        String text = code(UI_RUN);
        Set<String> commands = new LinkedHashSet<>();
        Matcher m = Pattern.compile("Invoke-Aisdlc @\\('([a-z-]+)'(?:,\\s*'([a-z-]+)')?").matcher(text);
        while (m.find()) {
            commands.add(m.group(1) + (m.group(2) == null ? "" : " " + m.group(2)));
        }
        assertThat(commands).containsExactlyInAnyOrder("state show", "precheck --force");
        // the one change the script makes through the jar happens after the UI stopped, on the top branch
        assertThat(text.indexOf("Stop-Ui 'end of the run'")).isLessThan(text.indexOf("'precheck', '--force'"));
        assertThat(text).doesNotContain("--override").doesNotContain("'state', 'advance'");
        // stage 12 (slice 2): the script passes it with Next and never presses Run again on the Retro screen
        assertThat(text).contains("($stage -eq 12)").doesNotContain("/retro/run").doesNotContain("'retro'");
    }

    @Test
    void theScriptStaysAsciiNeverBypassesThePolicyAndKeepsTheSecretsOutOfTheLog() throws Exception {
        for (Path p : new Path[] {UI_RUN, BUILD_WORKSPACE, UI_README}) {
            byte[] bytes = Files.readAllBytes(p);
            for (byte b : bytes) {
                assertThat(b & 0xFF).as(p.getFileName() + " has a byte above 127").isLessThan(128);
            }
        }
        String text = code(UI_RUN);
        assertThat(text).doesNotContainIgnoringCase("ExecutionPolicy").doesNotContainIgnoringCase("Bypass")
                .doesNotContain("Unblock-File").contains("[switch]$DryRun").contains("if ($DryRun)")
                .contains("[switch]$ResumeCheck");
        // the launch token and the cookie are never written out
        assertThat(text).contains("launch?t=<redacted>");
        // no registry, no user environment variable, no process but the one it started is stopped by name
        assertThat(text).doesNotContain("HKCU:").doesNotContain("HKLM:").doesNotContain("'User')").doesNotContain("'Machine')")
                .doesNotContain("Stop-Process").doesNotContain("taskkill /IM").doesNotContain("-Name copilot");
    }

    @Test
    void theWorkspaceScriptHasTheNoFeatureSwitchAndItsHelp() throws Exception {
        String all = Files.readString(BUILD_WORKSPACE);
        String text = code(BUILD_WORKSPACE);
        assertThat(text).contains("[switch]$NoFeature").contains("if (-not $NoFeature)").contains("$info['started'] = $false");
        assertThat(all).contains(".PARAMETER NoFeature").contains("-NoFeature");
        // the feature is started and seeded only inside the branch that the switch skips
        int skipped = text.indexOf("if (-not $NoFeature)");
        assertThat(skipped).isPositive();
        for (String step : new String[] {"Invoke-Aisdlc @('start'", "'ingest'", "'pin'", "Step-AdvanceTo 6"}) {
            assertThat(text.indexOf(step)).as(step).isGreaterThan(skipped);
        }
        assertThat(text).doesNotContainIgnoringCase("ExecutionPolicy").doesNotContainIgnoringCase("Bypass");
    }

    @Test
    void theReadmeNamesTheCommandsAndTheLimits() throws Exception {
        String t = Files.readString(UI_README);
        assertThat(t).contains("New-BuildEvalWorkspace.ps1").contains("-NoFeature").contains("Invoke-UiRun.ps1")
                .contains("20 to 30 premium requests").contains("-ResumeCheck").contains("-DryRun")
                .contains("ui-run.md").contains("for the user, by hand").contains("never run against a real UI")
                .contains("| Stage 12 (the retro) |").contains("It presses nothing on the Retro screen");
    }

    /** The script without its help block and comment lines. */
    private static String code(Path p) throws IOException {
        String text = Files.readString(p).replaceAll("(?s)<#.*?#>", "");
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\r?\n")) {
            if (!line.strip().startsWith("#")) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
