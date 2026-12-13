package aisdlc.probe.checks;

import static org.assertj.core.api.Assertions.assertThat;

import aisdlc.core.ProcessRunner;
import aisdlc.probe.FakeRunner;
import aisdlc.probe.Fx;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import aisdlc.probe.Status;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Check 7: which guard form runs: a script policy that blocks files means the Java form (laptop check 7a). */
class GuardFormProbeTest {

    private static final String UNDEFINED = "POLICY MachinePolicy=Undefined\nPOLICY UserPolicy=Undefined\nPOLICY Process=Undefined\n"
            + "POLICY CurrentUser=Undefined\nPOLICY LocalMachine=Undefined\n";
    private static final String BLOCKED = "File C:\\x\\probe-ok.ps1 cannot be loaded because running scripts is disabled on this system.\nmore";

    /** Fakes one PowerShell: the info command, the script call, and the three JVM starts. */
    private static void shell(Fx fx, String program, String policies, String language, boolean scriptRuns) {
        fx.runner.on(c -> c.get(0).equals(program) && c.size() > 4 && c.get(4).contains("Get-ExecutionPolicy"),
                ProcessRunner.Result.of(0, policies + "LANGUAGE " + language + "\nVERSION 5.1.26100.1\n"));
        fx.runner.on(c -> c.get(0).equals(program) && c.size() > 4 && c.get(4).startsWith("& '"),
                scriptRuns ? ProcessRunner.Result.of(0, "script ok\n") : ProcessRunner.Result.of(1, BLOCKED));
    }

    private static void jvm(Fx fx, long... ms) {
        int[] i = {0};
        fx.runner.on(c -> c.get(0).equals("java"), r -> FakeRunner.result(0, "openjdk version \"21\"\n", ms[Math.min(i[0]++, ms.length - 1)]));
    }

    private static Outcome run(Fx fx) {
        return new GuardFormProbe().run(fx.ctx());
    }

    @Test
    void blockedScriptsPickTheJavaForm(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        shell(fx, "powershell.exe", UNDEFINED, "FullLanguage", false);
        jvm(fx, 150, 110, 140);

        Outcome o = run(fx);

        assertThat(o.status()).isEqualTo(Status.PASS);
        assertThat(o.settings()).containsExactly(java.util.Map.entry("guards.form", "java"));
        assertThat(o.evidence()).contains("Windows PowerShell 5.1.26100.1, FullLanguage").contains("Undefined everywhere")
                .contains("a one-line script is blocked (File ").contains("running scripts is disabled on this system").contains("JVM start about 140 ms")
                .contains("PowerShell 7 is not on the PATH").contains("so guards.form: java");
    }

    @Test
    void scriptsThatRunInFullLanguageModePickThePowerShellForm(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        shell(fx, "powershell.exe", "POLICY LocalMachine=RemoteSigned\n", "FullLanguage", true);

        Outcome o = run(fx);

        assertThat(o.settings()).containsExactly(java.util.Map.entry("guards.form", "powershell"));
        assertThat(o.evidence()).contains("effective policy RemoteSigned").contains("a one-line script runs");
    }

    @Test
    void constrainedLanguageModeKeepsTheJavaFormEvenWhenAScriptRuns(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        shell(fx, "powershell.exe", "POLICY LocalMachine=RemoteSigned\n", "ConstrainedLanguage", true);

        Outcome o = run(fx);

        assertThat(o.settings()).containsEntry("guards.form", "java");
        assertThat(o.evidence()).contains("the language mode is not FullLanguage");
    }

    @Test
    void thePolicyOfTheShellTheCliWouldUseDecides(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        Fx.touch(fx.bin.resolve("pwsh.exe"));
        shell(fx, "powershell.exe", UNDEFINED, "FullLanguage", false);
        shell(fx, "pwsh", "POLICY LocalMachine=RemoteSigned\n", "FullLanguage", true);

        Outcome o = run(fx);

        // the CLI uses pwsh for the powershell field when it is on the PATH (laptop check 7a)
        assertThat(o.settings()).containsEntry("guards.form", "powershell");
        assertThat(o.evidence()).contains("PowerShell 7").contains("uses PowerShell 7 for the powershell hook field");
    }

    @Test
    void theProbesOwnChildrenRunWithoutThePolicyPreferenceVariableAndNeverBypass(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.envMap.put("PSExecutionPolicyPreference", "Bypass");
        shell(fx, "powershell.exe", UNDEFINED, "FullLanguage", false);

        Outcome o = run(fx);

        assertThat(o.evidence()).contains("PSExecutionPolicyPreference is set in this shell; the probe ran its tests without it");
        List<ProcessRunner.Request> ps = fx.runner.calls.stream().filter(c -> c.command().get(0).equals("powershell.exe")).toList();
        assertThat(ps).hasSize(2).allSatisfy(r -> assertThat(r.env()).containsKey("PSExecutionPolicyPreference")
                .containsEntry("PSExecutionPolicyPreference", null));
        assertThat(fx.runner.calls).allSatisfy(r -> assertThat((" " + String.join(" ", r.command()) + " ").toLowerCase()).doesNotContain("bypass")
                .doesNotContain(" -executionpolicy ").doesNotContain("unblock"));
    }

    @Test
    void theScriptIsOneLineInTheRunFolderAndRunsInlineFromThere(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        shell(fx, "powershell.exe", UNDEFINED, "FullLanguage", false);
        ProbeContext ctx = fx.ctx();

        new GuardFormProbe().run(ctx);

        Path script = ctx.runDir().resolve("scripts").resolve("probe-ok.ps1");
        assertThat(java.nio.file.Files.readAllLines(script)).containsExactly("'script ok'");
        ProcessRunner.Request call = fx.runner.calls.stream().filter(c -> c.command().size() > 4 && c.command().get(4).startsWith("& '")).findFirst().get();
        assertThat(call.command().get(4)).contains(script.toString());
        assertThat(call.command().subList(0, 4)).containsExactly("powershell.exe", "-NoProfile", "-NonInteractive", "-Command");
    }

    @Test
    void withoutPowerShellTheJavaFormIsTheOnlyOne(@TempDir Path tmp) {
        Fx fx = new Fx(tmp);
        fx.runner.on(c -> c.get(0).equals("powershell.exe"), ProcessRunner.Result.notStarted("not found"));

        Outcome o = run(fx);

        assertThat(o.settings()).containsEntry("guards.form", "java");
        assertThat(o.evidence()).contains("Windows PowerShell could not be started").contains("PowerShell could not be started");
    }

    @Test
    void blockedScriptsAndNoJavaMeansNeitherFormRuns(@TempDir Path tmp) throws Exception {
        Fx fx = new Fx(tmp);
        java.nio.file.Files.delete(fx.bin.resolve("java.exe"));
        shell(fx, "powershell.exe", UNDEFINED, "FullLanguage", false);

        Outcome o = run(fx);

        assertThat(o.status()).isEqualTo(Status.FAIL);
        assertThat(o.settings()).isEmpty();
        assertThat(o.evidence()).contains("Neither form can run here").contains("java is NOT on the PATH");
    }

    @Test
    void anEffectivePolicyComesFromTheFirstScopeThatIsSet() {
        assertThat(GuardFormProbe.effective(new java.util.LinkedHashMap<>(java.util.Map.of("LocalMachine", "RemoteSigned"))))
                .isEqualTo("RemoteSigned");
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("LocalMachine", "RemoteSigned");
        m.put("MachinePolicy", "AllSigned");
        m.put("CurrentUser", "Bypass");
        assertThat(GuardFormProbe.effective(m)).isEqualTo("AllSigned");
    }
}
