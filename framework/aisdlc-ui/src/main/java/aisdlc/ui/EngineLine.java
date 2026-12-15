package aisdlc.ui;

import java.util.ArrayList;
import java.util.List;

/**
 * The engine status in the top bar (section 9.1): SDK, CLI version, protocol, signed in. A field not known yet is null.
 * {@code problem} is the first line of an engine error, when there is one (6.5).
 */
public record EngineLine(String sdk, String cliVersion, Integer protocol, Boolean signedIn, String problem) {

    /** The engine has not started yet; it starts at the first agent step or status page (5.3). */
    public static EngineLine notStarted(String sdk) {
        return new EngineLine(sdk, null, null, null, null);
    }

    /**
     * The colour of the dot beside the line (UI redesign, step 2): {@code bad} for a problem, {@code warn} when not signed
     * in, {@code ok} when signed in, and empty (grey) before the engine has started.
     */
    public String tone() {
        if (problem != null && !problem.isBlank()) {
            return "bad";
        }
        if (Boolean.FALSE.equals(signedIn)) {
            return "warn";
        }
        return Boolean.TRUE.equals(signedIn) ? "ok" : "";
    }

    /** The top bar's short words (UI redesign, step 3); {@link #text} with the versions is in the Settings menu. */
    public String shortText() {
        return switch (tone()) {
            case "ok" -> "Copilot connected";
            case "warn" -> "Copilot: not signed in";
            case "bad" -> "Copilot is not connected";
            default -> "Copilot not started yet";
        };
    }

    /** One line of plain text, such as {@code SDK legacy \u00b7 CLI 1.0.96 \u00b7 protocol 3 \u00b7 signed in}. */
    public String text() {
        List<String> parts = new ArrayList<>();
        parts.add("SDK " + (sdk == null || sdk.isBlank() ? "?" : sdk));
        if (cliVersion == null && protocol == null && signedIn == null && problem == null) {
            parts.add("engine not started");
            return String.join(" \u00b7 ", parts);
        }
        if (cliVersion != null) {
            parts.add("CLI " + cliVersion);
        }
        if (protocol != null) {
            parts.add("protocol " + protocol);
        }
        if (signedIn != null) {
            parts.add(signedIn ? "signed in" : "not signed in");
        }
        if (problem != null && !problem.isBlank()) {
            parts.add(problem.lines().findFirst().orElse(""));
        }
        return String.join(" \u00b7 ", parts);
    }
}
