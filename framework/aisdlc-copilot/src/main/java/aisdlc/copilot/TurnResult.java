package aisdlc.copilot;

import java.time.Duration;
import java.util.Objects;

/**
 * How a turn ended ({@link AgentSession#send}). Only {@link Outcome#IDLE} lets the runner report the step; every other
 * outcome leaves the step open, with {@code error}'s first line on screen (section 6.5).
 *
 * @param outcome     how the turn ended
 * @param lastMessage the last {@code assistant.message} of the session's own agent in this turn, or null
 * @param error       why the turn did not end idle; null for {@code IDLE}, never null otherwise
 */
public record TurnResult(Outcome outcome, String lastMessage, String error) {

    /** How a turn ends (section 5.1). */
    public enum Outcome {
        /** {@code session.idle}: the agent finished the turn. */
        IDLE,
        /** {@code session.error}. */
        ERROR,
        /** {@code abort}: the developer's <b>Stop agent</b>, a closed session, or the runner. */
        ABORTED,
        /** No end of the turn within the timeout; the turn was aborted (O-89). */
        TIMEOUT,
        /** The CLI child exited, or the engine was closed. */
        ENGINE_STOPPED
    }

    public TurnResult {
        Objects.requireNonNull(outcome, "outcome");
        if (outcome != Outcome.IDLE && (error == null || error.isBlank())) {
            error = defaultError(outcome);
        }
        if (outcome == Outcome.IDLE) {
            error = null;
        }
    }

    public static TurnResult idle(String lastMessage) {
        return new TurnResult(Outcome.IDLE, lastMessage, null);
    }

    public static TurnResult error(String message, String lastMessage) {
        return new TurnResult(Outcome.ERROR, lastMessage, message);
    }

    public static TurnResult aborted(String lastMessage) {
        return new TurnResult(Outcome.ABORTED, lastMessage, null);
    }

    public static TurnResult timeout(Duration timeout, String lastMessage) {
        return new TurnResult(Outcome.TIMEOUT, lastMessage,
                "the agent's turn did not end within " + minutes(timeout) + "; it was stopped");
    }

    public static TurnResult engineStopped(String reason, String lastMessage) {
        return new TurnResult(Outcome.ENGINE_STOPPED, lastMessage, reason);
    }

    /** True for {@link Outcome#IDLE}. */
    public boolean idle() {
        return outcome == Outcome.IDLE;
    }

    private static String defaultError(Outcome outcome) {
        return switch (outcome) {
            case ERROR -> "the session reported an error";
            case ABORTED -> "the agent's turn was stopped";
            case TIMEOUT -> "the agent's turn did not end in time; it was stopped";
            case ENGINE_STOPPED -> "the Copilot engine stopped";
            case IDLE -> null;
        };
    }

    private static String minutes(Duration d) {
        if (d == null) {
            return "the time allowed";
        }
        long s = d.toSeconds();
        if (s >= 60 && s % 60 == 0) {
            long m = s / 60;
            return m + (m == 1 ? " minute" : " minutes");
        }
        if (s >= 1) {
            return s + (s == 1 ? " second" : " seconds");
        }
        return d.toMillis() + " ms";
    }
}
