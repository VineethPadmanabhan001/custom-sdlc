package aisdlc.copilot;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The CLI child's environment (section 5.3). In 1.0.34, {@code CopilotClientOptions.setEnvironment(map)} replaces the
 * child's whole environment, so a partial map would lose {@code PATH}, the proxy variables and the user profile. The map
 * is therefore a full copy of the UI process's environment, plus {@link #TELEMETRY_DISABLED}{@code =true} and
 * {@link #AUTO_UPDATE}{@code =false}. {@code aisdlc-ui.cmd} sets both too (section 14.3); each covers the other. Nothing
 * user-wide changes.
 */
public final class ChildEnvironment {

    /** Turns the CLI child's telemetry off (Q-040); only this child sees it. */
    public static final String TELEMETRY_DISABLED = "COPILOT_TELEMETRY_DISABLED";
    /** Keeps the CLI child from updating itself (D-056), with {@code --no-auto-update}. */
    public static final String AUTO_UPDATE = "COPILOT_AUTO_UPDATE";

    private ChildEnvironment() {
    }

    /**
     * Every variable of {@code processEnvironment}, in its order, then the two variables. A variable of the same name in
     * another case is dropped first, because Windows treats names without case and the last one put would win.
     */
    public static Map<String, String> of(Map<String, String> processEnvironment) {
        Map<String, String> out = new LinkedHashMap<>();
        if (processEnvironment != null) {
            processEnvironment.forEach((name, value) -> {
                if (name != null && value != null && !isOurs(name)) {
                    out.put(name, value);
                }
            });
        }
        out.put(TELEMETRY_DISABLED, "true");
        out.put(AUTO_UPDATE, "false");
        return Collections.unmodifiableMap(out);
    }

    /** {@link #of} on this process's environment. */
    public static Map<String, String> current() {
        return of(System.getenv());
    }

    private static boolean isOurs(String name) {
        String upper = name.toUpperCase(Locale.ROOT);
        return upper.equals(TELEMETRY_DISABLED) || upper.equals(AUTO_UPDATE);
    }
}
