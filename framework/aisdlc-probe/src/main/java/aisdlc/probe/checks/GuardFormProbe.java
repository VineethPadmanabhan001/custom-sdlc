package aisdlc.probe.checks;

import aisdlc.core.ProcessRunner;
import aisdlc.core.TextFiles;
import aisdlc.guard.GuardForm;
import aisdlc.install.Executables;
import aisdlc.probe.Mode;
import aisdlc.probe.Outcome;
import aisdlc.probe.ProbeContext;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Check 7: which form of the guard can run on this machine? The hook runs the guard either as a PowerShell script
 * ({@code powershell}) or as the jar ({@code java}). A blocked execution policy makes a script-file hook fail and the CLI
 * then denies every tool call (laptop check 7a), so a script has to run before the script form is picked.
 *
 * <p>It reads {@code Get-ExecutionPolicy -List} and the language mode through an inline command, writes a one-line
 * {@code .ps1} in the run folder and runs it, and times the JVM start. {@code guards.form} is {@code java} unless a
 * script runs in the shell the CLI would use (PowerShell 7 when it is on the {@code PATH}, else Windows PowerShell)
 * and that shell is in FullLanguage mode. The probe's own children run without {@code PSExecutionPolicyPreference},
 * because a shell that sets it makes scripts run that a default machine blocks (laptop notes, "Kit and probe notes").
 */
final class GuardFormProbe extends BaseProbe {

    private static final List<String> SCOPE_ORDER = List.of("MachinePolicy", "UserPolicy", "Process", "CurrentUser", "LocalMachine");
    private static final String PS_INFO = "Get-ExecutionPolicy -List | ForEach-Object { 'POLICY ' + $_.Scope.ToString() + '=' + $_.ExecutionPolicy.ToString() };"
            + " 'LANGUAGE ' + $ExecutionContext.SessionState.LanguageMode.ToString();"
            + " 'VERSION ' + $PSVersionTable.PSVersion.ToString()";

    GuardFormProbe() {
        super("7", "Which guard form runs here: PowerShell script or Java", Mode.AUTO, "guards.form");
    }

    /** One PowerShell's answers. */
    private record Shell(String name, boolean started, Map<String, String> policies, String language, String version,
                         boolean scriptRuns, String scriptMessage) {
    }

    @Override
    public Outcome run(ProbeContext ctx) {
        String path = path(ctx);
        Path pwsh = Executables.find("pwsh", path);
        Path java = Executables.find("java", path);
        boolean bypassSet = ctx.env().env().apply("PSExecutionPolicyPreference") != null;

        Path script = ctx.scratch("scripts").resolve("probe-ok.ps1");
        TextFiles.write(script, "'script ok'\n");

        Shell windows = shell(ctx, "Windows PowerShell", Powershell.inline(PS_INFO), script, false);
        Shell seven = pwsh == null ? null : shell(ctx, "PowerShell 7", Powershell.inline7(PS_INFO), script, true);
        Shell cliShell = seven != null && seven.started() ? seven : windows;

        long jvmMs = jvmStartMs(ctx);

        boolean full = "FullLanguage".equals(cliShell.language());
        boolean scripts = cliShell.started() && cliShell.scriptRuns() && full;
        String form;
        if (scripts) {
            form = GuardForm.POWERSHELL.word();
        } else if (java != null) {
            form = GuardForm.JAVA.word();
        } else {
            form = null;
        }

        StringBuilder e = new StringBuilder();
        describe(e, windows);
        if (seven != null) {
            describe(e, seven);
            e.append(" The CLI uses PowerShell 7 for the powershell hook field when it is on the PATH.");
        } else {
            e.append(" PowerShell 7 is not on the PATH, so the CLI uses Windows PowerShell.");
        }
        e.append(" JVM start about ").append(jvmMs).append(" ms; java ").append(java == null ? "is NOT on the PATH" : "is on the PATH").append(".");
        if (bypassSet) {
            e.append(" PSExecutionPolicyPreference is set in this shell; the probe ran its tests without it (a group policy would still win).");
        }
        if (form == null) {
            return Outcome.fail(e + " Neither form can run here: scripts are blocked and java is not on the PATH, so guards.form is left unset.");
        }
        String why = scripts ? "a script runs in FullLanguage mode" : cliShell.started() ? (full ? "scripts are blocked" : "the language mode is not FullLanguage")
                : "PowerShell could not be started";
        return Outcome.pass(e + " " + why + ", so guards.form: " + form + ".", Outcome.setting("guards.form", form));
    }

