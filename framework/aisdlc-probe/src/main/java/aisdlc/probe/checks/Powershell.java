package aisdlc.probe.checks;

import java.util.List;

/** Inline Windows PowerShell commands (never a script file), the form the guards and the docs route use. */
final class Powershell {

    private Powershell() {
    }

    /** {@code powershell.exe -NoProfile -NonInteractive -Command <script>}. */
    static List<String> inline(String script) {
        return List.of("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script);
    }

    /** The same under PowerShell 7. */
    static List<String> inline7(String script) {
        return List.of("pwsh", "-NoProfile", "-NonInteractive", "-Command", script);
    }
}
