package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Config;

/**
 * The settings of {@code input add} (spec section 4): {@code inputs.maxFileMb}, the largest file read, in MB, and
 * {@code inputs.txtSplitLines}, the most lines of a {@code .txt} kept in one chunk (O-100).
 */
public record InputSettings(int maxFileMb, int txtSplitLines) {

    /** The defaults of {@code defaults.yaml}: 20 MB, 200 lines. */
    public static final InputSettings DEFAULTS = new InputSettings(20, 200);

    /** Exit 2 when a value is below 1. */
    public InputSettings {
        if (maxFileMb < 1) {
            throw AisdlcException.usage("inputs.maxFileMb must be 1 or more, found: " + maxFileMb);
        }
        if (txtSplitLines < 1) {
            throw AisdlcException.usage("inputs.txtSplitLines must be 1 or more, found: " + txtSplitLines);
        }
    }

    /** Reads {@code inputs.maxFileMb} and {@code inputs.txtSplitLines}; a missing key takes its default. */
    public static InputSettings of(Config c) {
        return new InputSettings(c.getInt("inputs.maxFileMb", DEFAULTS.maxFileMb()),
                c.getInt("inputs.txtSplitLines", DEFAULTS.txtSplitLines()));
    }

    /** {@link #maxFileMb} in bytes. */
    public long maxFileBytes() {
        return maxFileMb * 1024L * 1024L;
    }
}
