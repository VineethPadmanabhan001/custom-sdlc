package aisdlc.probe;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.Config;
import aisdlc.core.Json;
import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.docs.Hop;
import aisdlc.docs.Route;
import aisdlc.install.ProbeHandler;
import aisdlc.install.ProtocolPing;
import aisdlc.probe.checks.Checks;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * All nineteen probes, run for real against fakes, with a user name, a computer name, a company name and a mirror host
 * sprinkled through everything the fakes say. Then every file the run wrote, and what it printed, is scanned.
 */
class FullRunTest {

    private static final Pattern HOSTISH = Pattern.compile("(?i)\\b[a-z0-9-]+(\\.[a-z0-9-]+)*\\.(test|internal|com|org|net|io|corp)\\b");

    private static final Route ALL_OK = new Route() {
        @Override
        public Hop get(URI uri, int max) throws IOException {
            return new Hop(200, null, "text/html", "<html><body><p>readable text</p></body></html>".getBytes(StandardCharsets.UTF_8), false);
        }
    };

    /** A machine where things go wrong in ways that print names. */
    private static Fx machine(Path tmp) throws IOException {
        Fx fx = new Fx(tmp);
        fx.writeMirror("https://" + Fx.MIRROR_HOST + "/repository/maven-public/");
        fx.writeValidatorProbe();
        fx.writePlugin();
        TextFiles.write(fx.userHome().stableJar(), "jar\n");
        fx.javaRoute = ALL_OK;
        String leak = "user " + Fx.USER + " on " + Fx.HOST + " at https://" + Fx.MIRROR_HOST + "/x of " + Fx.COMPANY + " in "
                + fx.profile.resolve(".copilot");
        fx.ping = l -> ProtocolPing.Result.failed("cannot talk to " + leak);
        // check 9 (WP37): the UI jar is installed, and its --probe says things that name the machine
        TextFiles.write(fx.userHome().uiJar(), "ui jar\n");
        fx.runner.on(c -> c.contains("--probe"), ProcessRunner.Result.of(1, Json.compact(java.util.Map.of("schema", 1, "ok", false,
                "failure", java.util.Map.of("step", "start", "kind", "START_FAILED", "message", leak), "problems", List.of()))));
        fx.runner.onArgs(ProcessRunner.Result.of(1, "boom: " + leak), "plugin", "list");
        fx.runner.onArgs(ProcessRunner.Result.of(0, "GitHub Copilot CLI 1.0.96.\n"), "--version");
        fx.runner.onArgs(ProcessRunner.Result.of(1, "Disabled tools: web_fetch, " + leak), "--available-tools");
        fx.runner.on(c -> c.contains("-p"), ProcessRunner.Result.of(1, "Error: Model not available for " + leak));
        fx.runner.on(c -> c.get(0).equals("powershell.exe") && c.size() > 4 && c.get(4).contains("Get-ExecutionPolicy"),
                ProcessRunner.Result.of(0, "POLICY LocalMachine=Undefined\nLANGUAGE FullLanguage\nVERSION 5.1\n"));
        fx.runner.on(c -> c.get(0).equals("powershell.exe") && c.size() > 4 && c.get(4).startsWith("& '"),
                ProcessRunner.Result.of(1, "File " + fx.profile.resolve("x.ps1") + " is blocked for " + Fx.USER + " on " + Fx.HOST));
        fx.runner.on(c -> c.contains("-v") && c.stream().anyMatch(a -> a.endsWith("mvn.cmd")),
                ProcessRunner.Result.of(0, "Java version: 25.0.1\n"));
        fx.runner.on(c -> c.contains("dependency:resolve"), ProcessRunner.Result.of(1, "[ERROR] cannot reach " + leak));
        return fx;
    }

