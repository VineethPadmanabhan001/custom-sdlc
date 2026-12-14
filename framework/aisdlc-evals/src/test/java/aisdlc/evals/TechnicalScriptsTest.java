package aisdlc.evals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import aisdlc.core.Json;
import aisdlc.core.TextFiles;
import aisdlc.questions.Notes;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * The eval scripts' technical switches (WP59), with no model and no jar: every script parses with the PowerShell parser;
 * the new switches exist and every default is as before; the dry runs print the technical track's settings; and the
 * workspace scripts stop with a clear message before they make anything when the seeds or the sample microskills are
 * missing. As in {@link ScriptsDryRunTest}, the scripts run under PowerShell 7 ({@code pwsh -File}); a machine without it
 * skips the tests that need it. Invoke-GrillEval.ps1 and Invoke-BuildEval.ps1 run here only with -DryRun or up to a refusal.
 */
@Timeout(value = 5, unit = TimeUnit.MINUTES)
class TechnicalScriptsTest {

    static final Path EVALS = Path.of("..", "evals").toAbsolutePath().normalize();
    static final Path GRILL = EVALS.resolve("grill");
    static final Path BUILD = EVALS.resolve("build");
    static final Path NEW_WS = GRILL.resolve("New-EvalWorkspace.ps1");
    static final Path INVOKE_GRILL = GRILL.resolve("Invoke-GrillEval.ps1");
    static final Path SEEDS_HELPER = GRILL.resolve("TechnicalSeeds.ps1");
    static final Path NEW_BUILD_WS = BUILD.resolve("New-BuildEvalWorkspace.ps1");
    static final Path INVOKE_BUILD = BUILD.resolve("Invoke-BuildEval.ps1");
    static final Path BUILD_COMMON = BUILD.resolve("Common.ps1");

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

    private static void needsPwsh() {
        assumeTrue(pwshThere, "PowerShell 7 (pwsh) is not available");
    }

    record Result(int code, String text) {
    }

