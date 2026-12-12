package aisdlc.engine;

/**
 * What a front end reports with {@code step --after <id> --token <t>} (spec section 8.2).
 *
 * @param choice        the value of the choice the developer picked, for a typed ask ({@code --choice}); else null
 * @param text          the developer's text for a choice that needs one (read from {@code --text-file}, or given by the
 *                      UI); else null
 * @param reportedModel the model the front end saw the agent run on (the UI only); null in the CLI. When set, the
 *                      commit trailers say {@code AI-Model-Reported} in place of {@code AI-Model-Configured}.
 */
public record AfterReport(String choice, String text, String reportedModel) {

    /** A plain report: no choice, no text, no reported model (1a's {@code --after}). */
    public static final AfterReport NONE = new AfterReport(null, null, null);

    /** A choice, with an optional text. */
    public static AfterReport choice(String value, String text) {
        return new AfterReport(value, text, null);
    }
}
