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
