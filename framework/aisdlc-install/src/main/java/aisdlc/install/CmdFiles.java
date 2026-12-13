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

    private CmdFiles() {
    }

    /** {@code aisdlc.cmd}: names the platform home and the team kit, then starts the stable jar. LF-separated; {@link #write} makes CRLF. */
    public static String aisdlcCmd(Path platformHome, Path teamDir) {
        return cmd(platformHome, teamDir, "aisdlc.jar");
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
        sb.append("java -jar \"%~dp0").append(jar).append("\" %*\n");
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
