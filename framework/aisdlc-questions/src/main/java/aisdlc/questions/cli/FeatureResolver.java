package aisdlc.questions.cli;

import aisdlc.core.AisdlcException;
import aisdlc.core.Feature;
import aisdlc.core.StateStore;
import java.nio.file.Path;
import java.util.List;

/** Finds the feature a command works on: {@code --feature}, else the only feature in {@code .aisdlc/local}. */
public final class FeatureResolver {

    private FeatureResolver() {
    }

    /** Exit 2 when the name is invalid, or when it is omitted and there is not exactly one feature. */
    public static String resolve(Path repoRoot, String explicit) {
        if (explicit != null && !explicit.isBlank()) {
            return Feature.require(explicit);
        }
        List<String> features = new StateStore(repoRoot).list();
        if (features.size() == 1) {
            return features.get(0);
        }
        if (features.isEmpty()) {
            throw AisdlcException.usage("no feature is started here; run: aisdlc start <feature>, or pass --feature");
        }
        throw AisdlcException.usage("more than one feature is started (" + String.join(", ", features)
                + "); pass --feature <name>");
    }
}
