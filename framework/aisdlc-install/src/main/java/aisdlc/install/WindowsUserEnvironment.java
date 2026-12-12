package aisdlc.install;

import aisdlc.core.AisdlcException;
import aisdlc.core.ProcessRunner;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * The real user environment: inline PowerShell ({@code powershell.exe -NoProfile -NonInteractive -Command}, no script
 * file) that reads and writes {@code HKCU\Environment}. Names and values reach the script through the process
 * environment, never through the command text, so no quoting can change them.
 *
 * <p>A write uses {@code [Environment]::SetEnvironmentVariable(name, value, 'User')}, which also tells running programs
 * that the environment changed. A value that holds {@code %} references (such as a {@code Path} with
 * {@code %USERPROFILE%}) is written as an expandable string through the registry key instead, because
 * {@code SetEnvironmentVariable} would store it as plain text and the references would stop working; the broadcast is
 * then triggered with a no-op {@code SetEnvironmentVariable}. A read returns the stored value, not expanded.
 *
 * <p>Tests never run this class against a real machine: they check the scripts it builds ({@link #readScript},
 * {@link #writeScript}) and pass a fake {@link ProcessRunner}.
 */
public final class WindowsUserEnvironment implements UserEnvironment {

    static final String VAR_NAME = "AISDLC_ENV_NAME";
    static final String VAR_VALUE = "AISDLC_ENV_VALUE";
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    /** Exit code of the read script when the variable is not set. */
    static final int NOT_SET = 3;

    private final ProcessRunner runner;
    private final String powershell;

    public WindowsUserEnvironment(ProcessRunner runner) {
        this(runner, "powershell.exe");
    }

    public WindowsUserEnvironment(ProcessRunner runner, String powershell) {
        this.runner = runner;
        this.powershell = powershell;
    }

    static String readScript() {
        return "[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false); "
                + "$k = [Microsoft.Win32.Registry]::CurrentUser.OpenSubKey('Environment'); "
                + "if ($null -eq $k) { exit " + NOT_SET + " }; "
                + "$v = $k.GetValue($env:" + VAR_NAME + ", $null, "
                + "[Microsoft.Win32.RegistryValueOptions]::DoNotExpandEnvironmentNames); "
                + "if ($null -eq $v) { exit " + NOT_SET + " }; "
                + "[Console]::Out.Write($v)";
    }

    static String writeScript() {
        return "$n = $env:" + VAR_NAME + "; $v = $env:" + VAR_VALUE + "; "
                + "if ($v.Contains('%')) { "
                + "$k = [Microsoft.Win32.Registry]::CurrentUser.CreateSubKey('Environment'); "
                + "$k.SetValue($n, $v, [Microsoft.Win32.RegistryValueKind]::ExpandString); "
                + "[Environment]::SetEnvironmentVariable('AISDLC_ENV_BROADCAST', $null, 'User') "
                + "} else { [Environment]::SetEnvironmentVariable($n, $v, 'User') }";
    }

    private List<String> command(String script) {
        return List.of(powershell, "-NoProfile", "-NonInteractive", "-Command", script);
    }

    @Override
    public String get(String name) {
        ProcessRunner.Request req = ProcessRunner.Request.of(command(readScript()), null, TIMEOUT)
                .withEnv(VAR_NAME, name).separateStderr();
        ProcessRunner.Result r = runner.run(req);
        if (r.notStarted()) {
            throw AisdlcException.refused("cannot read the user environment: " + r.startError());
        }
        if (r.timedOut()) {
            throw AisdlcException.refused("reading the user environment timed out");
        }
        if (r.exitCode() == NOT_SET) {
            return null;
        }
        if (r.exitCode() != 0) {
            throw AisdlcException.refused("cannot read the user variable " + name + ": " + r.err().trim());
        }
        return r.out();
    }

    @Override
    public void set(String name, String value) {
        ProcessRunner.Request req = ProcessRunner.Request.of(command(writeScript()), null, TIMEOUT)
                .withEnv(Map.of(VAR_NAME, name, VAR_VALUE, value == null ? "" : value)).separateStderr();
        ProcessRunner.Result r = runner.run(req);
        if (!r.ok()) {
            throw AisdlcException.refused("cannot set the user variable " + name + ": "
                    + (r.notStarted() ? r.startError() : r.timedOut() ? "timed out" : r.err().trim()));
        }
    }

    @Override
    public String describe() {
        return "the user environment (HKCU\\Environment)";
    }
}