    private static String path(ProbeContext ctx) {
        String p = ctx.env().env().apply("PATH");
        return p != null ? p : ctx.env().env().apply("Path");
    }

    private Shell shell(ProbeContext ctx, String name, List<String> infoCommand, Path script, boolean seven) {
        ProcessRunner.Request req = ctx.quick(infoCommand, ctx.runDir()).withEnv("PSExecutionPolicyPreference", null);
        ProcessRunner.Result info = ctx.runner().run(req);
        if (info.notStarted()) {
            return new Shell(name, false, Map.of(), null, null, false, "could not be started");
        }
        Map<String, String> policies = new LinkedHashMap<>();
        String language = null;
        String version = null;
        for (String line : info.out().split("\n")) {
            String l = line.strip();
            if (l.startsWith("POLICY ") && l.indexOf('=') > 0) {
                policies.put(l.substring(7, l.indexOf('=')), l.substring(l.indexOf('=') + 1));
            } else if (l.startsWith("LANGUAGE ")) {
                language = l.substring(9).strip();
            } else if (l.startsWith("VERSION ")) {
                version = l.substring(8).strip();
            }
        }
        String call = "& '" + script.toString().replace("'", "''") + "'";
        ProcessRunner.Result ran = ctx.runner().run(ctx.quick(seven ? Powershell.inline7(call) : Powershell.inline(call), ctx.runDir())
                .withEnv("PSExecutionPolicyPreference", null));
        boolean runs = ran.ok() && ran.out().contains("script ok");
        String message = runs ? "" : firstLine(ran);
        return new Shell(name, true, policies, language, version, runs, message);
    }

    private static String firstLine(ProcessRunner.Result r) {
        if (r.notStarted()) {
            return "could not be started";
        }
        if (r.timedOut()) {
            return "timed out";
        }
        for (String l : r.out().split("\n")) {
            if (!l.isBlank()) {
                String s = l.strip();
                return s.length() > 90 ? s.substring(0, 90) : s;
            }
        }
        return "exit " + r.exitCode();
    }

    private static void describe(StringBuilder e, Shell s) {
        if (e.length() > 0) {
            e.append(' ');
        }
        if (!s.started()) {
            e.append(s.name()).append(" could not be started.");
            return;
        }
        e.append(s.name()).append(' ').append(s.version() == null ? "" : s.version()).append(", ")
                .append(s.language() == null ? "language mode unknown" : s.language()).append(", effective policy ")
                .append(effective(s.policies())).append(" (").append(list(s.policies())).append("); a one-line script ")
                .append(s.scriptRuns() ? "runs." : "is blocked (" + s.scriptMessage() + ").");
    }

    static String effective(Map<String, String> policies) {
        for (String scope : SCOPE_ORDER) {
            String p = policies.get(scope);
            if (p != null && !p.equalsIgnoreCase("Undefined")) {
                return p;
            }
        }
        return policies.isEmpty() ? "unknown" : "Undefined everywhere (Windows then uses Restricted on a client)";
    }

    private static String list(Map<String, String> policies) {
        List<String> parts = new ArrayList<>();
        policies.forEach((k, v) -> parts.add(k + "=" + v));
        return String.join(", ", parts);
    }

    /** The middle of three {@code java -version} runs, in milliseconds. */
    private static long jvmStartMs(ProbeContext ctx) {
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            ProcessRunner.Result r = ctx.runner().run(ProcessRunner.Request.of(List.of("java", "-version"), ctx.runDir(),
                    Duration.ofSeconds(ctx.tuning().commandSeconds())));
            if (!r.notStarted()) {
                times.add(r.durationMs());
            }
        }
        times.sort(Long::compare);
        return times.isEmpty() ? -1 : times.get(times.size() / 2);
    }
}
