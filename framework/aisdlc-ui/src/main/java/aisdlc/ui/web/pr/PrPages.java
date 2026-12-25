package aisdlc.ui.web.pr;

import aisdlc.core.FeatureState;
import aisdlc.core.Paths;
import aisdlc.core.TextFiles;
import aisdlc.engine.Engine;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Builds the {@link PrPage} of a feature, for the Pull requests tab and for stages 7 and 10 (UI redesign plan, step 3b).
 * Reads only.
 */
public final class PrPages {

    /** The longest PR file read, in characters. */
    static final int MAX_FILE = 200_000;

    private PrPages() {
    }

    public static PrPage build(Engine engine, String repoId, String feature, PrPage.StatusReport report,
                               PrPage.RestackReport restack, String resultText, String error) {
        FeatureState state = engine.store().read(feature);
        return PrPage.of(repoId, state, pr -> prFile(engine, feature, pr), report, restack, resultText, error)
                .withBase(engine.config().getString("branches.base", "main"));
    }

    /** The PR file of a PR (title, blank line, description), or null when there is none. */
    private static String prFile(Engine engine, String feature, FeatureState.Pr pr) {
        try {
            Path file = engine.paths().prFile(feature, Paths.shortName(pr.branch));
            if (!Files.isRegularFile(file)) {
                return null;
            }
            String text = TextFiles.read(file);
            return text.length() <= MAX_FILE ? text : text.substring(0, MAX_FILE);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