    /** The results: the files the run writes for people to read and carry. Scratch repos and raw logs stay on the machine. */
    private static List<Path> everyFile(Path dir) throws IOException {
        try (Stream<Path> s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile).filter(p -> List.of("results.json", "results.md", "notes.md").contains(p.getFileName().toString())).toList();
        }
    }

    @Test
    void noHostNameUserNameOrCompanyNameIsInAnyResult(@TempDir Path tmp) throws Exception {
        Fx fx = machine(tmp);
        fx.envMap.put("PSExecutionPolicyPreference", "Bypass");

        int exit = fx.runner(Checks.all(), fx.options(true, null)).run();

        assertThat(exit).isEqualTo(1);
        Path run = fx.runFolder();
        List<String> scanned = new ArrayList<>();
        List<Path> files = new ArrayList<>(everyFile(run));
        if (Files.exists(fx.userHome().platformLocalYaml())) {
            files.add(fx.userHome().platformLocalYaml());
        }
        assertThat(files.stream().map(p -> p.getFileName().toString())).contains("results.json", "results.md", "notes.md");
        for (Path f : files) {
            scanned.add(f.getFileName() + ": " + Files.readString(f));
        }
        // what the run printed, but for the one line that names the folder it wrote to on this very machine
        scanned.add("console: " + fx.said().lines().filter(l -> !l.startsWith("Run folder:") && !l.startsWith("Results:")
                && !l.startsWith("Write what you find")).reduce("", (a, b) -> a + "\n" + b));
        for (String text : scanned) {
            String name = text.substring(0, text.indexOf(':'));
            assertThat(text).as(name).doesNotContainIgnoringCase(Fx.USER).doesNotContainIgnoringCase(Fx.HOST)
                    .doesNotContainIgnoringCase(Fx.COMPANY).doesNotContainIgnoringCase(Fx.MIRROR_HOST)
                    .doesNotContainIgnoringCase("fixture.test").doesNotContain(fx.profile.toString()).doesNotContain(fx.homeDir.toString())
                    .doesNotContain("https://").doesNotContain("http://");
            assertThat(HOSTISH.matcher(text.substring(text.indexOf(':'))).results().map(m -> m.group()).toList()).as(name + " host-like words")
                    .isEmpty();
        }
        // the scan is not hollow: the fakes did put the names into the raw output the probes read
        String md = Files.readString(run.resolve("results.md"));
        assertThat(md).contains("<name>").contains("<url>").contains("<profile>");
    }

    @Test
    void allNineteenChecksRunInOrderWithTheirModes(@TempDir Path tmp) throws Exception {
        Fx fx = machine(tmp);

        fx.runner(Checks.all(), fx.options(true, null)).run();

        JsonNode checks = Json.readTree(fx.runFolder().resolve("results.json")).get("checks");
        assertThat(checks).hasSize(19);
        List<String> ids = new ArrayList<>();
        checks.forEach(c -> ids.add(c.get("id").asText()));
        assertThat(ids).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "13", "14", "15", "16", "17", "18", "19");
        for (JsonNode c : checks) {
            assertThat(c.get("evidence").asText()).as("check " + c.get("id").asText()).isNotBlank()
                    .doesNotContain("the probe stopped with").doesNotContain("IllegalArgumentException");
        }
        assertThat(checks.get(5).get("status").asText()).isEqualTo("manual");
        assertThat(checks.get(8).get("mode").asText()).isEqualTo("ui");
        assertThat(checks.get(8).get("status").asText()).isEqualTo("fail"); // the fake UI jar said START_FAILED, with names
        assertThat(checks.get(9).get("status").asText()).isEqualTo("skipped");
        assertThat(checks.get(10).get("status").asText()).isEqualTo("info");
        assertThat(checks.get(11).get("status").asText()).isEqualTo("manual");
        assertThat(checks.get(14).get("status").asText()).isEqualTo("manual");
        assertThat(checks.get(18).get("status").asText()).isEqualTo("skipped"); // no deps.internalGroups on this machine
    }

    @Test
    void withoutTheFlagNoModelCallIsMadeAndNoCliRunsWithAPrompt(@TempDir Path tmp) throws Exception {
        Fx fx = machine(tmp);

        fx.runner(Checks.all(), fx.options(false, null)).run();

        assertThat(fx.runner.callsWith("-p")).isEmpty();
        JsonNode checks = Json.readTree(fx.runFolder().resolve("results.json")).get("checks");
        for (String id : List.of("2", "3", "4", "13", "14")) {
            JsonNode c = checks.get(Integer.parseInt(id) - 1);
            assertThat(c.get("id").asText()).isEqualTo(id);
            assertThat(c.get("mode").asText()).isEqualTo("model-calls");
            assertThat(c.get("status").asText()).isEqualTo("skipped");
        }
        assertThat(fx.said()).contains("Model calls are OFF");
        // nothing but the fakes ran: the real Copilot CLI is never started
        assertThat(fx.runner.calls).allSatisfy(c -> assertThat(c.command().get(0)).isIn("copilot", "powershell.exe", "java", "cmd.exe"));
    }

    @Test
    void theRunWritesOnlyTheRunFolderAndThePlatformLocalFile(@TempDir Path tmp) throws Exception {
        Fx fx = machine(tmp);
        List<String> before = Fx.files(tmp);

        fx.runner(Checks.all(), fx.options(true, null)).run();

        List<String> added = Fx.files(tmp).stream().filter(f -> !before.contains(f)).toList();
        assertThat(added).allSatisfy(f -> assertThat(f).matches("uh/(probe/[0-9-]+/.*|platform\\.local\\.yaml|plugins/.*|install\\.json)"));
        assertThat(added).anyMatch(f -> f.startsWith("uh/probe/"));
        // a probe's repos, plugin and logs are all under the run folder
        assertThat(added.stream().filter(f -> f.startsWith("uh/probe/")).filter(f -> !f.contains("/scratch/") && !f.contains("/logs/")))
                .allSatisfy(f -> assertThat(f).matches("uh/probe/[0-9-]+/(results\\.json|results\\.md|notes\\.md|scripts/.*|validator-probe/.*)"));
    }

    @Test
    void theSettingsTheRunPicksAreReadBackByConfig(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        fx.writeMirror(Fx.MIRROR_HOST.startsWith("nexus") ? "https://" + Fx.MIRROR_HOST + "/" : "");
        fx.javaRoute = ALL_OK;
        fx.ping = l -> ProtocolPing.Result.ok(3);
        fx.runner.on(c -> c.get(0).equals("powershell.exe") && c.size() > 4 && c.get(4).contains("Get-ExecutionPolicy"),
                ProcessRunner.Result.of(0, "POLICY LocalMachine=Undefined\nLANGUAGE FullLanguage\nVERSION 5.1\n"));
        fx.runner.on(c -> c.get(0).equals("powershell.exe") && c.size() > 4 && c.get(4).startsWith("& '"),
                ProcessRunner.Result.of(1, "running scripts is disabled on this system"));
        Path sessions = fx.profile.resolve(".copilot/session-state/s1");
        TextFiles.write(sessions.resolve("events.jsonl"), new Jsonl().sub("c", "a:b", "m").text()
                + "{\"type\":\"tool.execution_start\",\"data\":{\"parentToolCallId\":\"c\"}}\n");

        fx.runner(Checks.all(), fx.options(false, null)).run();

        Config c = Config.load(fx.work, fx.env().locations());
        assertThat(c.warnings()).isEmpty();
        assertThat(c.getString("ui.sdk")).isEqualTo("legacy");
        assertThat(c.getString("guards.form")).isEqualTo("java");
        assertThat(c.getString("network.route")).isEqualTo("java");
        assertThat(c.getString("watch.source")).isEqualTo("session-log");
        assertThat(c.getString("models.tiers.strong")).isEqualTo("claude-sonnet-5.5");
    }

    @Test
    void precheckInStepIsAProbeKeyAndIsWritten(@TempDir Path tmp) throws Exception {
        Fx fx = machine(tmp);
        fx.runner.on(c -> c.contains("-p") && c.stream().anyMatch(a -> a.contains("Start-Sleep")), r -> FakeRunner.result(0,
                new Jsonl().sub("c1", "aisdlc-probe:cmd-runner", "m").subDone("c1", "RESULT: long-call-done").text(), 5000));
        List<Probe> only13 = Checks.all().stream().filter(p -> p.id().equals("13")).toList();

        int exit = fx.runner(only13, fx.options(true, null)).run();

        assertThat(exit).isZero();
        JsonNode check = Json.readTree(fx.runFolder().resolve("results.json")).get("checks").get(0);
        assertThat(check.get("status").asText()).isEqualTo("pass");
        assertThat(check.get("settings").get("precheck.inStep").asText()).isEqualTo("true");
        assertThat(check.path("withheld").has("precheck.inStep")).isFalse();
        assertThat(fx.userHome().platformLocalYaml()).exists();
        assertThat(java.nio.file.Files.readString(fx.userHome().platformLocalYaml())).contains("inStep");
        assertThat(fx.said()).contains("... check 13: one model call that waits several minutes").doesNotContain("Not written: precheck.inStep");
    }

    @Test
    void theWaitNoteIsPrintedBeforeASlowCheckAndNotForASkippedOne(@TempDir Path tmp) throws Exception {
        Fx fx = machine(tmp);
        List<Probe> slow = Checks.all().stream().filter(p -> List.of("13", "17").contains(p.id())).toList();

        fx.runner(slow, fx.options(false, null)).run();

        String said = fx.said();
        assertThat(said).contains("... check 17: Maven resolves").doesNotContain("... check 13");
        assertThat(said.indexOf("... check 17")).isLessThan(said.indexOf("FAIL    17"));
    }

    @Test
    void theServiceLoaderFindsTheHandlerThatDoctorLoads() {
        List<ProbeHandler> found = new ArrayList<>();
        ServiceLoader.load(ProbeHandler.class).forEach(found::add);

        assertThat(found).hasSize(1);
        assertThat(found.get(0)).isInstanceOf(DoctorProbe.class);
    }
}
