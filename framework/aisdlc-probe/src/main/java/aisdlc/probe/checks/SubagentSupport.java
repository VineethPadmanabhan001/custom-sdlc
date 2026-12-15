package aisdlc.probe.checks;

import aisdlc.probe.ProbeContext;
import java.nio.file.Path;
import java.util.List;

/**
 * What the subagent probes (3, 4, 13, 14) share: the test plugin, which is loaded for one run with
 * {@code --plugin-dir} so that nothing is installed or removed, and the choice of the models.
 */
final class SubagentSupport {

    static final String DEFAULT_MAIN = "claude-sonnet-5.5";

    private SubagentSupport() {
    }

    /** {@code <run folder>\scratch\plugin}, with {@code model-probe} set to run on {@code subModel}. */
    static Path plugin(ProbeContext ctx, String subModel) {
        return Scratch.writePlugin(ctx.scratch("scratch").resolve("plugin"), subModel);
    }

    /** The model of the main session: the platform's {@code standard} tier. */
    static String mainModel(ProbeContext ctx) {
        return ctx.config().getString("models.tiers.standard", DEFAULT_MAIN);
    }

    /**
     * The model for the subagent of check 3: one that check 2 found accepted and that differs from the main model, a
     * Haiku one first. Without check 2's answer, the contrast model; null when only the main model is accepted.
     */
    @SuppressWarnings("unchecked")
    static String subModel(ProbeContext ctx, String main) {
        Object accepted = ctx.shared().get(ModelIdsProbe.ACCEPTED_KEY);
        if (!(accepted instanceof List<?>)) {
            return main.equals(ModelIdsProbe.CONTRAST) ? DEFAULT_MAIN : ModelIdsProbe.CONTRAST;
        }
        List<String> models = (List<String>) accepted;
        return models.stream().filter(m -> !m.equals(main)).sorted((a, b) -> Boolean.compare(!a.contains("haiku"),
                !b.contains("haiku"))).findFirst().orElse(null);
    }

    /** True when the CLI turned {@code --plugin-dir} down, so the test agents could not be loaded. */
    static boolean pluginDirRefused(CopilotRun.Result r) {
        if (r.ok() || r.events().readable()) {
            return false;
        }
        String t = r.output().toLowerCase(java.util.Locale.ROOT);
        return t.contains("plugin-dir") && (t.contains("unknown") || t.contains("unexpected") || t.contains("unrecognized")
                || t.contains("invalid"));
    }

    static final String PLUGIN_DIR_REFUSED = "this CLI did not accept --plugin-dir, so the test agents could not be loaded"
            + " (nothing was installed). Not settled. Check it by hand: let a subagent do one task in a practice repo, and "
            + "see whether it works as this check's title says.";
}
