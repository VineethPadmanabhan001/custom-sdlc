package aisdlc.probe;

/**
 * How a probe runs (spec 15.3). {@link #AUTO} probes always run; {@link #MODEL_CALLS} probes run only with
 * {@code --allow-model-calls}; {@link #MANUAL} probes print steps; {@link #UI} probes say what slice 1c will check;
 * {@link #INFO} is for the one probe that only says it belongs to the evals (check 11).
 */
public enum Mode {
    AUTO("auto"), MODEL_CALLS("model-calls"), MANUAL("manual"), UI("ui"), INFO("info");

    private final String word;

    Mode(String word) {
        this.word = word;
    }

    /** The word written to {@code results.json}. */
    public String word() {
        return word;
    }
}