    private static Result run(List<String> cmd) throws Exception {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String text = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IllegalStateException("pwsh did not finish: " + text);
        }
        // the error view wraps long lines and colours them: join the pieces back for the assertions
        String plain = text.replaceAll("\u001B\\[[;\\d]*m", "");
        return new Result(p.exitValue(), plain + "\n" + plain.replaceAll("\\s*\\R\\s*\\|?\\s*", " "));
    }

    private static Result pwsh(Path script, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("pwsh", "-NoProfile", "-File", script.toString()));
        cmd.addAll(List.of(args));
        return run(cmd);
    }

    private static Result pwshCommand(String command) throws Exception {
        return run(List.of("pwsh", "-NoProfile", "-Command", command));
    }

    private static String quote(Path p) {
        return "'" + p.toString().replace("'", "''") + "'";
    }

    // ---- every script parses ----

    @Test
    void everyEvalScriptParsesWithThePowerShellParser() throws Exception {
        needsPwsh();
        List<Path> scripts = new ArrayList<>();
        for (Path dir : new Path[] {GRILL, BUILD}) {
            try (Stream<Path> s = Files.list(dir)) {
                s.filter(p -> p.getFileName().toString().endsWith(".ps1")).sorted().forEach(scripts::add);
            }
        }
        assertThat(scripts).contains(NEW_WS, INVOKE_GRILL, SEEDS_HELPER, NEW_BUILD_WS, INVOKE_BUILD, BUILD_COMMON);
        StringBuilder list = new StringBuilder();
        for (Path p : scripts) {
            list.append(list.length() == 0 ? "" : ", ").append(quote(p));
        }
        Result r = pwshCommand("$bad = 0; foreach ($f in @(" + list + ")) { $t = $null; $e = $null; "
                + "[void][System.Management.Automation.Language.Parser]::ParseFile($f, [ref]$t, [ref]$e); "
                + "foreach ($x in $e) { $bad++; Write-Output ('PARSE ERROR ' + $f + ':' + $x.Extent.StartLineNumber + ': ' + $x.Message) } "
                + "Write-Output ('parsed ' + $f) }; exit $bad");
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text()).doesNotContain("PARSE ERROR").contains("parsed " + INVOKE_GRILL);
    }

    // ---- the switches exist and the defaults are as before (no pwsh needed) ----

    @Test
    void theGrillScriptsHaveTheNewSwitchesAndTheirOldDefaults() throws IOException {
        String ws = code(NEW_WS);
        assertThat(ws).contains("[switch]$TechnicalSeeds", "[string]$SeedsDir = ''", "[switch]$WithKnowledge", "[string]$KnowledgeDir = ''")
                .contains("[Parameter(Mandatory = $true)][string]$Root", "[Parameter(Mandatory = $true)][string]$Jar",
                        "[Parameter(Mandatory = $true)][string]$PlatformHome", "[string]$SampleDir = ''",
                        "[string]$Feature = 'sample-order-status'", "[string]$Java = 'java'");
        // the seeds go in before "input done", only with the switch
        int seeds = ws.indexOf("if ($TechnicalSeeds) {\n        foreach ($d in $seedDocs)");
        assertThat(seeds).isPositive();
        assertThat(ws.indexOf("'input', 'add'")).isGreaterThan(seeds);
        assertThat(ws.indexOf("'note', 'add', '--from'")).isGreaterThan(seeds);
        assertThat(ws.indexOf("@('input', 'done'")).isGreaterThan(ws.indexOf("'note', 'add', '--from'"));
        assertThat(ws.indexOf("Get-EvalKitDir $script:Workspace")).isGreaterThan(ws.indexOf("if ($WithKnowledge) {\n    $kitDir"));
        assertThat(ws).contains("'--kind', 'technical'");

        String grill = code(INVOKE_GRILL);
        assertThat(grill).contains("[switch]$TechnicalSeeds", "[string]$TechnicalKey = ''", "[switch]$WithKnowledge", "[string]$KitDir = ''",
                "[double]$TechnicalMinRecall = -1", "[int]$TechnicalMaxFalseAlarms = -1")
                .contains("[ValidateSet('cli', 'sdk')][string]$Route = 'cli'", "[string]$Feature = 'sample-order-status'",
                        "[string[]]$AllowTool = @('shell(aisdlc:*)', 'write')", "[int]$MaxCredits = 0", "[int]$MaxSessions = -1",
                        "[int]$TimeoutMinutes = 45", "[string]$Answers = ''", "[string]$PluginDir = ''", "[switch]$DryRun")
                .contains("if ($Answers -ne '') { $MaxSessions = 8 } else { $MaxSessions = 2 }");
        for (String text : new String[] {ws, grill}) {
            assertThat(text).doesNotContainIgnoringCase("ExecutionPolicy").doesNotContainIgnoringCase("Bypass");
        }
    }

    @Test
    void theBuildScriptsHaveWithKnowledgeAndTheirOldDefaults() throws IOException {
        String ws = code(NEW_BUILD_WS);
        assertThat(ws).contains("[switch]$WithKnowledge", "[string]$KnowledgeDir = ''", "[switch]$NoFeature",
                "[string]$Feature = 'order-status'", "[string]$Team = 'sample'", "[string]$Mvn = 'mvn'", "[string[]]$WrapperArgs = @()");
        // the samples are copied into the kit before its commit and its tag, only with the switch
        int copy = ws.indexOf("if ($WithKnowledge) {\n    $kitKnowledge");
        assertThat(copy).isPositive().isLessThan(ws.indexOf("@('commit', '-q', '-m', 'Sample team kit')"));
        assertThat(ws).contains("$info['knowledge'] = $true");

        String run = code(INVOKE_BUILD);
        assertThat(run).contains("[switch]$WithKnowledge", "[int]$MaxPhases = 0", "[int]$MaxCredits = 0", "[int]$TimeoutMinutes = 90",
                "[int]$FirstPrNumber = 101", "[switch]$DryRun",
                "[string[]]$AllowTool = @('shell(aisdlc:*)', 'shell(git status)', 'shell(git diff:*)', 'shell(git show:*)', 'shell(git log:*)', 'write')");
        for (String text : new String[] {ws, run, code(BUILD_COMMON)}) {
            assertThat(text).doesNotContainIgnoringCase("ExecutionPolicy").doesNotContainIgnoringCase("Bypass");
        }
        // UiRunScriptTest keeps the build workspace script ASCII; the other new scripts are ASCII too
        for (Path p : new Path[] {NEW_BUILD_WS, INVOKE_BUILD, BUILD_COMMON, NEW_WS, INVOKE_GRILL, SEEDS_HELPER}) {
            for (byte b : Files.readAllBytes(p)) {
                assertThat(b & 0xFF).as(p.getFileName() + " has a byte above 127").isLessThan(128);
            }
        }
    }

    @Test
    void theReadmesNameTheNewSwitches() throws IOException {
        String grill = TextFiles.read(GRILL.resolve("README.md"));
        assertThat(grill).contains("-TechnicalSeeds", "-WithKnowledge", "--technical-key", "answer-key-technical.yaml",
                "answer-key-technical-2.yaml", "seeded-technical-issues.md", "--technical-min-recall", "baseline");
        String build = TextFiles.read(BUILD.resolve("README.md"));
        assertThat(build).contains("-WithKnowledge", "platform\\samples\\team-kit\\knowledge");
    }

    // ---- Invoke-GrillEval.ps1 -DryRun ----

    private List<String> grillArgs(String key, String... extra) throws IOException {
        Path ws = Files.createDirectories(tmp.resolve("ws/.git")).getParent();
        Files.writeString(tmp.resolve("copilot.exe"), "");
        Files.writeString(tmp.resolve(key), "");
        Files.writeString(tmp.resolve("aisdlc.jar"), "");
        Files.writeString(tmp.resolve("aisdlc-evals.jar"), "");
        Files.createDirectories(tmp.resolve("platform"));
        List<String> a = new ArrayList<>(List.of("-Workspace", ws.toString(), "-CliPath", tmp.resolve("copilot.exe").toString(), "-Key",
                tmp.resolve(key).toString(), "-Out", tmp.resolve("out").toString(), "-Jar", tmp.resolve("aisdlc.jar").toString(),
                "-GraderJar", tmp.resolve("aisdlc-evals.jar").toString(), "-PlatformHome", tmp.resolve("platform").toString()));
        a.addAll(List.of(extra));
        return a;
    }

    private Path seededWorkspace() throws IOException {
        Path notes = Files.createDirectories(tmp.resolve("ws/docs/aisdlc/sample-order-status")).resolve("notes.md");
        Files.writeString(notes, "# Notes\n");
        return notes;
    }

    @Test
    void aDefaultDryRunHasNoTechnicalTrack() throws Exception {
        needsPwsh();
        Result r = pwsh(INVOKE_GRILL, grillArgs("key.yaml", "-DryRun").toArray(new String[0]));
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text()).contains("a batch run: one premium request").doesNotContain("technical").doesNotContain("AISDLC_TEAM_DIR");
    }

    @Test
    void theTechnicalDryRunPassesTheKeyTheMarkAndTheTeamKit() throws Exception {
        needsPwsh();
        seededWorkspace();
        Files.createDirectories(tmp.resolve("ws-kit/knowledge"));
        Files.writeString(tmp.resolve("tkey.yaml"), "");
        Result r = pwsh(INVOKE_GRILL, grillArgs("key.yaml", "-TechnicalSeeds", "-TechnicalKey", tmp.resolve("tkey.yaml").toString(),
                "-WithKnowledge", "-TechnicalMinRecall", "0.75", "-TechnicalMaxFalseAlarms", "2", "-DryRun").toArray(new String[0]));
        assertThat(r.code()).as(r.text()).isZero();
        assertThat(r.text()).contains("env: AISDLC_TEAM_DIR=" + tmp.resolve("ws-kit"))
                .contains("technical track: seeds yes, knowledge yes (" + tmp.resolve("ws-kit") + "); technical key " + tmp.resolve("tkey.yaml"))
                .contains(" grade --workspace ").contains("--technical-key " + tmp.resolve("tkey.yaml") + " --technical-min-recall 0.75 "
                        + "--technical-max-false-alarms 2")
                .contains("a batch run with the technical track: one prompt; its round runs the functional griller, then the technical one");
        assertThat(tmp.resolve("out")).doesNotExist();

        Result sdk = pwsh(INVOKE_GRILL, grillArgs("key.yaml", "-Route", "sdk", "-TechnicalSeeds", "-TechnicalKey",
                tmp.resolve("tkey.yaml").toString(), "-WithKnowledge", "-DryRun").toArray(new String[0]));
        assertThat(sdk.code()).as(sdk.text()).isZero();
        assertThat(sdk.text()).contains("sdk-run --workspace").contains("--max-sessions 3")
                .contains("--technical-key " + tmp.resolve("tkey.yaml")).doesNotContain("--technical-min-recall");
    }

    @Test
    void theBaselineClearsTheTeamKitAndTheKeyGoesWithTheFunctionalOne() throws Exception {
        needsPwsh();
        seededWorkspace();
        Result r = pwsh(INVOKE_GRILL, grillArgs("answer-key-2.yaml", "-TechnicalSeeds", "-DryRun").toArray(new String[0]));
        assertThat(r.code()).as(r.text()).isZero();
        Path derived = tmp.resolve("answer-key-technical-2.yaml");
        assertThat(r.text()).contains("env: AISDLC_TEAM_DIR cleared (the baseline: no microskills)")
                .contains("technical track: seeds yes, knowledge no; technical key " + derived)
                .contains("note: not found (a real run stops here): " + derived)
                .contains("--technical-key " + derived);
    }

    @Test
    void aWorkspaceAndItsSwitchesMustAgree() throws Exception {
        needsPwsh();
        seededWorkspace();
        Result noSeeds = pwsh(INVOKE_GRILL, grillArgs("key.yaml", "-DryRun").toArray(new String[0]));
        assertThat(noSeeds.code()).isNotZero();
        assertThat(noSeeds.text()).contains("The workspace holds technical seeds").contains("give -TechnicalSeeds");

        Files.delete(tmp.resolve("ws/docs/aisdlc/sample-order-status/notes.md"));
        Files.createDirectories(tmp.resolve("ws-kit/knowledge"));
        Result noKnowledge = pwsh(INVOKE_GRILL, grillArgs("key.yaml", "-DryRun").toArray(new String[0]));
        assertThat(noKnowledge.code()).isNotZero();
        assertThat(noKnowledge.text()).contains("The workspace was made with -WithKnowledge").contains("give -WithKnowledge too");

        Result noKeyName = pwsh(INVOKE_GRILL, grillArgs("key.yaml", "-TechnicalSeeds", "-WithKnowledge", "-DryRun").toArray(new String[0]));
        assertThat(noKeyName.code()).isNotZero();
        assertThat(noKeyName.text()).contains("-TechnicalSeeds: give -TechnicalKey");

        Result markWithoutKey = pwsh(INVOKE_GRILL, grillArgs("key.yaml", "-WithKnowledge", "-TechnicalMinRecall", "0.8", "-DryRun")
                .toArray(new String[0]));
        assertThat(markWithoutKey.code()).isNotZero();
        assertThat(markWithoutKey.text()).contains("A technical pass mark needs the technical key");
        assertThat(tmp.resolve("out")).doesNotExist();
    }

    // ---- New-EvalWorkspace.ps1: refusals before anything is made ----

    private List<String> workspaceArgs(String... extra) throws IOException {
        Files.writeString(tmp.resolve("aisdlc.jar"), "");
        Path platform = Files.createDirectories(tmp.resolve("platform"));
        Files.writeString(platform.resolve("platform.yaml"), "");
        Path sample = Files.createDirectories(tmp.resolve("sample-x/contract"));
        Files.writeString(tmp.resolve("sample-x/design.docx"), "");
        Files.writeString(sample.resolve("api.yaml"), "");
        List<String> a = new ArrayList<>(List.of("-Root", tmp.resolve("root").toString(), "-Jar", tmp.resolve("aisdlc.jar").toString(),
                "-PlatformHome", platform.toString(), "-SampleDir", tmp.resolve("sample-x").toString()));
        a.addAll(List.of(extra));
        return a;
    }

    @Test
    void withKnowledgeStopsWithAClearMessageWhenTheSamplesAreMissing() throws Exception {
        needsPwsh();
        Result r = pwsh(NEW_WS, workspaceArgs("-WithKnowledge").toArray(new String[0]));
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("-WithKnowledge needs the sample microskills, and they are not there: "
                + tmp.resolve("platform").resolve("samples").resolve("team-kit").resolve("knowledge"));
        Path empty = Files.createDirectories(tmp.resolve("no-skills/readme-only"));
        Result r2 = pwsh(NEW_WS, workspaceArgs("-WithKnowledge", "-KnowledgeDir", empty.getParent().toString()).toArray(new String[0]));
        assertThat(r2.code()).isNotZero();
        assertThat(r2.text()).contains("holds no <skill>\\SKILL.md");
        assertThat(tmp.resolve("root")).as("no workspace was made").doesNotExist();
    }

    @Test
    void technicalSeedsStopBeforeAnythingIsMadeWhenTheSeedsAreMissingOrWrong() throws Exception {
        needsPwsh();
        Result none = pwsh(NEW_WS, workspaceArgs("-TechnicalSeeds").toArray(new String[0]));
        assertThat(none.code()).isNotZero();
        assertThat(none.text()).contains("-TechnicalSeeds: no seeds folder for this sample: "
                + GRILL.resolve("technical").resolve("sample-x")).contains("Give -SeedsDir");
        Path seeds = Files.createDirectories(tmp.resolve("seeds"));
        Files.writeString(seeds.resolve("notes.md"), "## DN-002\n- Added: x\n- Source: developer, in chat\n- Status: active\n\nText.\n");
        Result gap = pwsh(NEW_WS, workspaceArgs("-TechnicalSeeds", "-SeedsDir", seeds.toString()).toArray(new String[0]));
        assertThat(gap.code()).isNotZero();
        assertThat(gap.text()).contains("must be numbered DN-001, DN-002... in order; found DN-002");
        Files.writeString(seeds.resolve("notes.md"), "## DN-001\n- Added: x\n- Source: developer, in chat\n- Status: active\n\nText.\n");
        Files.writeString(seeds.resolve("answer-key-x.md"), "# Key\n");
        Result leak = pwsh(NEW_WS, workspaceArgs("-TechnicalSeeds", "-SeedsDir", seeds.toString()).toArray(new String[0]));
        assertThat(leak.code()).isNotZero();
        assertThat(leak.text()).contains("A seed document must not look like a key");
        assertThat(tmp.resolve("root")).as("no workspace was made").doesNotExist();
    }

    // ---- TechnicalSeeds.ps1: what the script feeds the jar is what the jar would keep ----

    @Test
    void theSeedHelperReadsEachNoteAsTheJarDoes() throws Exception {
        needsPwsh();
        for (Path seeds : new Path[] {TechnicalKeyTest.SEEDS_1, TechnicalKeyTest.SEEDS_2}) {
            Path notes = seeds.toAbsolutePath().normalize().resolve("notes.md");
            Result r = pwshCommand(". " + quote(SEEDS_HELPER) + "; ConvertTo-Json -Compress -InputObject @(Get-SeedNotes " + quote(notes)
                    + "); (Get-SeedDocuments " + quote(notes.getParent()) + ").Name");
            assertThat(r.code()).as(r.text()).isZero();
            String[] lines = r.text().split("\\R");
            JsonNode got = Json.parse(lines[0]);
            List<Notes.Note> expected = Notes.parse(TextFiles.read(notes)).all();
            assertThat(got).hasSize(expected.size());
            for (int i = 0; i < expected.size(); i++) {
                assertThat(got.get(i).get("Id").asText()).isEqualTo(expected.get(i).id());
                assertThat(got.get(i).get("Text").asText()).isEqualTo(expected.get(i).text());
            }
            assertThat(lines[1]).as("the one extra document").endsWith(".md").isNotEqualTo("notes.md");
        }
        Result keys = pwshCommand(". " + quote(SEEDS_HELPER) + "; Get-TechnicalKeyFor 'C:\\k\\answer-key.yaml'; "
                + "Get-TechnicalKeyFor 'C:\\k\\answer-key-2.yaml'; 'empty:' + (Get-TechnicalKeyFor 'C:\\k\\other.yaml')");
        assertThat(keys.text().lines().map(String::strip).toList()).contains("C:\\k\\answer-key-technical.yaml",
                "C:\\k\\answer-key-technical-2.yaml", "empty:");
    }

    // ---- the build eval ----

    @Test
    void theBuildWorkspaceStopsWhenTheSamplesAreMissing() throws Exception {
        needsPwsh();
        Files.writeString(tmp.resolve("copilot.exe"), "");
        Files.createDirectories(tmp.resolve("dist"));
        Files.createDirectories(tmp.resolve("sample"));
        Result r = pwsh(NEW_BUILD_WS, "-Root", tmp.resolve("broot").toString(), "-CliPath", tmp.resolve("copilot.exe").toString(),
                "-DistDir", tmp.resolve("dist").toString(), "-SampleDir", tmp.resolve("sample").toString(), "-WithKnowledge",
                "-KnowledgeDir", tmp.resolve("missing").toString());
        assertThat(r.code()).isNotZero();
        assertThat(r.text()).contains("-WithKnowledge needs the sample microskills, and they are not there: " + tmp.resolve("missing"));
        assertThat(tmp.resolve("broot")).as("no run folder was made").doesNotExist();
    }

    private Path buildRun(boolean knowledge) throws IOException {
        Path run = Files.createDirectories(tmp.resolve("run"));
        Path ws = Files.createDirectories(run.resolve("ws/.git")).getParent();
        Path origin = Files.createDirectories(run.resolve("origin.git"));
        Path home = run.resolve("userhome");
        Files.createDirectories(home.resolve("bin"));
        Files.writeString(home.resolve("bin/aisdlc.cmd"), "");
        Files.createDirectories(home.resolve("plugins/aisdlc"));
        Files.writeString(home.resolve("plugins/aisdlc/plugin.json"), "{}");
        Files.writeString(tmp.resolve("copilot.exe"), "");
        Files.writeString(tmp.resolve("aisdlc-evals.jar"), "");
        Files.writeString(run.resolve("run.json"), "{\"schema\":1,\"workspace\":" + json(ws) + ",\"origin\":" + json(origin)
                + ",\"userHome\":" + json(home) + ",\"feature\":\"order-status\"" + (knowledge ? ",\"knowledge\":true" : "") + "}");
        return run;
    }

    private static String json(Path p) {
        return "\"" + p.toString().replace("\\", "\\\\") + "\"";
    }

    @Test
    void theBuildEvalsSwitchMustAgreeWithItsWorkspace() throws Exception {
        needsPwsh();
        Path run = buildRun(false);
        String[] base = {"-RunDir", run.toString(), "-CliPath", tmp.resolve("copilot.exe").toString(), "-GraderJar",
            tmp.resolve("aisdlc-evals.jar").toString()};
        Result without = pwsh(INVOKE_BUILD, concat(base, "-WithKnowledge", "-DryRun"));
        assertThat(without.code()).isNotZero();
        assertThat(without.text()).contains("-WithKnowledge: the workspace was made without the sample microskills");
        Result plain = pwsh(INVOKE_BUILD, concat(base, "-DryRun"));
        assertThat(plain.code()).as(plain.text()).isZero();
        assertThat(plain.text()).doesNotContain("knowledge");

        Files.writeString(run.resolve("run.json"), Files.readString(run.resolve("run.json")).replace("}", ",\"knowledge\":true}"));
        Result missing = pwsh(INVOKE_BUILD, concat(base, "-DryRun"));
        assertThat(missing.code()).isNotZero();
        assertThat(missing.text()).contains("The workspace was made with -WithKnowledge").contains("give -WithKnowledge too");
        Result with = pwsh(INVOKE_BUILD, concat(base, "-WithKnowledge", "-DryRun"));
        assertThat(with.code()).as(with.text()).isZero();
        assertThat(with.text()).contains("knowledge: the sample microskills are in the sandbox team kit (made with -WithKnowledge)")
                .contains("copilot --no-auto-update");
        assertThat(run.resolve("out")).doesNotExist();
    }

    private static String[] concat(String[] a, String... b) {
        String[] r = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, r, a.length, b.length);
        return r;
    }

    /** The script without its help block and comment lines, with LF line ends. */
    static String code(Path p) throws IOException {
        String text = Files.readString(p).replace("\r\n", "\n").replaceAll("(?s)<#.*?#>", "");
        StringBuilder sb = new StringBuilder();
        for (String line : text.split("\n")) {
            if (!line.strip().startsWith("#")) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }
}
