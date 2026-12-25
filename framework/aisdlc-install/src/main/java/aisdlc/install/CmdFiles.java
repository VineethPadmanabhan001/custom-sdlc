package aisdlc.install;

import aisdlc.core.AisdlcException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** The two small command files in {@code <user home>\bin} (spec 15.1, DD-16). */
public final class CmdFiles {

    public static final String AISDLC_CMD = "aisdlc.cmd";
    public static final String UI_CMD = "aisdlc-ui.cmd";

    /**
     * The user home is the folder this command file sits in, one level up, unless the environment names one (D-090). So a
     * folder chosen with {@code setup --user-home} is used by every terminal, also one opened before setup stored
     * {@code AISDLC_USER_HOME}, and a session that sets the variable itself (the evals, a practice workspace) keeps its own.
     */
    static final String USER_HOME_LINE = "if not defined AISDLC_USER_HOME set \"AISDLC_USER_HOME=%~dp0..\"";

    private CmdFiles() {
    }

    /**
     * {@code aisdlc.cmd}: names the platform home, the team kit and the user home ({@link #USER_HOME_LINE}), then starts
     * the versioned jar of the active version,
     * {@code %AISDLC_HOME%\bin\aisdlc.jar} (review M4). It does not start the stable copy in {@code <user home>\bin}: on
     * Windows a running jar cannot be replaced, so {@code update} (and {@code setup} run again) could not switch that
     * copy while it ran from it. The stable copy stays what the hooks name (O-11). LF-separated; {@link #write} makes CRLF.
     */
    public static String aisdlcCmd(Path platformHome, Path teamDir) {
        return cmd(platformHome, teamDir, "%AISDLC_HOME%\\bin\\aisdlc.jar");
    }

    /** As {@link #aisdlcCmd(Path, Path)}, for a version whose jar is not at {@code <platform home>\bin\aisdlc.jar}. */
    public static String aisdlcCmd(Path platformHome, Path teamDir, Path jar) {
        Path inHome = platformHome.resolve("bin").resolve("aisdlc.jar");
        return jar == null || jar.equals(inHome) ? aisdlcCmd(platformHome, teamDir) : cmd(platformHome, teamDir, escape(jar));
    }

    /**
     * {@code aisdlc-ui.cmd} (1c spec 14.3): the same two variables, then the two the UI's Copilot CLI child needs
     * (telemetry off, no auto-update; each covers the other, 5.3), then {@code java} with {@code -Dloader.path} always
     * pointing at {@code <user home>\runtime} (O-81). That folder is empty unless {@code ui.runtime.source} is
     * {@code mirror}. The jar sits in {@code <user home>\bin}, so the folder is {@code %~dp0..\runtime}.
     */
    public static String uiCmd(Path platformHome, Path teamDir) {
        StringBuilder sb = header(platformHome, teamDir);
        sb.append("set \"COPILOT_TELEMETRY_DISABLED=true\"\n");
        sb.append("set \"COPILOT_AUTO_UPDATE=false\"\n");
        sb.append("java -Dloader.path=\"%~dp0..\\runtime\" -jar \"%~dp0aisdlc-ui.jar\" %*\n");
        return sb.toString();
    }

    private static String cmd(Path platformHome, Path teamDir, String jar) {
        StringBuilder sb = header(platformHome, teamDir);
        // after java returns, cmd would read its next line at the old offset of a file that update has rewritten: leave at once
        sb.append("java -jar \"").append(jar).append("\" %* & call exit /b %%errorlevel%%\n");
        return sb.toString();
    }

    private static StringBuilder header(Path platformHome, Path teamDir) {
        StringBuilder sb = new StringBuilder();
        sb.append("@echo off\n");
        sb.append("setlocal\n");
        sb.append("set \"AISDLC_HOME=").append(escape(platformHome)).append("\"\n");
        if (teamDir != null) {
            sb.append("set \"AISDLC_TEAM_DIR=").append(escape(teamDir)).append("\"\n");
        }
        sb.append(USER_HOME_LINE).append('\n');
        return sb;
    }

    /** A {@code %} in a path would start a variable reference in a batch file. */
    private static String escape(Path p) {
        return p.toString().replace("%", "%%");
    }

    /** Writes a batch file with CRLF line endings. */
    public static void write(Path file, String text) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.write(file, text.replace("\r\n", "\n").replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw AisdlcException.internal("cannot write " + file + ": " + e.getMessage(), e);
        }
    }
}
