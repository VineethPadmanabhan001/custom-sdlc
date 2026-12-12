package aisdlc.guard;

import aisdlc.core.AisdlcException;
import java.util.Locale;

/** The two ways the CLI's hook can run the guard (DD-25): the PowerShell script, or the jar itself. */
public enum GuardForm {
    POWERSHELL, JAVA;

    /** The word used in configuration ({@code guards.form}). */
    public String word() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static GuardForm parse(String text) {
        String t = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        for (GuardForm f : values()) {
            if (f.word().equals(t)) {
                return f;
            }
        }
        throw AisdlcException.usage("guards.form must be 'powershell' or 'java', not '" + text + "'");
    }
}
