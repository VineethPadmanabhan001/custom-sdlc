package aisdlc.ingest;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.StateStore;
import java.nio.file.Path;
import java.util.List;

/** Picks the feature a command works on: the one named with {@code --feature}, else the only one with a state file. */
public final class FeatureResolver {

    private FeatureResolver() {
    }

    /** The explicit feature (validated), or the only feature in {@code .aisdlc/local/*.json}; exit 2 otherwise. */
    public static String resolve(Path repoRoot, String explicit) {
        if (explicit != null && !explicit.isBlank()) {
            return Feature.require(explicit);
        }
        List<String> features = new StateStore(repoRoot).list();
        if (features.isEmpty()) {
            throw AisdlcException.usage("no feature found in .aisdlc/local; start one with: aisdlc start <feature>, "
                    + "or name it with --feature <feature>");
        }
        if (features.size() > 1) {
            throw AisdlcException.usage("several features found (" + String.join(", ", features)
                    + "); name one with --feature <feature>");
        }
        return features.get(0);
    }
}
